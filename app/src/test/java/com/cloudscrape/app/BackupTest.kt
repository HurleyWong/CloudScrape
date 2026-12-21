package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    private class Storage : CloudDrive {
        val files=linkedMapOf<String,CloudFile>()
        val removed=mutableListOf<String>()
        private val blobs=mutableMapOf<String,ByteArray>()
        var corrupt=false
        var interrupt=false
        var last=0
        override fun pages(parent:String)=flow { emit(files.values.filter { it.parent==parent }) }
        override suspend fun get(id:String)=files.getValue(id)
        override suspend fun profile()=Profile("unit","test")
        override suspend fun move(id:String,parent:String,ignore:Boolean)=error("Must not move files")
        override suspend fun rename(id:String,name:String,ignore:Boolean) {
            check(files.values.none { it.name==name })
            if (interrupt && name==CloudJournal.CURRENT && get(id).name.startsWith("history_upload")) {
                error("Simulated promotion failure")
            }
            files[id]=get(id).copy(name=name)
        }
        override suspend fun createFolder(parent:String,name:String):String {
            val id=(++last).toString()
            files[id]=CloudFile(id,parent,name,true)
            return id
        }
        override suspend fun upload(parent:String,name:String,bytes:ByteArray):String {
            val id=(++last).toString()
            files[id]=CloudFile(id,parent,name,size=bytes.size.toLong())
            blobs[id]=bytes
            return id
        }
        override suspend fun trash(id:String) {
            val file=get(id)
            check(!file.folder && file.name!=CloudJournal.CURRENT)
            removed+=file.name
            files.remove(id)
        }
        override suspend fun download(id:String)=if (corrupt) byteArrayOf(0) else blobs.getValue(id)
    }

    private val drive=Storage()
    private val cloud=CloudJournal(drive)
    private fun snap(revision:String)=HistoryFile("CloudScrape",1,revision,"unit",1,emptyList(),emptyList(),emptyList())

    @Test fun readOnlyProbeThenThreeGenerations()=runBlocking {
        assertNull(cloud.discover())
        assertTrue(drive.files.isEmpty())
        cloud.publish(snap("a"),"")
        cloud.publish(snap("b"),"a")
        cloud.publish(snap("c"),"b")
        assertEquals("c",cloud.discover()?.revision)
        assertEquals(listOf(CloudJournal.PREVIOUS),drive.removed)
        val prev=drive.files.values.single { it.name==CloudJournal.PREVIOUS }
        assertEquals("b",HistoryFile.parse(drive.download(prev.id)).revision)
    }
    @Test fun corruptedUploadDoesNotReplaceHistory()=runBlocking {
        cloud.publish(snap("a"),"")
        drive.corrupt=true
        assertTrue(runCatching { cloud.publish(snap("b"),"a") }.isFailure)
        drive.corrupt=false
        assertEquals("a",cloud.discover()?.revision)
        assertTrue(drive.removed.single().startsWith("history_upload_"))
    }
    @Test fun stalePhoneCannotReplaceNewerRevision()=runBlocking {
        cloud.publish(snap("old"),"")
        cloud.publish(snap("other-device"),"old")
        assertTrue(runCatching { cloud.publish(snap("stale"),"old") }.isFailure)
        assertEquals("other-device",cloud.discover()?.revision)
        assertTrue(drive.removed.all { it.startsWith("history_upload_") })
    }
    @Test fun failedPromotionRestoresReadableCopy()=runBlocking {
        cloud.publish(snap("a"),"")
        drive.interrupt=true
        assertTrue(runCatching { cloud.publish(snap("b"),"a") }.isFailure)
        assertEquals("a",cloud.discover()?.revision)
        assertTrue(drive.files.values.any { it.name==CloudJournal.CURRENT })
        assertTrue(drive.files.values.none { it.name.startsWith("history_upload_") })
    }
}
