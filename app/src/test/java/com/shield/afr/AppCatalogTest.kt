package com.shield.afr

import com.shield.afr.data.AppCatalog
import com.shield.afr.data.AppRule
import com.shield.afr.data.InstalledAppInfo
import com.shield.afr.data.SwitchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCatalogTest {

    private val defaultPresets = listOf(
        AppRule("com.disney.disneyplus", "Disney+", enabled = true, fixedModeFps = 23.976, switchMode = SwitchMode.REOPEN),
        AppRule("com.netflix.ninja", "Netflix", enabled = true),
        AppRule("com.apple.atve.androidtv.appletv", "Apple TV", enabled = true),
        AppRule("org.xbmc.kodi", "Kodi", enabled = false)
    )

    @Test
    fun showsOnlyInstalledAppsWhilePreservingSavedV1Configs() {
        val savedV1 = listOf(
            // User customized Disney+ in v1.0.0
            AppRule("com.disney.disneyplus", "Disney+", enabled = true, fixedModeFps = null, switchMode = SwitchMode.PAUSE),
            // Saved Netflix from v1.0.0, NOT installed now
            AppRule("com.netflix.ninja", "Netflix", enabled = true),
            // Custom user app installed
            AppRule("com.stremio.one", "Stremio", enabled = true)
        )
        val installed = setOf("com.disney.disneyplus", "com.stremio.one")

        val visible = AppCatalog.filterInstalledRules(savedV1, defaultPresets, installed)
        assertEquals(2, visible.size)
        val disney = visible.first { it.packageName == "com.disney.disneyplus" }
        assertEquals(SwitchMode.PAUSE, disney.switchMode)
        assertEquals(null, disney.fixedModeFps)
        assertTrue(visible.any { it.packageName == "com.stremio.one" })
        assertFalse(visible.any { it.packageName == "com.netflix.ninja" })
    }

    @Test
    fun newlyInstalledPresetAutomaticallyAppearsWithDefaultPreset() {
        // User had saved list without Apple TV; now Apple TV gets installed
        val saved = listOf(
            AppRule("com.disney.disneyplus", "Disney+", enabled = true, fixedModeFps = 23.976, switchMode = SwitchMode.REOPEN)
        )
        val installed = setOf("com.disney.disneyplus", "com.apple.atve.androidtv.appletv")

        val visible = AppCatalog.filterInstalledRules(saved, defaultPresets, installed)
        assertEquals(2, visible.size)
        val apple = visible.first { it.packageName == "com.apple.atve.androidtv.appletv" }
        assertTrue(apple.enabled)
        assertEquals("Apple TV", apple.displayName)
    }

    @Test
    fun filtersIrrelevantSystemAppsAndExistingRulesWhenAdding() {
        val candidates = listOf(
            InstalledAppInfo("com.shield.afr", "ShieldAFR"),
            InstalledAppInfo("com.disney.disneyplus", "Disney+"),
            InstalledAppInfo("com.android.tv.settings", "Settings", isSystemApp = true),
            InstalledAppInfo("com.android.providers.media", "Media Storage", isSystemApp = true),
            InstalledAppInfo("com.google.android.gms", "Google Play services", isSystemApp = true),
            InstalledAppInfo("com.nvidia.stats", "NVIDIA Stats", isSystemApp = true),
            InstalledAppInfo("com.stremio.one", "Stremio"),
            InstalledAppInfo("org.videolan.vlc", "VLC")
        )

        val addable = AppCatalog.filterAddableApps(
            candidates = candidates,
            existingRulePackages = setOf("com.disney.disneyplus"),
            selfPackage = "com.shield.afr"
        )
        assertEquals(listOf("com.stremio.one", "org.videolan.vlc"), addable.map { it.packageName })
    }

    @Test
    fun detectsAppsWithLikelyNativeAfr() {
        assertTrue(AppCatalog.hasLikelyNativeAfr("org.xbmc.kodi", "Kodi"))
        assertTrue(AppCatalog.hasLikelyNativeAfr("net.kodinerds.maven.kodi21", "Kodi Nerds"))
        assertTrue(AppCatalog.hasLikelyNativeAfr("com.plexapp.android", "Plex"))
        assertTrue(AppCatalog.hasLikelyNativeAfr("net.gtvbox.videoplayer", "Vimu"))
        assertTrue(AppCatalog.hasLikelyNativeAfr("org.smarttube.stable", "SmartTube"))
        assertTrue(AppCatalog.hasLikelyNativeAfr("ar.tvplayer.tv", "TiviMate"))
        assertFalse(AppCatalog.hasLikelyNativeAfr("com.disney.disneyplus", "Disney+"))
        assertFalse(AppCatalog.hasLikelyNativeAfr("com.amazon.amazonvideo.livingroom", "Prime Video"))
    }
}
