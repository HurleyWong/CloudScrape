package com.cloudscrape.app

import com.cloudscrape.app.domain.*
import com.cloudscrape.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

private class Memory : LibraryDao {
    val rows = mutableMapOf<Long,ChangeEntity>()
    val scans = mutableMapOf<String,ScanEntity>()
    var last: BatchEntity? = null
    override suspend fun save(scan: ScanEntity) { scans[scan.id] = scan }
    override suspend fun cached(drive: String,id: String) = scans[id]
    override suspend fun prune(before: Long) {}
    override suspend fun save(rules: RuleEntity) {}
    override suspend fun rules(): RuleEntity? = null
    override suspend fun save(favorite: FavoriteEntity) {}
    override suspend fun forget(favorite: FavoriteEntity) {}
    override suspend fun favorites(drive: String) = emptyList<FavoriteEntity>()
    override suspend fun save(batch: BatchEntity) { last=batch }
    override fun batches() = flowOf(listOfNotNull(last))
    override suspend fun entries(id: String) = rows.values.filter { it.batch == id }
    override suspend fun record(change: ChangeEntity): Long {
        val n = rows.size.toLong()+1
        rows[n] = change.copy(key=n)
        return n
    }
    override suspend fun update(change: ChangeEntity) { rows[change.key] = change }
}

class WorkflowTest {
    private val db = Memory()
    private val drive = DemoDrive()
    private val catalog = DemoCatalog()
    private val rules = Rules()
    private val root = CloudFile("root","","/",true)
    private fun runner(c: CloudStorageProvider=drive) = BatchRunner(db,c,catalog,"demo") {}
    private suspend fun preview() = LibraryRepository(db,drive,"demo",catalog,null)
        .scan(root,listOf(drive.get("movies")),rules).toList().flatten()

    @Test fun dryRunStrictAndLoose() = runBlocking {
        val before = drive.get("f1")
        val result = preview()
        assertEquals(2,result.size)
        assertEquals(before,drive.get("f1"))
        assertTrue(db.rows.isEmpty())
        val video = drive.get("f5")
        val src = Source(video,MediaFilenameParser.parse(video.name))
        val m = MatchUseCase(catalog)
        assertFalse(m.match(src,rules).ready)
        val loose = m.match(src,rules.copy(strict=false))
        assertTrue(loose.ready)
        assertEquals(Match.REVIEW,loose.match)
    }
    @Test fun suffixAndRollback() = runBlocking {
        val orig = drive.get("f1")
        val p = preview().first()
        drive.upload("movies",p.target,byteArrayOf(1))
        val skipped = runner().execute("root","/",listOf(p),rules)
        assertEquals(2,skipped.skipped)
        val batch = runner().execute("root","/",listOf(p),rules.copy(conflict=Conflict.SUFFIX))
        assertEquals(2,batch.changed)
        assertTrue(drive.get("f1").stem.endsWith(" (2)"))
        assertEquals(drive.get("f1").stem+".zh-Hans.srt",drive.get("sub").name)
        runner().restoreOrRetry(batch)
        assertEquals(orig,drive.get("f1"))
    }
    @Test fun partialMoveAndRetry() = runBlocking {
        val fault = object: CloudStorageProvider by drive {
            override suspend fun rename(id: String, name: String, ignore: Boolean) {
                if (id == "f1") error("Injected rename failure")
                drive.rename(id,name,ignore)
            }
        }
        val before = drive.get("f1")
        val plans = preview().map { it.copy(folders=listOf("Films")) }
        val b = runner(fault).execute("root","/",plans,rules.copy(archive=true))
        assertEquals(1,b.failed)
        assertEquals(1,b.changed)
        assertNotEquals(before.parent,drive.get("f1").parent)
        val key = db.entries(b.id).single { it.status == "FAILED" }.key
        val fixed = runner().restoreOrRetry(b,key)
        assertEquals(0,fixed.failed)
        assertEquals(plans.first().target,drive.get("f1").name)
        runner().restoreOrRetry(fixed)
        assertEquals(before,drive.get("f1"))
    }
    @Test fun unrelatedRenameNotOverwritten() = runBlocking {
        val b = runner().execute("root","/",preview(),rules)
        drive.rename("f1","Changed elsewhere.mkv")
        val after = runner().restoreOrRetry(b)
        assertEquals(1,after.failed)
        assertEquals("Changed elsewhere.mkv",drive.get("f1").name)
        assertEquals("UNDONE",db.entries(b.id).first { it.fileId=="f2" }.status)
    }

    @Test fun createdAssetsDoNotChangeRollbackScope() = runBlocking {
        val orig = drive.get("f1")
        val b = runner().execute("root","/",preview().take(1),rules.copy(nfo=true,poster=true))
        val created = db.entries(b.id).filter { it.generated }
        assertEquals(2,created.size)
        runner().restoreOrRetry(b)
        assertEquals(orig,drive.get("f1"))
        assertTrue(created.all { drive.get(it.fileId).name == it.newName })
    }

    @Test fun videosAndSidecarsFirstThenFolderAndReverseOnUndo()=runBlocking {
        val trace=mutableListOf<String>()
        val instrumented=object:CloudStorageProvider by drive {
            override suspend fun rename(id:String,name:String,ignore:Boolean) {
                trace+=id
                drive.rename(id,name,ignore)
            }
        }
        val plan=preview().first()
        val folder=FolderPlan(drive.get("movies"),"Interstellar (2014)",1,setOf(plan.id))
        val batch=runner(instrumented).execute("root","/",listOf(plan),rules.copy(renameFolders=true),listOf(folder,folder))
        assertEquals(listOf("f1","sub","movies"),trace)
        assertEquals(listOf("FILE","FILE","FOLDER"),db.entries(batch.id).map { it.itemType })
        trace.clear()
        assertEquals("UNDONE",runner(instrumented).restoreOrRetry(batch).status)
        assertEquals(listOf("movies","sub","f1"),trace)
    }

    @Test fun folderOnlyAndManualRenameCanUndo()=runBlocking {
        val file=drive.get("f1")
        val dir=drive.get("movies")
        val task=FolderPlan(dir,"Test",1,setOf(file.id))
        val batch=runner().execute("root","/",emptyList(),rules.copy(renameFiles=false,renameFolders=true),listOf(task))
        assertEquals(1,batch.changed)
        assertTrue(db.entries(batch.id).single().folder)
        assertEquals(file,drive.get("f1"))
        runner().restoreOrRetry(batch)
        assertEquals(dir,drive.get("movies"))
        val manual=runner().manual(file,"New.mkv","/movies")
        assertEquals(1,manual.changed)
        assertEquals("New.mkv",drive.get(file.id).name)
        runner().restoreOrRetry(manual)
        assertEquals(file,drive.get("f1"))
    }
}
