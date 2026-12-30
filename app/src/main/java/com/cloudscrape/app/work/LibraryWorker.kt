package com.cloudscrape.app.work

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cloudscrape.app.R
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*

private class UserStop : Exception()

internal suspend fun scanGroups(
    spec: TaskSpec, repository: LibraryRepository, catalog: Catalog,
    progress: (Progress) -> Unit
): List<Plan> {
    val plans = linkedMapOf<String,Plan>()
    var total = 0
    var failed = 0
    fun publish() = progress(Progress(plans.size,total,plans.size-failed,0,failed))
    for (group in spec.groups) {
        publish()
        repository.scan(group.parents.last(), group.items, spec.rules, group.parents, discovered = {
            total += it
            publish()
        }).collect { chunk ->
            for (plan in chunk) {
                if (plans.containsKey(plan.id)) { total--; continue }
                plans[plan.id] = plan
                if (!plan.ready) failed++
            }
            publish()
        }
    }
    return MatchUseCase(catalog).disambiguate(plans.values.toList(),spec.rules)
}

class LibraryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {
    private val app = applicationContext as Application
    private val files = TaskFiles(app,id)
    private val database by lazy { LibraryDatabase.open(app) }
    private val vault by lazy { Vault.shared(app) }
    private var last = Progress(0,0,0,0,0)
    private var lastTick = 0L

    private fun progress(p: Progress) {
        val totalChanged = p.total != last.total
        last = p
        if (files.stopping && (p.total == 0 || p.count < p.total)) throw UserStop()
        val now = SystemClock.elapsedRealtime()
        if (totalChanged || now - lastTick >= 300 || p.count == p.total) {
            lastTick = now
            setProgressAsync(p.asData()).get()
        }
    }

    private suspend fun provider(spec: TaskSpec): CloudStorageProvider {
        val a = vault.accounts().singleOrNull { it.key == spec.account }
        check(a != null && vault.read("active") == a.key && !a.expired) { "请重新关联原账号 · Reconnect original drive" }
        val source = when {
            a.isOpenList -> OpenListDrive(OpenListEngine.shared(app,vault),a,database.documents()) { spec.rules.interval }
            a.isWebDav -> WebDavDrive(a,database.documents(),{ spec.rules.interval })
            a.isFolder -> DocumentTreeDrive(app.contentResolver,a,database.documents()) { spec.rules.interval }
            else -> AliyunDriveClient(a, vault::save, { spec.rules.interval })
        }
        check(source.profile().drive == spec.drive) { "网盘已变更 · Drive changed" }
        return source
    }

    private suspend fun runTask(spec: TaskSpec): TaskResult {
        if (files.stopping) throw UserStop()
        val cloud = provider(spec)
        val keys = vault.keys()
        val catalog = TmdbCatalog(keys.tmdb,spec.rules.language)
        val dao = database.dao()
        if (spec.kind == TaskKind.SCAN) {
            val repo = LibraryRepository(dao,cloud,spec.drive,catalog,CompatibleResolver(keys))
            val results = coroutineScope {
                val job = async { scanGroups(spec,repo,catalog,::progress) }
                while (!job.isCompleted) {
                    if (files.stopping) {
                        job.cancelAndJoin()
                        throw UserStop()
                    }
                    delay(180)
                }
                job.await()
            }
            return TaskResult(plans=results)
        }

        val runner = BatchRunner(dao,cloud,catalog,spec.drive,::progress)
        val batchId = requireNotNull(spec.batchId(id))
        val previous = database.history().batch(batchId)
        // The OS may reschedule a stopped Worker. Never replay a confirmed write after
        // losing its process: the per-file journal is authoritative for repair/undo.
        if (!files.claimWrite()) {
            val recovered = previous?.takeIf { it.drive == spec.drive }?.let {
                if (spec.kind == TaskKind.APPLY && it.status != "RUNNING") it else runner.interrupted(it)
            }
            return TaskResult(batchId=recovered?.id,error=app.getString(R.string.task_interrupted))
        }
        if (files.stopping) throw UserStop()
        val batch = try {
            when (spec.kind) {
                TaskKind.APPLY -> {
                    check(previous == null)
                    runner.execute(spec.origin.last().id,spec.path,spec.files,spec.rules,spec.folders,batchId)
                }
                TaskKind.RESTORE -> {
                    check(previous != null && previous == spec.batch && previous.drive == spec.drive) {
                        app.getString(R.string.history_changed)
                    }
                    runner.restoreOrRetry(previous,spec.retry)
                }
                else -> error("Invalid task")
            }
        } catch (stop: UserStop) {
            database.history().batch(batchId)?.let { runner.interrupted(it) }
            throw stop
        }
        return TaskResult(batchId=batch.id)
    }

    private suspend fun reconcile(spec: TaskSpec, result: TaskResult) {
        val bid = result.batchId ?: return
        val history = database.history()
        if (history.batch(bid)?.drive != spec.drive) return
        val folders = database.dao().entries(bid).filter { it.folder && it.status in listOf("DONE","UNDONE") }
        for (item in folders) history.renameStar(spec.drive,item.fileId,
            if (item.status == "DONE") item.newName else item.oldName)
        if (folders.isNotEmpty()) history.invalidate(spec.drive)
        if (vault.accounts().any { it.key == spec.account && !it.isFolder })
            HistoryRepository(database,spec.drive).mark()
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val spec = try { files.request() } catch (_: Exception) { return@withContext Result.failure() }
        files.result()?.let { return@withContext if (it.error == null) Result.success() else Result.failure() }
        val outcome = try {
            quietForeground(app, spec.kind)?.let { info ->
                // A deferred OS restart can be ineligible for a foreground service.
                try { setForeground(info) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: IllegalStateException) { /* continue as a regular worker */ }
            }
            runTask(spec)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: UserStop) {
            TaskResult(batchId=spec.batchId(id),stopped=true)
        } catch (e: Exception) {
            if (e is ExpiredGrant) vault.accounts().find { it.key==spec.account }?.let { vault.save(it.copy(expired=true)) }
            TaskResult(batchId=spec.batchId(id),error=e.reason(),expired=e is ExpiredGrant)
        }
        reconcile(spec,outcome)
        files.finish(outcome)
        if (outcome.error == null) Result.success(last.asData()) else Result.failure(last.asData())
    }
}
