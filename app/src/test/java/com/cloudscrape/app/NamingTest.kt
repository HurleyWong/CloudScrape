package com.cloudscrape.app

import com.cloudscrape.app.domain.*
import org.junit.Assert.*
import org.junit.Test

class NamingTest {
    private val r = Rules(archive = true)
    private val p = Parsed("","mkv",resolution = "1080p",source = "WEB-DL")
    private val m = Show(1,"沙丘","Dune",2021,false)
    @Test fun removeEmpty() = assertEquals("沙丘.2021.1080p.mkv",Naming.name(r,p,m,null))
    @Test fun forceYear() = assertEquals("沙丘.2021.mkv",Naming.name(r.copy(movie="{title}.{ext}"),p,m,null,true))
    @Test fun series() {
        val episode = Episode(2,3,"")
        assertEquals("沙丘.S02E03.1080p.WEB-DL.mkv",Naming.name(r,p,m.copy(tv=true),episode))
        assertEquals(listOf("沙丘 (2021)","Season 02"),Naming.folders(r,m,episode))
    }
    @Test fun specials() = assertEquals("沙丘.S00E01.幕后 制作.mkv",Naming.name(r,p,m.copy(tv=true),Episode(0,1,"幕后: 制作?")))
    @Test fun invalid() = assertFalse(Naming.valid("{title}.{unknown}.{ext}"))
}
