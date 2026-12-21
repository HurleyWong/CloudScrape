package com.cloudscrape.app.work

import android.content.Context
import androidx.work.*
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

enum class TaskKind { SCAN, APPLY, RESTORE }

@Serializable
internal data class ScanGroup(val parents: List<CloudFile>, val items: List<CloudFile>)

@Serializable
internal data class TaskSpec(
    val kind: TaskKind, val account: String, val drive: String, val rules: Rules,
    val origin: List<CloudFile>, val groups: List<ScanGroup> = emptyList(),
    val files: List<Plan> = emptyList(), val folders: List<FolderPlan> = emptyList(),
    val batch: BatchEntity? = null, val retry: Long? = null
) {
    val path get() = origin.joinToString("/") { it.name.trim('/') }.ifBlank { "/" }
    fun batchId(id: UUID): String? = when (kind) {
        TaskKind.SCAN -> null
        TaskKind.APPLY -> id.toString()
        TaskKind.RESTORE -> batch?.id
    }
}

@Serializable
internal data class TaskResult(
    val plans: List<Plan> = emptyList(), val batchId: String? = null,
    val error: String? = null, val stopped: Boolean = false, val expired: Boolean = false
)

// Large previews exceed WorkManager Data's size limit. Neither this directory nor the
// scheduler carries account credentials. The worker opens Vault when it actually runs.
internal class TaskFiles(context: Context, val id: UUID) {
    private val directory = File(context.noBackupFilesDir, "library-tasks/$id")
    private fun file(name: String) = File(directory, name)
    private fun write(name: String, text: String) {
        directory.mkdirs()
        val tmp = file("$name.tmp")
        tmp.writeText(text)
        check(tmp.renameTo(file(name))) { "Cannot commit task snapshot" }
    }
    val exists get() = file("request").isFile
    val acknowledged get() = file("seen").isFile
    val stopping get() = file("stop").isFile
    fun prepare(spec: TaskSpec) = write("request", codec.encodeToString(spec))
    fun request(): TaskSpec = codec.decodeFromString(file("request").readText())
    fun claimWrite(): Boolean = file("claimed").createNewFile()
    fun stop() { if (exists) file("stop").createNewFile() }
    fun finish(result: TaskResult) = write("result", codec.encodeToString(result))
    fun result(): TaskResult? = file("result").takeIf { it.isFile }?.let { codec.decodeFromString(it.readText()) }
    fun acknowledge() { if (exists) file("seen").createNewFile() }
    fun discard() { directory.deleteRecursively() }
    fun prune() {
        directory.parentFile?.listFiles()?.filter { it != directory && it.isDirectory }?.forEach { it.deleteRecursively() }
    }
}

internal fun Progress.asData() = workDataOf("count" to count, "total" to total, "ok" to ok,
    "skipped" to skipped, "failed" to failed)

internal fun Data.asProgress() = Progress(getInt("count",0),getInt("total",0),
    getInt("ok",0),getInt("skipped",0),getInt("failed",0))

internal class TaskQueue(private val context: Context) {
    private val manager = WorkManager.getInstance(context)
    private fun infos() = manager.getWorkInfosForUniqueWork(NAME).get()
    suspend fun submit(spec: TaskSpec): TaskFiles = withContext(Dispatchers.IO) {
        scheduling.withLock {
            check(infos().none { !it.state.isFinished }) { "已有任务正在执行 · Task already running" }
            val request = OneTimeWorkRequestBuilder<LibraryWorker>().addTag(spec.kind.name).build()
            val files = TaskFiles(context,request.id)
            files.prepare(spec)
            manager.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request).result.get()
            check(manager.getWorkInfoById(request.id).get() != null) { "已有任务正在执行 · Task already running" }
            files.prune()
            files
        }
    }
    suspend fun pending(): TaskFiles? = withContext(Dispatchers.IO) {
        scheduling.withLock {
            infos().sortedBy { it.state.isFinished }.firstNotNullOfOrNull { work ->
                TaskFiles(context,work.id).takeIf { it.exists && !it.acknowledged }
            }
        }
    }
    suspend fun observe(files: TaskFiles, progress: (Progress) -> Unit) {
        manager.getWorkInfoByIdFlow(files.id).filterNotNull().first { info ->
            if (!info.state.isFinished) progress(info.progress.asProgress())
            info.state.isFinished
        }
    }
    companion object {
        private const val NAME = "cloudscrape.library.mutations"
        private val scheduling = Mutex()
    }
}
