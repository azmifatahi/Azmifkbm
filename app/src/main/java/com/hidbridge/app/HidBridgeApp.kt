package com.hidbridge.app

import android.app.Application
import android.content.Context
import com.hidbridge.app.transport.ConnectionController

class HidBridgeApp : Application() {

    val connections: ConnectionController by lazy { ConnectionController(this) }

    companion object {
        lateinit var instance: HidBridgeApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }
}

/** Tiny helper so any component can grab an application context. */
val Context.appContext: Context get() = applicationContext
