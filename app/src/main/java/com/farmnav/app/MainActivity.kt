package com.farmnav.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.farmnav.app.ui.FarmNavApp
import com.farmnav.app.ui.FarmNavViewModel
import com.farmnav.app.ui.theme.FarmNavTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as FarmNavApplication
        setContent {
            FarmNavTheme {
                val vm: FarmNavViewModel = viewModel(
                    factory = FarmNavViewModel.factory(
                        repository = app.repository,
                        locationTracker = app.locationTracker,
                        voiceAnnouncer = app.voiceAnnouncer
                    )
                )
                FarmNavApp(viewModel = vm)
            }
        }
    }
}
