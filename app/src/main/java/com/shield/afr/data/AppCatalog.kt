package com.shield.afr.data

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean = false,
    val isUpdatedSystemApp: Boolean = false
)

object AppCatalog {
    private val nativeAfrPackages = setOf(
        "org.xbmc.kodi",
        "net.kodinerds.maven.kodi21",
        "com.plexapp.android",
        "net.gtvbox.videoplayer",
        "org.smarttube.stable",
        "com.teamsmart.videomanager.tv",
        "ar.tvplayer.tv"
    )

    private val nativeAfrKeywords = listOf(
        "kodi",
        "plex",
        "vimu",
        "smarttube",
        "tivimate"
    )

    private val irrelevantSystemPackages = setOf(
        "com.android.vending",
        "com.android.settings",
        "com.android.tv.settings",
        "com.android.systemui",
        "com.android.shell",
        "com.android.bluetooth",
        "com.android.captiveportallogin",
        "com.android.documentsui",
        "com.android.packageinstaller",
        "com.google.android.backdrop",
        "com.google.android.katniss",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.tvlauncher",
        "com.google.android.tvrecommendations",
        "com.google.android.tts",
        "com.google.android.webview",
        "com.google.android.marvin.talkback",
        "com.nvidia.tegrazone3",
        "com.nvidia.nvgamecast",
        "com.nvidia.shieldtech.proxy",
        "com.nvidia.shield.nvcustomize",
        "com.nvidia.ota",
        "com.nvidia.feedback"
    )

    private val irrelevantSystemPrefixes = listOf(
        "com.android.providers.",
        "com.android.inputmethod.",
        "com.android.internal.",
        "com.android.server.",
        "com.android.theme.",
        "com.android.keychain",
        "com.android.networkstack",
        "com.android.certinstaller",
        "com.android.companiondevicemanager",
        "com.android.credentialmanager",
        "com.android.cts.",
        "com.android.dynsystem",
        "com.android.externalstorage",
        "com.android.localtransport",
        "com.android.location.",
        "com.android.managedprovisioning",
        "com.android.mms.",
        "com.android.ons",
        "com.android.pacprocessor",
        "com.android.printspooler",
        "com.android.proxyhandler",
        "com.android.sharedstoragebackup",
        "com.android.statementservice",
        "com.android.vpndialogs",
        "com.android.wallpaper",
        "com.google.android.inputmethod.",
        "com.google.android.ext.",
        "com.google.android.onetimeinitializer",
        "com.google.android.overlay.",
        "com.google.android.permissioncontroller",
        "com.google.android.printservice",
        "com.nvidia.shield.",
        "com.nvidia.stats",
        "com.nvidia.diag",
        "android"
    )

    /**
     * Merges persisted rules (v1.0.0+) with default presets so newly installed preset apps
     * automatically appear with their preset config, while showing ONLY installed apps in the UI.
     */
    fun filterInstalledRules(
        savedRules: List<AppRule>,
        defaultPresets: List<AppRule>,
        installedPackages: Set<String>
    ): List<AppRule> {
        val merged = linkedMapOf<String, AppRule>()
        for (rule in savedRules) {
            merged[rule.packageName] = rule
        }
        for (preset in defaultPresets) {
            merged.putIfAbsent(preset.packageName, preset)
        }
        return merged.values
            .filter { it.packageName in installedPackages }
            .sortedWith(compareByDescending<AppRule> { it.enabled }.thenBy { it.displayName.lowercase() })
    }

    /**
     * Filters installed apps eligible for "+ Add app" dialog:
     * excludes self, apps already visible in the rules list, and irrelevant system apps.
     */
    fun filterAddableApps(
        candidates: List<InstalledAppInfo>,
        existingRulePackages: Set<String>,
        selfPackage: String
    ): List<InstalledAppInfo> {
        return candidates
            .distinctBy { it.packageName }
            .filter { app ->
                app.packageName != selfPackage &&
                    app.packageName !in existingRulePackages &&
                    !isIrrelevantSystemApp(app)
            }
            .sortedBy { it.label.lowercase() }
    }

    fun isIrrelevantSystemApp(app: InstalledAppInfo): Boolean {
        val pkg = app.packageName
        if (pkg in irrelevantSystemPackages) return true
        if (irrelevantSystemPrefixes.any { prefix ->
                if (prefix == "android") pkg == "android" || pkg.startsWith("android.")
                else pkg.startsWith(prefix)
            }
        ) {
            return true
        }
        if (pkg.contains(".overlay", ignoreCase = true) ||
            pkg.contains(".rro", ignoreCase = true)
        ) {
            return true
        }
        // Hide pure un-updated system utilities with package-like names only if truly system
        if (app.isSystemApp && !app.isUpdatedSystemApp &&
            (pkg.startsWith("com.android.") || pkg.startsWith("com.nvidia."))
        ) {
            return true
        }
        return false
    }

    fun hasLikelyNativeAfr(packageName: String, label: String = ""): Boolean {
        if (packageName in nativeAfrPackages) return true
        val lowerPkg = packageName.lowercase()
        val lowerLabel = label.lowercase()
        return nativeAfrKeywords.any { kw ->
            lowerPkg.contains(kw) || lowerLabel.contains(kw)
        }
    }
}
