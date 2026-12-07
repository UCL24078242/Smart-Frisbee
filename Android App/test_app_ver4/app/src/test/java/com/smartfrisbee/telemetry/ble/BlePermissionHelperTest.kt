package com.smartfrisbee.telemetry.ble

import android.Manifest
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlePermissionHelperTest {

    @Test
    fun legacyApi26And30RequireAccessFineLocationOnly() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(sdkInt = Build.VERSION_CODES.O),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(sdkInt = Build.VERSION_CODES.R),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.scanPermissions(sdkInt = Build.VERSION_CODES.R),
        )
        assertTrue(BlePermissionHelper.connectPermissions(sdkInt = Build.VERSION_CODES.R).isEmpty())
    }

    @Test
    fun api31And35RequireBluetoothScanAndBluetoothConnect() {
        val expected = listOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
        assertEquals(
            expected,
            BlePermissionHelper.requiredPermissions(sdkInt = Build.VERSION_CODES.S),
        )
        assertEquals(
            expected,
            BlePermissionHelper.requiredPermissions(sdkInt = 35),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN),
            BlePermissionHelper.scanPermissions(sdkInt = Build.VERSION_CODES.S),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.connectPermissions(sdkInt = 35),
        )
    }
}
