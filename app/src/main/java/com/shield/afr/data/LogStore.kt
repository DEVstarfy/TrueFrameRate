package com.shield.afr.data

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object LogStore {
    const val TAG = "TrueFrameRate"
    private const val MAX_ENTRIES = 200

    private val entries = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val lock = Any()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _flow = MutableStateFlow<List<LogEntry>>(emptyList())
    val flow: StateFlow<List<LogEntry>> = _flow.asStateFlow()

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun init() {
        if (entries.isEmpty()) {
            info("TrueFrameRate started")
        }
    }

    fun info(msg: String) = add(LogLevel.INFO, msg)
    fun ok(msg: String) = add(LogLevel.OK, msg)
    fun warn(msg: String) = add(LogLevel.WARN, msg)
    fun err(msg: String) = add(LogLevel.ERR, msg)

    private fun add(level: LogLevel, msg: String) {
        when (level) {
            LogLevel.ERR -> Log.e(TAG, msg)
            LogLevel.WARN -> Log.w(TAG, msg)
            else -> Log.i(TAG, msg)
        }
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val entry = LogEntry(ts, level, msg)
        val snapshot = synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(entry)
            entries.toList()
        }
        _flow.value = snapshot
        listeners.forEach { it() }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
        _flow.value = emptyList()
        listeners.forEach { it() }
    }

    fun snapshot(): List<LogEntry> = synchronized(lock) { entries.toList() }
}
