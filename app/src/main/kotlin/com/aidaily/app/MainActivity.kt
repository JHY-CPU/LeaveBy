package com.aidaily.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.DailyApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DailyApplication).container
        setContent {
            val viewModel: AppViewModel = viewModel(factory = AppViewModel.factory(container))
            DailyApp(viewModel)
        }
    }
}
