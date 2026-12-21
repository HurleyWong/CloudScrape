package com.cloudscrape.verify
import android.app.Instrumentation
import android.os.Bundle
import android.os.Build
import com.cloudscrape.app.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.File
import com.cloudscrape.app.domain.*

class BridgeCheck : Instrumentation() {
    private var scenario: String? = null
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        scenario=arguments?.getString("scenario")
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            runBlocking {
                check(Build.HARDWARE in listOf("ranchu","goldfish"))
                if (scenario in setOf("work","preview")) {
                    verifyBackground(targetContext,scenario=="preview")
                    return@runBlocking
                }
                verifyDriveSort(targetContext)
                verifySummaries(targetContext)
                check(Vault(targetContext).accounts().isEmpty()) { "Use a clean emulator" }
                val engine=OpenListEngine(targetContext.applicationContext as android.app.Application,Vault(targetContext))
                val dir=File(targetContext.cacheDir,"test-"+java.util.UUID.randomUUID())
                dir.mkdirs()
                File(dir,"One.2024.1080p.mkv").writeText("content")
                File(dir,"One.2024.1080p.zh.srt").writeText("1234567890")
                val key="ol-"+java.util.UUID.randomUUID()
                val testDatabase="verify-$key.db"
                fun roomForTest()=androidx.room.Room.databaseBuilder(targetContext,LibraryDatabase::class.java,testDatabase).build()
                val storage=engine.call("admin/storage/create",buildJsonObject {
                    put("mount_path","/$key")
                    put("driver","Local")
                    put("disable_index",true)
                    put("addition",buildJsonObject { put("root_folder_path",dir.path) }.toString())
                })
                val id=storage.str("id").toInt()
                try {
                    val data=engine.call("fs/list",buildJsonObject {
                        put("path","/$key"); put("refresh",true); put("page",1); put("per_page",100)
                    })
                    check(data.str("total").toInt()>=2)
                    val account=Account(key,"","",nickname="Local",mountId=id)
                    val room = roomForTest()
                    val drive = OpenListDrive(engine,account,room.documents()) { 300 }
                    val profile = drive.profile()
                    val original = drive.children("root")
                    val file = original.single { it.name=="One.2024.1080p.mkv" && it.size==7L }
                    val sub = original.single { it.name=="One.2024.1080p.zh.srt" && it.size==10L }
                    val src = Source(file,MediaFilenameParser.parse(file.name),listOf(Link(sub,".zh.srt")))
                    val plan = Plan(src,Show(101,"Target","Target",2024,false),null,Match.EXACT,
                        target="Target.2024.1080p.mkv",folders=listOf("Target (2024)"))
                    val unused = TmdbCatalog("","en-US")
                    val batch = BatchRunner(room.dao(),drive,unused,profile.drive) {}
                        .execute("root","/",listOf(plan),Rules(archive=true))
                    val saved=room.dao().entries(batch.id)
                    check(batch.changed==2 && batch.failed==0) { saved.toString() }
                    check(drive.get(file.id).name==plan.target)
                    check(drive.get(sub.id).name=="Target.2024.1080p.zh.srt")
                    check(drive.get(file.id).parent!="root")
                    check(drive.upload("root","视 频+1.nfo","meta".toByteArray()).isNotBlank())
                    room.close()
                    engine.stop()
                    val reopened = roomForTest()
                    val fresh = OpenListDrive(engine,account,reopened.documents()) { 300 }
                    val rollback=BatchRunner(reopened.dao(),fresh,unused,profile.drive) {}.restoreOrRetry(batch)
                    check(rollback.status=="UNDONE") { reopened.dao().entries(batch.id).toString() }
                    check(fresh.get(file.id)==file && fresh.get(sub.id)==sub)
                    val duplicate=runCatching { fresh.rename(file.id,sub.name,true) }
                    check(duplicate.isFailure)
                    check(fresh.get(file.id)==file && fresh.get(sub.id)==sub)
                    val testDir=File(dir,"Unsorted").apply { mkdirs() }
                    File(testDir,"Film.mkv").writeText("sandbox")
                    val folder=fresh.children("root").single { it.name=="Unsorted" }
                    val child=fresh.children(folder.id).single()
                    val src2=Source(child,Parsed("Film","mkv"),lineage=listOf(folder))
                    val p2=Plan(src2,Show(100,"Film","Film",2025,false),null,Match.EXACT,"Film.2025.mkv")
                    val rules=Rules(renameFolders=true)
                    val planned=FolderPlanner.build(listOf(p2),rules)
                    val renamed=BatchRunner(reopened.dao(),fresh,unused,key) {}
                        .execute("root","/",listOf(p2),rules,planned)
                    check(renamed.changed==2 && renamed.failed==0) { reopened.dao().entries(renamed.id).toString() }
                    check(fresh.get(child.id).name=="Film.2025.mkv")
                    check(fresh.get(folder.id).name=="Film (2025)")
                    val deny=runCatching { fresh.trash(folder.id) }
                    check(deny.isFailure && File(dir,"Film (2025)").isDirectory)
                    val archive=HistoryRepository(reopened,key)
                    archive.mark()
                    val fileBackup=archive.snapshot()
                    val portable=HistoryFile.parse(fileBackup.encode())
                    val remote=CloudJournal(fresh)
                    check(remote.discover()==null)
                    remote.publish(portable,"")
                    check(remote.discover()?.revision==portable.revision)
                    val second=archive.snapshot()
                    remote.publish(second,portable.revision)
                    val fromCloud=checkNotNull(remote.discover())
                    check(fromCloud.revision==second.revision)
                    check(File(dir,CloudJournal.DIRECTORY+"/"+CloudJournal.PREVIOUS).isFile)
                    val newKey="ol-"+java.util.UUID.randomUUID()
                    val newId=engine.call("admin/storage/create",buildJsonObject {
                        put("mount_path","/$newKey"); put("driver","Local")
                        put("disable_index",true)
                        put("addition",buildJsonObject { put("root_folder_path",dir.path) }.toString())
                    }).str("id").toInt()
                    val clean=androidx.room.Room.inMemoryDatabaseBuilder(targetContext,LibraryDatabase::class.java).build()
                    try {
                        val restore=HistoryRepository(clean,newKey)
                        val reconnected=OpenListDrive(engine,account.copy(key=newKey,mountId=newId),clean.documents()) { 300 }
                        // Root was already browsed under the new mount before the restore prompt.
                        val newFolder=reconnected.children("root").single { it.name=="Film (2025)" }
                        check(newFolder.id!=folder.id)
                        check(restore.merge(fromCloud,true)==2)
                        check(restore.merge(fromCloud,true)==0)
                        val imported=checkNotNull(clean.history().batch(renamed.id))
                        val rows=clean.dao().entries(imported.id)
                        check(rows.size==2 && rows.last().folder && rows.last().fileId==newFolder.id)
                        val back=BatchRunner(clean.dao(),reconnected,unused,newKey) {}.restoreOrRetry(imported)
                        check(back.status=="UNDONE") { clean.dao().entries(imported.id).toString() }
                        check(File(dir,"Unsorted/Film.mkv").readText()=="sandbox")
                        check(restore.merge(fromCloud,false)==0)
                        check(clean.history().batch(imported.id)?.status=="UNDONE")
                        restore.delete(back)
                        check(clean.dao().entries(back.id).isEmpty())
                        check(restore.merge(fromCloud,false)==0 && clean.history().batch(back.id)==null)
                        check(restore.state().pending)
                    } finally {
                        clean.close()
                        engine.unmount(newId)
                    }
                    reopened.close()
                    engine.stop()
                    check(File(targetContext.noBackupFilesDir,"op/data.sealed").isFile)
                } finally {
                    engine.unmount(id)
                    dir.deleteRecursively()
                    targetContext.deleteDatabase(testDatabase)
                    engine.stop()
                }
            }
            result.putString("result",if (scenario in setOf("work","preview")) "PASS "+scenario else "PASS drive sort, history summaries, engine, folder tree, backup rotation, remount, dedup, rollback, deletion guard")
            finish(-1,result)
        } catch(t:Throwable) {
            result.putString("result",t.stackTraceToString().take(1200))
            finish(0,result)
        }
    }
}
