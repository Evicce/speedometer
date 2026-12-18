package com.dex.speedometer

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.dex.speedometer.ui.SpeedometerApp
import com.dex.speedometer.ui.theme.SpeedTheme

class MainActivity : ComponentActivity() {

    private val viewModel: SpeedViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            SpeedTheme {
                SpeedometerApp(viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onActivityStart()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onActivityStop()
    }
}
