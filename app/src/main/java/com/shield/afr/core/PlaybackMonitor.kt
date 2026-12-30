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
    private val positionRegex = Regex("""[{ ]position=(-?\d+)""")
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
        var currentPosition = 0L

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
                        description = currentDesc,
                        positionMs = currentPosition
                    )
                )
            }
            currentTag = ""
            currentPkg = null
            currentActive = false
            currentState = 0
            currentSpeed = 0f
            currentDesc = ""
            currentPosition = 0L
        }

        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r')
            if (line.contains("Sessions Stack -")) {
                inStack = true
                continue
            }
            if (!inStack) continue

            // End of the Sessions Stack section
            if (line.isNotEmpty() && !line.startsWith(" ")) {
                flushCurrent()
                break
            }

            // Header of a new session (4 spaces, not 6 or more)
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
                positionRegex.find(line)?.let {
                    currentPosition = it.groupValues[1].toLongOrNull() ?: 0L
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
     * Picks the most relevant session: one that is playing steadily in an enabled app,
     * otherwise the media button session or the first active one.
     */
    fun selectPrimarySession(
        dumpsysMediaSession: String,
        enabledPackages: Set<String>
    ): PlaybackSession? {
        val sessions = parseSessions(dumpsysMediaSession)
        if (sessions.isEmpty()) return null

        val mediaButtonPkg = mediaButtonRegex.find(dumpsysMediaSession)?.groupValues?.get(1)?.trim()

        // 1. Enabled app, playing steadily (state=3, speed about 1.0)
        sessions.firstOrNull { it.packageName in enabledPackages && it.isPlayingStable }?.let {
            return it
        }
        // 2. Enabled app, active even if paused or buffering
        sessions.firstOrNull { it.packageName in enabledPackages && it.active }?.let {
            return it
        }
        // 3. The media button session, if any
        if (mediaButtonPkg != null) {
            sessions.firstOrNull { it.packageName == mediaButtonPkg }?.let { return it }
        }
        // 4. The first active session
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
