package com.dex.speedometer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

private const val LEASE_ACTIVITY = "activity"

class SpeedViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = (app as SpeedApp).engine

    val state: StateFlow<SpeedUiState> = engine.state
    internal val trips = engine.trips

    fun onActivityStart() = engine.acquire(LEASE_ACTIVITY)

    fun onActivityStop() = engine.release(LEASE_ACTIVITY)

    fun setUnit(unit: SpeedUnit) = engine.setUnit(unit)

    fun resetTrip() = engine.resetTrip()

    fun calibrateLevel() = engine.calibrateLevel()
}
