package com.smartfrisbee.telemetry

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.ui.MainViewModel
import com.smartfrisbee.telemetry.ui.navigation.SmartFrisbeeApp
import com.smartfrisbee.telemetry.ui.theme.SmartFrisbeeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.androidFactory(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        syncPermissionState()
        setContent {
            SmartFrisbeeTheme {
                SmartFrisbeeApp(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncPermissionState()
    }

    private fun syncPermissionState() {
        val missing = BlePermissionHelper.missingPermissions(this)
        viewModel.refreshPermissions(
            granted = missing.isEmpty(),
            missingPermissions = missing,
        )
    }
}
