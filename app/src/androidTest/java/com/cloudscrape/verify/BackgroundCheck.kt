package com.cloudscrape.verify

import android.app.Application
import android.content.Context
import androidx.work.WorkManager
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

/** Only invoked explicitly in an empty emulator. Uses OpenList's local driver, never a personal drive. */
internal suspend fun verifyBackground(context: Context, previewOnly: Boolean) = withContext(Dispatchers.IO) {
    val vault=Vault(context)
    check(vault.accounts().isEmpty() && vault.keys().tmdb.isEmpty()) { "Use a clean test emulator" }
    val app=context.applicationContext as Application
    val engine=OpenListEngine.shared(app,vault)
    val db=LibraryDatabase.open(app)
    val queue=TaskQueue(app)
    val key="ol-"+UUID.randomUUID()
    val root=File(context.cacheDir,key).apply { mkdirs() }
    val series=File(root,"远岸剧集").apply { mkdirs() }
    val count=if (previewOnly) 16 else 4
    for (n in 1..count) File(series,"Far.Shore.S01E$n.mkv").writeText("episode $n")
    File(series,"Far.Shore.S01E1.zh.srt").writeText("captions")
    File(root,"纪录片").mkdir()
    val mount=engine.call("admin/storage/create",buildJsonObject {
        put("mount_path","/$key")
        put("driver","Local")
        put("disable_index",true)
        put("addition",buildJsonObject { put("root_folder_path",root.path) }.toString())
    }).str("id").toInt()
    val account=Account(key,"","",nickname="影音整理测试",mountId=mount,remoteId=key)
    val rules=Rules(renameFolders=true,interval=400)
    val origin=listOf(CloudFile("root","","/",true))
    val store=OpenListDrive(engine,account,db.documents()) { 400 }
    try {
        vault.save(account)
        vault.put("active",key)
        db.dao().save(RuleEntity(json=codec.encodeToString(rules)))
        val folder=store.children("root").single { it.name==series.name }
        val hits=DriveSearchRepository(store).find("Shore",origin,false).toList().flatten()
        check(hits.size==count+1 && hits.all { it.path=="/远岸剧集" })
        val scan=TaskSpec(TaskKind.SCAN,key,key,rules,origin,groups=listOf(ScanGroup(origin,listOf(folder))))
        suspend fun await(task: TaskFiles): TaskResult {
            withTimeout(120000L) { queue.observe(task) {} }
            val result=checkNotNull(task.result()) { "No task result" }
            check(result.error==null) { result.error.orEmpty() }
            return result
        }
        val request=queue.submit(scan)
        // Blank API key prevents network requests. Replace the unmatched titles only
        // in the isolated test fixture to exercise a real review and write/undo cycle.
        val plans=await(request).plans.map { p ->
            val n=p.src.parsed.episode ?: error(p.src.file.name)
            p.copy(show=Show(123,"远岸","Far Shore",2025,true),
                episode=Episode(1,n,"Episode $n"),match=Match.EXACT,
                target="远岸.S01E"+n.toString().padStart(2,'0')+".mkv",note="")
        }.sortedBy { it.episode!!.number }
        check(plans.size==count)
        if (previewOnly) {
            request.finish(TaskResult(plans=plans))
            return@withContext
        }
        val spec=scan.copy(kind=TaskKind.APPLY,groups=emptyList(),files=plans.take(2))
        val applying=queue.submit(spec)
        check(runCatching { queue.submit(spec) }.isFailure)
        val result=await(applying)
        val batch=checkNotNull(db.history().batch(checkNotNull(result.batchId)))
        val rows=db.dao().entries(batch.id)
        check(rows.size==3 && rows.all { it.status=="DONE" }) { rows.toString() }
        check(File(series,"Far.Shore.S01E3.mkv").exists())
        check(File(series,"远岸.S01E01.zh.srt").exists())
        check(HistoryRepository(db,key).state().pending)
        val undo=TaskSpec(TaskKind.RESTORE,key,key,rules,origin,batch=batch)
        await(queue.submit(undo))
        check(db.history().batch(batch.id)?.status=="UNDONE")
        check(File(series,"Far.Shore.S01E1.zh.srt").exists())
        val stopped=queue.submit(spec.copy(files=plans))
        withTimeout(90000L) {
            queue.observe(stopped) { if (it.count >= 1) stopped.stop() }
        }
        check(stopped.result()?.stopped==true)
        check(db.dao().entries(stopped.id.toString()).size in 1..4)
        check(!stopped.claimWrite())
        check(WorkManager.getInstance(context).getWorkInfoById(stopped.id).get()!!.state.isFinished)
    } finally {
        if (!previewOnly) {
            vault.remove(key)
            vault.put("active","")
            engine.unmount(mount)
            root.deleteRecursively()
        }
        engine.stop()
    }
}
