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
    override suspend fun saveAll(scans: List<ScanEntity>) { scans.forEach { this.scans[it.id] = it } }
    override suspend fun cached(drive: String,id: String) = scans[id]
    override suspend fun cachedBatch(drive: String, ids: List<String>) = ids.mapNotNull { scans[it] }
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

    @Test fun collidingFolderRenamesResolveChronologicallyAndUndoCleanly()=runBlocking {
        val d2Id = drive.createFolder("root", "Avatar.4K")
        val d1Id = drive.createFolder("root", "Avatar.1080p")
        // Explicitly give d1 an earlier timestamp than d2, and pass d2 before d1 to verify strict chronological order.
        val d1 = drive.get(d1Id).copy(createdAt = 1000L, updatedAt = 1000L)
        val d2 = drive.get(d2Id).copy(createdAt = 2000L, updatedAt = 2000L)
        val tasks = listOf(
            FolderPlan(d2, "阿凡达 (2009)", 1, setOf("f2")),
            FolderPlan(d1, "阿凡达 (2009)", 1, setOf("f1"))
        )
        val batch = runner().execute("root", "/", emptyList(), rules.copy(renameFiles = false, renameFolders = true), tasks)
        assertEquals("DONE", batch.status)
        assertEquals(0, batch.failed)
        assertEquals(2, batch.changed)
        assertEquals("阿凡达 (2009)-1", drive.get(d1Id).name)
        assertEquals("阿凡达 (2009)-2", drive.get(d2Id).name)

        // Add a third folder targeting the same name while -1 and -2 already exist unselected on the drive.
        val d3Id = drive.createFolder("root", "Avatar.Remux")
        val d3 = drive.get(d3Id).copy(createdAt = 3000L, updatedAt = 3000L)
        val batch2 = runner().execute("root", "/", emptyList(), rules.copy(renameFiles = false, renameFolders = true),
            listOf(FolderPlan(d3, "阿凡达 (2009)", 1, setOf("f3"))))
        assertEquals("DONE", batch2.status)
        assertEquals("阿凡达 (2009)-3", drive.get(d3Id).name)

        // Undo restores all folders cleanly without conflicts.
        assertEquals("UNDONE", runner().restoreOrRetry(batch2).status)
        assertEquals("Avatar.Remux", drive.get(d3Id).name)
        assertEquals("UNDONE", runner().restoreOrRetry(batch).status)
        assertEquals("Avatar.1080p", drive.get(d1Id).name)
        assertEquals("Avatar.4K", drive.get(d2Id).name)
    }

    @Test fun chainedFolderRenamesOrderWithoutTransientConflict()=runBlocking {
        // Folder A is currently "Film (2024)" (earlier), Folder B is currently "Film (2024)-1" (later).
        // When both rename to "Film (2024)-1" and "Film (2024)-2", B must execute before A so "Film (2024)-1" is vacated first.
        val aId = drive.createFolder("root", "Film (2024)")
        val bId = drive.createFolder("root", "Film (2024)-1")
        val a = drive.get(aId).copy(createdAt = 1000L)
        val b = drive.get(bId).copy(createdAt = 2000L)
        val tasks = listOf(
            FolderPlan(a, "Film (2024)-1", 1, setOf("fa")),
            FolderPlan(b, "Film (2024)-2", 1, setOf("fb"))
        )
        val batch = runner().execute("root", "/", emptyList(), rules.copy(renameFiles = false, renameFolders = true), tasks)
        assertEquals("DONE", batch.status)
        assertEquals(0, batch.failed)
        assertEquals("Film (2024)-1", drive.get(aId).name)
        assertEquals("Film (2024)-2", drive.get(bId).name)

        // Reversed undo executes A ("Film (2024)-1" -> "Film (2024)") before B ("Film (2024)-2" -> "Film (2024)-1").
        assertEquals("UNDONE", runner().restoreOrRetry(batch).status)
        assertEquals("Film (2024)", drive.get(aId).name)
        assertEquals("Film (2024)-1", drive.get(bId).name)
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
