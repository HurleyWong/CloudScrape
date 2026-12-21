package com.cloudscrape.app

import com.cloudscrape.app.ui.theme.Appearance
import org.junit.Assert.*
import org.junit.Test

class AppearanceTest {
    @Test fun freshInstallAndUnknownValuesFollowTheDevice() {
        listOf(null, "", "unknown").forEach { key ->
            assertEquals(Appearance.SYSTEM, Appearance.from(key))
        }
    }

    @Test fun preferenceRoundTrips() {
        Appearance.entries.forEach { assertEquals(it, Appearance.from(it.key)) }
    }

    @Test fun onlyAutomaticModeTracksSystemChanges() {
        for (night in listOf(false, true)) {
            assertEquals(night, Appearance.SYSTEM.isDark(night))
            assertTrue(Appearance.DARK.isDark(night))
            assertFalse(Appearance.LIGHT.isDark(night))
        }
    }
}
