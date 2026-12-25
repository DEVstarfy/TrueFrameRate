package com.shield.afr

import android.app.Application
import com.shield.afr.data.LogStore
import com.shield.afr.data.PrefsStore

class ShieldAfrApp : Application() {
    lateinit var prefs: PrefsStore
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = PrefsStore(this)
        LogStore.init()
    }

    companion object {
        lateinit var instance: ShieldAfrApp
            private set
    }
}
