package com.dex.speedometer

import android.app.Application

class SpeedApp : Application() {
    val engine: SpeedEngine by lazy { SpeedEngine(this) }
}
