/* Copyright (C) 2026 SFG545. Licensed under the GNU AGPL v3 or later. */

package dev.sfg.orchard.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOfflineBannerTest {
    @Test
    fun `a failed Home load while online names the error instead of claiming no connection`() {
        assertEquals("Home couldn't load" to "Sign in again to load Home.", offlineBannerText(0, "Sign in again to load Home."))
        assertEquals("Home couldn't load", offlineBannerText(3, " ").first)
    }

    @Test
    fun `a real offline state keeps the offline wording`() {
        assertEquals("Offline Mode" to "No internet connection detected", offlineBannerText(0, null))
        assertEquals("Offline Mode" to "Showing downloaded music (1 song)", offlineBannerText(1, null))
    }
}
