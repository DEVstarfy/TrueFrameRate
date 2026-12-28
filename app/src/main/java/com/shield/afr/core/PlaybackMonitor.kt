package com.shield.afr.core

import com.shield.afr.data.PlaybackSession

data class ResumedActivityInfo(
    val packageName: String,
    val className: String
) {
    val component: String
        get() = "$packageName/$className"

    val isPlaybackActivity: Boolean
        get() {
            val lower = className.lowercase()
            return lower.contains("playback") || lower.contains("playeractivity") || lower.contains(".player.")
        }
}

object PlaybackMonitor {
    private const val DISNEY_PACKAGE = "com.disney.disneyplus"
    private val mediaButtonRegex = Regex("""Media button session is\s+([^\s/]+)/([^\r\n]+)""")
    private val packageRegex = Regex("""^\s*package=([^\s]+)""")
    private val activeRegex = Regex("""^\s*active=(true|false)""")
    private val playbackStateRegex = Regex("""state=(\d+)""")
    private val speedRegex = Regex("""speed=(-?[0-9]+(?:\.[0-9]+)?)""")
    private val descriptionRegex = Regex("""description=(.+)$""")
    private val resumedActivityRegex = Regex(
        """(?:topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=][^\r\n]*?\s([a-zA-Z0-9._]+)/([a-zA-Z0-9._$]+)"""
    )

    fun parseSessions(dumpsysMediaSession: String): List<PlaybackSession> {
        val lines = dumpsysMediaSession.lines()
        val sessions = mutableListOf<PlaybackSession>()

        var inStack = false
        var currentTag = ""
        var currentPkg: String? = null
        var currentActive = false
        var currentState = 0
        var currentSpeed = 0f
        var currentDesc = ""

        fun flushCurrent() {
            val pkg = currentPkg
            if (!pkg.isNullOrBlank()) {
                sessions.add(
                    PlaybackSession(
                        packageName = pkg,
                        sessionTag = currentTag,
                        active = currentActive,
                        state = currentState,
                        speed = currentSpeed,
                        description = currentDesc
                    )
                )
            }
            currentTag = ""
            currentPkg = null
            currentActive = false
            currentState = 0
            currentSpeed = 0f
            currentDesc = ""
        }

        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r')
            if (line.contains("Sessions Stack -")) {
                inStack = true
                continue
            }
            if (!inStack) continue

            // Fin de la sección Sessions Stack
            if (line.isNotEmpty() && !line.startsWith(" ")) {
                flushCurrent()
                break
            }

            // Cabecera de nueva sesión (4 espacios, no 6+)
            if (line.startsWith("    ") && !line.startsWith("      ")) {
                flushCurrent()
                currentTag = line.trim()
                continue
            }

            packageRegex.find(line)?.let { currentPkg = it.groupValues[1].trim() }
            activeRegex.find(line)?.let { currentActive = it.groupValues[1] == "true" }
            if (line.contains("PlaybackState")) {
                playbackStateRegex.find(line)?.let {
                    currentState = it.groupValues[1].toIntOrNull() ?: 0
                }
                speedRegex.find(line)?.let {
                    currentSpeed = it.groupValues[1].toFloatOrNull() ?: 0f
                }
            }
            if (line.trimStart().startsWith("metadata:")) {
                descriptionRegex.find(line)?.let {
                    currentDesc = it.groupValues[1]
                        .split(",")
                        .map { part -> part.trim() }
                        .filter { part -> part.isNotEmpty() && part != "null" }
                        .joinToString(" · ")
                }
            }
        }
        flushCurrent()
        return sessions
    }

    /**
     * Selecciona la sesión más relevante: prioriza la sesión con reproducción activa estable
     * en la lista blanca; si no, la sesión de botones multimedia o la primera activa.
     */
    fun selectPrimarySession(
        dumpsysMediaSession: String,
        enabledPackages: Set<String>
    ): PlaybackSession? {
        val sessions = parseSessions(dumpsysMediaSession)
        if (sessions.isEmpty()) return null

        val mediaButtonPkg = mediaButtonRegex.find(dumpsysMediaSession)?.groupValues?.get(1)?.trim()

        // 1. Sesión whitelisted reproduciendo estable (state=3, speed ~1.0)
        sessions.firstOrNull { it.packageName in enabledPackages && it.isPlayingStable }?.let {
            return it
        }
        // 2. Sesión whitelisted activa aunque esté en pausa/buffering (para histéresis)
        sessions.firstOrNull { it.packageName in enabledPackages && it.active }?.let {
            return it
        }
        // 3. Sesión de botones multimedia si existe
        if (mediaButtonPkg != null) {
            sessions.firstOrNull { it.packageName == mediaButtonPkg }?.let { return it }
        }
        // 4. Primera sesión activa
        return sessions.firstOrNull { it.active } ?: sessions.firstOrNull()
    }

    fun parseResumedActivity(dumpsysActivity: String): ResumedActivityInfo? {
        val match = resumedActivityRegex.find(dumpsysActivity) ?: return null
        val pkg = match.groupValues[1]
        val rawCls = match.groupValues[2]
        val fullCls = if (rawCls.startsWith(".")) pkg + rawCls else rawCls
        return ResumedActivityInfo(packageName = pkg, className = fullCls)
    }

    fun parseResumedPackage(dumpsysActivity: String): String? {
        return parseResumedActivity(dumpsysActivity)?.packageName
    }

    /**
     * Safety guard before sending KEYCODE_BACK for Reopen strategy (especially Disney+).
     * Prevents firing BACK if:
     * - Foreground left the expected app
     * - Disney+ already exited PlaybackActivity (e.g., returned to details/home/credits)
     * - Live playback session changed or stopped playing stably (e.g., automatic episode transition)
     */
    fun isSafeToSendBackForReopen(
        expectedPackage: String,
        expectedSessionKey: String,
        resumedActivity: ResumedActivityInfo?,
        liveSession: PlaybackSession?,
        inEpisodeTransitionCooldown: Boolean = false
    ): Boolean {
        if (inEpisodeTransitionCooldown) return false
        if (resumedActivity != null) {
            if (resumedActivity.packageName != expectedPackage) return false
            if (expectedPackage == DISNEY_PACKAGE && !resumedActivity.isPlaybackActivity) {
                return false
            }
        }
        if (liveSession != null) {
            if (liveSession.packageName != expectedPackage) return false
            if (liveSession.sessionKey != expectedSessionKey) return false
            if (!liveSession.isPlayingStable) return false
        }
        return true
    }
}
