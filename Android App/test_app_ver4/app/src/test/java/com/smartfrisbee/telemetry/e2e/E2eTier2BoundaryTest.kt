package com.smartfrisbee.telemetry.e2e

import android.Manifest
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.smartfrisbee.telemetry.analysis.MagnetometerRpmEstimator
import com.smartfrisbee.telemetry.analysis.SessionProcessor
import com.smartfrisbee.telemetry.analysis.ThrowPhase
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.ble.GattDisconnectedException
import com.smartfrisbee.telemetry.ble.GattOperationInitiationException
import com.smartfrisbee.telemetry.ble.GattOperationQueue
import com.smartfrisbee.telemetry.ble.GattOperationTimeoutException
import com.smartfrisbee.telemetry.ble.GattOperationType
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TransferProgress
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.ui.DiscBadgeInfo
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.MainViewModel
import com.smartfrisbee.telemetry.ui.charts.AccelPlotUnit
import com.smartfrisbee.telemetry.ui.charts.ChartSeriesSpec
import com.smartfrisbee.telemetry.ui.charts.PlotViewport
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.charts.TimeDomain
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Tier 2 E2E Boundary, Corner Case & Negative Error-Handling Test Suite:
 * 5 distinct boundary/negative tests per feature across all 20 features (F1..F20 = 100 tests).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier2BoundaryTest {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    // =========================================================================
    // F1: Toolchain & Build / APK Structure (Boundary & Negative Checks)
    // =========================================================================

    @Test
    fun t2_f01_01_minSdkAndTargetSdkEnforceAndroid8ToAndroid15Bounds() {
        val gradle = AppManifestInspector.appBuildGradleKts()
        val minSdk = Regex("""minSdk\s*=\s*(\d+)""").find(gradle)?.groupValues?.get(1)?.toInt()
        val targetSdk = Regex("""targetSdk\s*=\s*(\d+)""").find(gradle)?.groupValues?.get(1)?.toInt()
        val compileSdk = Regex("""compileSdk\s*=\s*(\d+)""").find(gradle)?.groupValues?.get(1)?.toInt()

        assertNotNull(minSdk)
        assertNotNull(targetSdk)
        assertNotNull(compileSdk)
        assertTrue("minSdk must be >= 26", minSdk!! >= 26)
        assertTrue("targetSdk must be >= 31 for Android 12 BLE permissions", targetSdk!! >= 31)
        assertTrue("compileSdk ($compileSdk) must be >= targetSdk ($targetSdk)", compileSdk!! >= targetSdk)
    }

    @Test
    fun t2_f01_02_releaseBuildTypeAndVersionMetadataConfiguredForV4() {
        val gradle = AppManifestInspector.appBuildGradleKts()
        val versionCode = Regex("""versionCode\s*=\s*(\d+)""").find(gradle)?.groupValues?.get(1)?.toInt()
        val versionName = Regex("""versionName\s*=\s*"([^"]+)"""").find(gradle)?.groupValues?.get(1)

        assertEquals(4, versionCode)
        assertEquals("4.0", versionName)
        assertTrue(gradle.contains("proguard-android-optimize.txt"))
        assertTrue(gradle.contains("proguard-rules.pro"))
    }

    @Test
    fun t2_f01_03_unitTestDefaultsAndGradlePropertiesConfigured() {
        val gradle = AppManifestInspector.appBuildGradleKts()
        val props = AppManifestInspector.gradleProperties()

        assertTrue(gradle.contains("kotlinx-coroutines-test"))
        assertTrue(props.contains("android.nonTransitiveRClass=true"))
        assertTrue(props.contains("kotlin.code.style=official"))
    }

    @Test
    fun t2_f01_04_requiredResourceFilesAndMainActivityExist() {
        val themesXml = AppManifestInspector.readProjectFile("app/src/main/res/values/themes.xml")
        val mainActivity = AppManifestInspector.readProjectFile("app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt")

        assertTrue(themesXml.contains("Theme.SmartFrisbeeTelemetry"))
        assertTrue(mainActivity.contains("ComponentActivity"))
        assertTrue(mainActivity.contains("SmartFrisbeeTheme"))
    }

    @Test
    fun t2_f01_05_esp32FirmwareMatchesV3RawContractAndDemoGeneratorRemoved() {
        val workspaceRoot = AppManifestInspector.findProjectRoot().parentFile?.parentFile
        assertNotNull(workspaceRoot)
        val inoFile = File(workspaceRoot, "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino")
        assertTrue("Missing .ino file at ${inoFile.absolutePath}", inoFile.isFile)
        val inoText = inoFile.readText(Charsets.UTF_8)
        assertTrue(inoText.contains("RawTelemetrySample must be 24 bytes"))
        assertTrue(inoText.contains("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f"))
        assertTrue(inoText.contains("BLE_MAX_SAMPLES_PER_CHUNK"))

        val demoFile = File(
            AppManifestInspector.findProjectRoot(),
            "app/src/main/java/com/smartfrisbee/telemetry/analysis/DemoThrowGenerator.kt",
        )
        assertFalse("DemoThrowGenerator.kt must not exist in v3", demoFile.exists())
    }

    // =========================================================================
    // F2: AndroidManifest BLE Permissions & FileProvider (Boundaries & Negative)
    // =========================================================================

    @Test
    fun t2_f02_01_android12BlePermissionsOmitMaxSdkAndLocationFeatureIsOptional() {
        val manifest = AppManifestInspector.manifestXml()
        val permissions = AppManifestInspector.parseXmlElements(manifest, "uses-permission")
        val byName = permissions.associateBy { with(AppManifestInspector) { it.androidAttr("name") } }

        val scanPerm = byName["android.permission.BLUETOOTH_SCAN"]!!
        assertEquals("", with(AppManifestInspector) { scanPerm.androidAttr("maxSdkVersion") })
        val connectPerm = byName["android.permission.BLUETOOTH_CONNECT"]!!
        assertEquals("", with(AppManifestInspector) { connectPerm.androidAttr("maxSdkVersion") })

        val features = AppManifestInspector.parseXmlElements(manifest, "uses-feature")
        val locationFeature = features.firstOrNull {
            with(AppManifestInspector) { it.androidAttr("name") == "android.hardware.location" }
        }
        assertNotNull(locationFeature)
        assertEquals("false", with(AppManifestInspector) { locationFeature!!.androidAttr("required") })
    }

    @Test
    fun t2_f02_02_permissionHelperTransitionsExactlyAtApi30ToApi31Boundary() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(26),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.R),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.scanPermissions(Build.VERSION_CODES.R),
        )
        assertTrue(BlePermissionHelper.connectPermissions(Build.VERSION_CODES.R).isEmpty())

        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.S),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN),
            BlePermissionHelper.scanPermissions(Build.VERSION_CODES.S),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.connectPermissions(Build.VERSION_CODES.S),
        )
    }

    @Test
    fun t2_f02_03_mainActivityDeclaresExportedTrueAndLauncherIntentFilter() {
        val manifest = AppManifestInspector.manifestXml()
        val activities = AppManifestInspector.parseXmlElements(manifest, "activity")
        val mainActivity = activities.firstOrNull {
            with(AppManifestInspector) { it.androidAttr("name") == ".MainActivity" }
        }
        assertNotNull(mainActivity)
        assertEquals("true", with(AppManifestInspector) { mainActivity!!.androidAttr("exported") })

        val actions = AppManifestInspector.parseXmlElements(manifest, "action")
        val categories = AppManifestInspector.parseXmlElements(manifest, "category")
        assertTrue(actions.any { with(AppManifestInspector) { it.androidAttr("name") == "android.intent.action.MAIN" } })
        assertTrue(categories.any { with(AppManifestInspector) { it.androidAttr("name") == "android.intent.category.LAUNCHER" } })
    }

    @Test
    fun t2_f02_04_fileProviderIsNonExportedAndExposesNoRootStoragePaths() {
        val manifest = AppManifestInspector.manifestXml()
        val providers = AppManifestInspector.parseXmlElements(manifest, "provider")
        val fp = providers.single()
        assertEquals("false", with(AppManifestInspector) { fp.androidAttr("exported") })
        assertEquals("true", with(AppManifestInspector) { fp.androidAttr("grantUriPermissions") })

        val pathsXml = AppManifestInspector.filePathsXml()
        assertTrue(AppManifestInspector.parseXmlElements(pathsXml, "root-path").isEmpty())
        assertTrue(AppManifestInspector.parseXmlElements(pathsXml, "external-path").isEmpty())
    }

    @Test
    fun t2_f02_05_permissionHelperHandlesExtremeSdkIntBoundaries() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(0),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(-1),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.requiredPermissions(36),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.connectPermissions(36),
        )
    }

    // =========================================================================
    // F3: Core Domain Models & UUID Contracts (Boundaries & Invalid Bounds)
    // =========================================================================

    @Test
    fun t2_f03_01_discStateFromCodeMapsNegativeAndUnknownCodesToUnknown() {
        val invalidCodes = listOf(-100, -1, 7, 255, Int.MAX_VALUE)
        for (code in invalidCodes) {
            val state = DiscState.fromCode(code)
            assertEquals("Code $code should map to UNKNOWN", DiscState.UNKNOWN, state)
        }
    }

    @Test
    fun t2_f03_02_discStatusEnforcesUintBoundsAndZeroRateDurationGuard() {
        val maxStatus = DiscStatus(
            state = DiscState.TRANSFER_READY,
            flags = StatusFlags.fromRaw(0xFF),
            flightId = 65_535,
            sampleCount = 0xFFFFFFFFL,
            sampleRateHz = 0,
            staticMs = 65_535,
        )
        assertEquals(0.0, maxStatus.estimatedDurationSec, 1e-9)
        assertEquals(0xFFFFFFFFL * 24L, maxStatus.payloadBytes)

        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), -1, 0L, 300, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 65_536, 0L, 300, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, -1L, 300, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, 0x1_0000_0000L, 300, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, 0L, 65_536, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, 0L, 300, 65_536) }
    }

    @Test
    fun t2_f03_03_rawTelemetrySampleValidatesInt16AndUint32Bounds() {
        val validMax = RawTelemetrySample(
            timestampMs = 0xFFFFFFFFL,
            axRaw = Short.MIN_VALUE.toInt(),
            ayRaw = Short.MAX_VALUE.toInt(),
            azRaw = Short.MIN_VALUE.toInt(),
            gxRaw = Short.MIN_VALUE.toInt(),
            gyRaw = Short.MAX_VALUE.toInt(),
            gzRaw = Short.MAX_VALUE.toInt(),
            mxRaw = Short.MIN_VALUE.toInt(),
            myRaw = Short.MAX_VALUE.toInt(),
            mzRaw = Short.MIN_VALUE.toInt(),
            flags = 0xFFFF,
        )
        assertTrue(validMax.isMagValid)
        assertTrue(validMax.isPreTrigger)
        assertTrue(validMax.isStationary)

        assertFailsIllegalArgument { validMax.copy(timestampMs = -1L) }
        assertFailsIllegalArgument { validMax.copy(timestampMs = 0x1_0000_0000L) }
        assertFailsIllegalArgument { validMax.copy(axRaw = 32768) }
        assertFailsIllegalArgument { validMax.copy(azRaw = -32769) }
        assertFailsIllegalArgument { validMax.copy(gzRaw = 32768) }
        assertFailsIllegalArgument { validMax.copy(mzRaw = -32769) }
        assertFailsIllegalArgument { validMax.copy(flags = -1) }
        assertFailsIllegalArgument { validMax.copy(flags = 0x10000) }
    }

    @Test
    fun t2_f03_04_controlCommandsRejectOutOfRangeUintArguments() {
        assertEquals(0L, ControlCommand.StartTransfer(0L).startIdx)
        assertEquals(0xFFFFFFFFL, ControlCommand.StartTransfer(0xFFFFFFFFL).startIdx)
        assertFailsIllegalArgument { ControlCommand.StartTransfer(-1L) }
        assertFailsIllegalArgument { ControlCommand.StartTransfer(0x1_0000_0000L) }

        assertEquals(0, ControlCommand.AckFlight(0).flightId)
        assertEquals(65_535, ControlCommand.AckFlight(65_535).flightId)
        assertFailsIllegalArgument { ControlCommand.AckFlight(-1) }
        assertFailsIllegalArgument { ControlCommand.AckFlight(65_536) }
    }

    @Test
    fun t2_f03_05_partialTransferStateAndTransferProgressEnforceBoundaries() {
        val emptyPartial = PartialTransferState(
            flightId = 0,
            sampleCount = 0,
            sampleRateHz = 0,
            samples = emptyList(),
            receivedMask = emptyList(),
        )
        assertFalse(emptyPartial.isComplete)
        assertEquals(0, emptyPartial.nextMissingIdx)
        assertEquals(0, emptyPartial.receivedCount)

        assertFailsIllegalArgument {
            PartialTransferState(
                flightId = 1,
                sampleCount = 2,
                sampleRateHz = 300,
                samples = listOf(null),
                receivedMask = listOf(false, false),
            )
        }

        val zeroTotal = TransferProgress(1, 0, 0, 0L, 0.0)
        assertEquals(0f, zeroTotal.fraction, 1e-6f)

        val overReceived = TransferProgress(1, 15, 10, 1000L, 480.0)
        assertEquals(1f, overReceived.fraction, 1e-6f)
    }

    // =========================================================================
    // F4: STATUS 12-Byte Little-Endian Decoder (Truncated, Oversized, Unsigned Max)
    // =========================================================================

    @Test
    fun t2_f04_01_decodeStatusFailsForEveryLengthBelowTwelveBytes() {
        val valid = SimulatedEsp32Transport.encodeStatusPacket(3, 0x06, 4, 120L, 300, 4000)
        for (len in 0 until BleUuids.STATUS_PAYLOAD_BYTES) {
            val truncated = valid.copyOf(len)
            val result = BinaryCodec.decodeStatus(truncated)
            assertTrue("Length $len must fail STATUS decode", result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test
    fun t2_f04_02_decodeStatusIgnoresTrailingBytesBeyondTwelveBytes() {
        val oversized = SimulatedEsp32Transport.encodeStatusPacket(
            stateCode = 3,
            flagsRaw = 0x07,
            flightId = 42,
            sampleCount = 500L,
            sampleRateHz = 300,
            staticMs = 4000,
            trailingBytes = 20,
        )
        assertEquals(32, oversized.size)
        val decoded = BinaryCodec.decodeStatus(oversized).getOrThrow()
        assertEquals(DiscState.TRANSFER_READY, decoded.state)
        assertEquals(42, decoded.flightId)
        assertEquals(500L, decoded.sampleCount)
        assertEquals(300, decoded.sampleRateHz)
        assertEquals(4000, decoded.staticMs)
    }

    @Test
    fun t2_f04_03_decodeStatusHandlesUnsignedUint16AndUint32MaxWithoutSignExtension() {
        val maxBytes = byteArrayOf(
            0x04,
            0x07,
            0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(),
        )
        val decoded = BinaryCodec.decodeStatus(maxBytes).getOrThrow()
        assertEquals(DiscState.TRANSFERRING, decoded.state)
        assertEquals(65_535, decoded.flightId)
        assertEquals(4_294_967_295L, decoded.sampleCount)
        assertEquals(65_535, decoded.sampleRateHz)
        assertEquals(65_535, decoded.staticMs)
    }

    @Test
    fun t2_f04_04_decodeStatusMapsOutOfRangeStateBytesToUnknownAndAcceptsZeros() {
        for (stateCode in listOf(7, 127, 128, 255)) {
            val packet = SimulatedEsp32Transport.encodeStatusPacket(
                stateCode = stateCode,
                flagsRaw = 0x00,
                flightId = 0,
                sampleCount = 0L,
                sampleRateHz = 0,
                staticMs = 0,
            )
            val decoded = BinaryCodec.decodeStatus(packet).getOrThrow()
            assertEquals(DiscState.UNKNOWN, decoded.state)
            assertEquals(0, decoded.flightId)
            assertEquals(0L, decoded.sampleCount)
            assertEquals(0, decoded.sampleRateHz)
            assertEquals(0, decoded.staticMs)
        }
    }

    @Test
    fun t2_f04_05_decodeStatusMasksHighReservedFlagBitsCleanly() {
        val packet = SimulatedEsp32Transport.encodeStatusPacket(
            stateCode = 0,
            flagsRaw = 0xF8,
            flightId = 1,
            sampleCount = 0L,
            sampleRateHz = 300,
            staticMs = 0,
        )
        val decoded = BinaryCodec.decodeStatus(packet).getOrThrow()
        assertFalse(decoded.flags.psramFull)
        assertFalse(decoded.flags.magOk)
        assertFalse(decoded.flags.imuOk)
        assertEquals(0xF8, decoded.flags.raw)
    }

    // =========================================================================
    // F5: DATA Notification Chunk Decoder & 24-Byte Scaling (Malformed & Extremes)
    // =========================================================================

    @Test
    fun t2_f05_01_decodeDataChunkFailsForEveryLengthBelowSixByteHeader() {
        for (len in 0 until BleUuids.DATA_HEADER_BYTES) {
            val result = BinaryCodec.decodeDataChunk(ByteArray(len))
            assertTrue("Length $len must fail DATA decode", result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test
    fun t2_f05_02_decodeDataChunkFailsWhenPayloadNotMultipleOf24Bytes() {
        val invalidSizes = listOf(7, 12, 20, 29, 31, 53, 223)
        for (size in invalidSizes) {
            val result = BinaryCodec.decodeDataChunk(ByteArray(size))
            assertTrue("Size $size must fail misaligned DATA decode", result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test
    fun t2_f05_03_decodeDataChunkAcceptsHeaderOnlySixBytePacketWithMaxUnsignedHeaderFields() {
        val headerOnly = SimulatedEsp32Transport.encodeDataChunkFromWire(
            flightId = 0xFFFF,
            firstIdx = 0xFFFFFFFFL,
            samples = emptyList(),
        )
        assertEquals(6, headerOnly.size)
        val decoded = BinaryCodec.decodeDataChunk(headerOnly).getOrThrow()
        assertEquals(65_535, decoded.flightId)
        assertEquals(4_294_967_295L, decoded.firstIdx)
        assertTrue(decoded.samples.isEmpty())
    }

    @Test
    fun t2_f05_04_decodeDataChunkPreservesInt16MinMaxAndScaling() {
        val extremeWire = WireSample(
            timestampMs = 0xFFFFFFFFL,
            axRaw = Short.MIN_VALUE,
            ayRaw = Short.MAX_VALUE,
            azRaw = Short.MIN_VALUE,
            gxRaw = Short.MIN_VALUE,
            gyRaw = Short.MAX_VALUE,
            gzRaw = Short.MIN_VALUE,
            mxRaw = Short.MIN_VALUE,
            myRaw = Short.MAX_VALUE,
            mzRaw = Short.MIN_VALUE,
            flags = 0xFFFF,
        )
        val packet = SimulatedEsp32Transport.encodeDataChunkFromWire(1, 0L, listOf(extremeWire))
        val s = BinaryCodec.decodeDataChunk(packet).getOrThrow().samples.single()

        assertEquals(4_294_967_295L, s.timestampMs)
        assertEquals(-16.0, s.axG, 1e-9)
        assertEquals(Short.MAX_VALUE / 2048.0, s.ayG, 1e-9)
        assertEquals(-4000.0, s.gxDps, 1e-9)
        assertEquals(Short.MAX_VALUE / 8.192, s.gyDps, 1e-9)
        assertEquals(-800.0, s.mxUt, 1e-9)
        assertEquals(Short.MAX_VALUE / 40.96, s.myUt, 1e-9)
    }

    @Test
    fun t2_f05_05_decodeDataChunkSupportsMtu517TwentyOneSamplesAndFromPhysicalRejectsNaN() {
        val twentyOne = SimulatedEsp32Transport.buildTrajectoryWireSamples(21)
        val mtu517Packet = SimulatedEsp32Transport.encodeDataChunkFromWire(99, 100L, twentyOne)
        assertEquals(6 + 21 * 24, mtu517Packet.size) // 510 <= 514 ATT payload at MTU 517
        val decoded = BinaryCodec.decodeDataChunk(mtu517Packet).getOrThrow()
        assertEquals(21, decoded.samples.size)
        assertEquals(100L, decoded.firstIdx)

        assertFailsIllegalArgument { RawTelemetrySample.fromPhysical(timestampMs = 0L, axMps2 = Double.NaN) }
        assertFailsIllegalArgument { RawTelemetrySample.fromPhysical(timestampMs = 0L, gzDps = Double.POSITIVE_INFINITY) }
        assertFailsIllegalArgument { RawTelemetrySample.fromPhysical(timestampMs = 0L, mxUt = Double.NEGATIVE_INFINITY) }
    }

    // =========================================================================
    // F6: CONTROL Command Encoder (0x01..0x03) (Boundaries & Byte-Order)
    // =========================================================================

    @Test
    fun t2_f06_01_encodeStartTransferBoundariesZeroAndUint32Max() {
        assertArrayEquals(
            byteArrayOf(0x01, 0x00, 0x00, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0L)),
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0xFFFFFFFFL)),
        )
    }

    @Test
    fun t2_f06_02_encodeAckFlightBoundariesZeroAndUint16Max() {
        assertArrayEquals(
            byteArrayOf(0x02, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(0)),
        )
        assertArrayEquals(
            byteArrayOf(0x02, 0xFF.toByte(), 0xFF.toByte()),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(65_535)),
        )
    }

    @Test
    fun t2_f06_03_encodeStartTransferUsesLittleEndianNotBigEndian() {
        val encoded = BinaryCodec.encodeControl(ControlCommand.StartTransfer(0x01020304L))
        assertArrayEquals(byteArrayOf(0x01, 0x04, 0x03, 0x02, 0x01), encoded)
        assertNotEquals(0x01.toByte(), encoded[1])
    }

    @Test
    fun t2_f06_04_encodeAckFlightUsesLittleEndianWhenHighBitSet() {
        val encoded = BinaryCodec.encodeControl(ControlCommand.AckFlight(0x8001))
        assertArrayEquals(byteArrayOf(0x02, 0x01, 0x80.toByte()), encoded)
    }

    @Test
    fun t2_f06_05_allThreeV3OpcodesAreUniqueAndHarnessRejectsMalformedControlPayloads() {
        val commands = listOf(
            ControlCommand.StartTransfer(1L),
            ControlCommand.AckFlight(1),
            ControlCommand.PauseTransfer,
        )
        val encoded = commands.map { BinaryCodec.encodeControl(it) }
        assertEquals(3, encoded.map { it[0] }.toSet().size)
        assertEquals(listOf(5, 3, 1), encoded.map { it.size })

        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf()) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x01, 0x00)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x02, 0x00)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x03, 0x00)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x08)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0xFF.toByte())) is DecodedControlPayload.Unknown)
    }

    // =========================================================================
    // F7: Flight Summary Calculator (Empty, Zero Rate, Non-Monotonic)
    // =========================================================================

    @Test
    fun t2_f07_01_calculateEmptySamplesReturnsAllZeroMetrics() {
        val summary = FlightSummaryCalculator.calculate(flightId = 65_535, sampleRateHz = 300, samples = emptyList())
        assertEquals(65_535, summary.flightId)
        assertEquals(0, summary.sampleCount)
        assertEquals(300, summary.sampleRateHz)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(0, summary.throwCount)
        assertEquals(0.0, summary.peakSpeedMps, 1e-9)
        assertEquals(0.0, summary.peakMagRpm, 1e-9)
        assertEquals(0.0, summary.peakGyroRpm, 1e-9)
    }

    @Test
    fun t2_f07_02_calculateSingleSampleWithZeroSampleRateYieldsZeroDuration() {
        val single = WireSample(timestampMs = 5_000L, gzRaw = -8192).toExpectedRawSample()
        val summary = FlightSummaryCalculator.calculate(flightId = 0, sampleRateHz = 0, samples = listOf(single))
        assertEquals(1, summary.sampleCount)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(1000.0 / 6.0, summary.peakGyroRpm, 1e-6)
    }

    @Test
    fun t2_f07_03_calculateNonMonotonicTimestampsWithZeroRateReturnsZeroDuration() {
        val samples = listOf(
            WireSample(timestampMs = 500L).toExpectedRawSample(),
            WireSample(timestampMs = 200L).toExpectedRawSample(),
            WireSample(timestampMs = 900L).toExpectedRawSample(),
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 1, sampleRateHz = 0, samples = samples)
        assertEquals(0.0, summary.durationSec, 1e-9)
    }

    @Test
    fun t2_f07_04_calculateEqualTimestampsWithZeroRateReturnsZeroDuration() {
        val samples = List(4) { WireSample(timestampMs = 1_000L).toExpectedRawSample() }
        val summary = FlightSummaryCalculator.calculate(flightId = 2, sampleRateHz = 0, samples = samples)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(4, summary.sampleCount)
    }

    @Test
    fun t2_f07_05_calculateStationarySessionProducesZeroThrowsAndFinitePeaks() {
        val samples = List(30) { i ->
            WireSample(timestampMs = i * 3L, azRaw = 2048, flags = SampleFlags.BIT_STATIONARY).toExpectedRawSample()
        }
        val summary = FlightSummaryCalculator.calculate(flightId = 3, sampleRateHz = 300, samples = samples)
        assertEquals(0, summary.throwCount)
        assertEquals(0.0, summary.peakMagRpm, 1e-9)
        assertEquals(0.0, summary.peakGyroRpm, 1e-9)
        assertTrue(summary.peakAccelG.isFinite())
    }

    // =========================================================================
    // F8: 23-Column Raw CSV Formatter (Locale.FRANCE, Empty, Extremes, Bounds)
    // =========================================================================

    @Test
    fun t2_f08_01_formatCsvWithEmptySamplesOutputsHeaderLineOnly() {
        val csv = CsvFormatter.formatCsv(emptyList())
        assertEquals("${CsvFormatter.RAW_CSV_HEADER}\n", csv)
        assertEquals(1, csv.trimEnd('\n').split('\n').size)
    }

    @Test
    fun t2_f08_02_formatCsvUnderLocaleFranceAlwaysUsesDotDecimalSeparator() {
        val sample = WireSample(
            timestampMs = 500L,
            axRaw = 2048,
            ayRaw = -1024,
            azRaw = 4096,
            gxRaw = 8192,
            gyRaw = -4096,
            gzRaw = -16384,
            mxRaw = 4096,
            myRaw = -2048,
            mzRaw = 1024,
            flags = 0x03,
        ).toExpectedRawSample()

        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val csv = CsvFormatter.formatCsv(listOf(sample))
            val lines = csv.trimEnd('\n').split('\n')
            assertEquals(2, lines.size)
            val cols = lines[1].split(',')
            assertEquals(23, cols.size)
            assertEquals("500", cols[0])
            assertTrue(cols.subList(10, 22).all { it.contains('.') })
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun t2_f08_03_formatRowPreservesExtremeInt16AndUint32Timestamp() {
        val extreme = WireSample(
            timestampMs = 0xFFFFFFFFL,
            axRaw = Short.MIN_VALUE,
            ayRaw = Short.MAX_VALUE,
            azRaw = 0,
            gxRaw = Short.MIN_VALUE,
            gyRaw = Short.MAX_VALUE,
            gzRaw = -16384,
            mxRaw = -4096,
            myRaw = 4096,
            mzRaw = 0,
            flags = 0xFFFF,
        ).toExpectedRawSample()
        val row = CsvFormatter.formatRow(extreme)
        val cols = row.split(',')
        assertEquals(23, cols.size)
        assertEquals("4294967295", cols[0])
        assertEquals("-32768", cols[1])
        assertEquals("32767", cols[2])
        assertEquals("65535", cols[22])
    }

    @Test
    fun t2_f08_04_defaultRawFileNameEnforcesUint16FlightIdAndThrowNumberBoundaries() {
        val zeroName = CsvFormatter.defaultRawFileName(0, 1_700_000_000_000L)
        val maxName = CsvFormatter.defaultRawFileName(65_535, 1_700_000_000_000L)
        assertTrue(zeroName.startsWith("smart_frisbee_raw_flight_00_"))
        assertTrue(maxName.startsWith("smart_frisbee_raw_flight_65535_"))
        assertTrue(zeroName.endsWith(".csv"))
        assertTrue(maxName.endsWith(".csv"))

        assertFailsIllegalArgument { CsvFormatter.defaultRawFileName(-1, 1_700_000_000_000L) }
        assertFailsIllegalArgument { CsvFormatter.defaultRawFileName(65_536, 1_700_000_000_000L) }
        assertFailsIllegalArgument { CsvFormatter.defaultRawFileName(1, 1_700_000_000_000L, throwNumber = 0) }
    }

    @Test
    fun t2_f08_05_rawCsvMatches23ColumnSchemaOnMultiSampleBatch() {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedRawSample() }
        val lines = CsvFormatter.formatCsv(samples).trimEnd('\n').split('\n')
        assertEquals(6, lines.size)
        assertEquals(CsvFormatter.RAW_CSV_HEADER, lines[0])
        for (i in 1..5) {
            assertEquals(23, lines[i].split(',').size)
        }
    }

    // =========================================================================
    // F9: Local Flight & Partial-Buffer Persistence (Corruption & Errors)
    // =========================================================================

    @Test
    fun t2_f09_01_corruptFlightsIndexJsonFallsBackToEmptyAndAllowsFutureSaves() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("corrupt_index")
        File(dir, FileFlightRepository.INDEX_FILE_NAME).writeText("{not-valid-json", Charsets.UTF_8)

        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        assertTrue(repo.flights.value.isEmpty())

        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(2).map { it.toExpectedRawSample() }
        val saved = repo.saveFlight(flightId = 1, sampleRateHz = 300, samples = samples)
        assertTrue(saved.isSuccess)
        assertEquals(1, repo.flights.value.size)
    }

    @Test
    fun t2_f09_02_loadFlightFailsOnMissingTruncatedOrOversizedBinaryFiles() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("corrupt_bin")
        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedRawSample() }
        val meta = repo.saveFlight(flightId = 5, sampleRateHz = 300, samples = samples).getOrThrow()
        val binFile = File(dir, "${meta.id}.bin")
        val originalBytes = binFile.readBytes()

        binFile.writeBytes(originalBytes.copyOf(originalBytes.size - 1))
        assertTrue(repo.loadFlight(meta.id).isFailure)

        binFile.writeBytes(originalBytes + ByteArray(24))
        assertTrue(repo.loadFlight(meta.id).isFailure)

        assertTrue(binFile.delete())
        assertTrue(repo.loadFlight(meta.id).isFailure)
    }

    @Test
    fun t2_f09_03_loadAndDeleteRejectBlankPathTraversalAndMissingIds() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val badIds = listOf("", "   ", "../evil", "dir/file", "dir\\file", "does_not_exist")
        for (badId in badIds) {
            assertTrue("loadFlight('$badId') must fail", repo.loadFlight(badId).isFailure)
            assertTrue("deleteFlight('$badId') must fail", repo.deleteFlight(badId).isFailure)
        }
    }

    @Test
    fun t2_f09_04_corruptPartialBufferMagicTruncatedOrOutOfOrderIndicesReturnsNull() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("corrupt_partial")
        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val partialFile = File(dir, FileFlightRepository.PARTIAL_FILE_NAME)

        partialFile.writeBytes(ByteArray(12))
        assertNull(repo.loadPartialBuffer())

        partialFile.writeBytes(ByteArray(24) { 0x42 })
        assertNull(repo.loadPartialBuffer())

        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedRawSample() }
        repo.savePartialBuffer(
            flightId = 8,
            sampleCount = 3,
            sampleRateHz = 300,
            samples = arrayOf(samples[0], samples[1], null),
            receivedMask = booleanArrayOf(true, true, false),
        )
        val validBytes = partialFile.readBytes()
        partialFile.writeBytes(validBytes.copyOf(validBytes.size - 4))
        assertNull(repo.loadPartialBuffer())

        val badIdxBytes = validBytes.copyOf()
        val secondIdxOffset = 24 + (4 + 24)
        badIdxBytes[secondIdxOffset] = 0
        badIdxBytes[secondIdxOffset + 1] = 0
        badIdxBytes[secondIdxOffset + 2] = 0
        badIdxBytes[secondIdxOffset + 3] = 0
        partialFile.writeBytes(badIdxBytes)
        assertNull(repo.loadPartialBuffer())
    }

    @Test
    fun t2_f09_05_saveFlightSupportsEmptySamplesAndRejectsOutOfRangeUintInputs() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val emptyMeta = repo.saveFlight(flightId = 0, sampleRateHz = 0, samples = emptyList()).getOrThrow()
        val loaded = repo.loadFlight(emptyMeta.id).getOrThrow()
        assertTrue(loaded.samples.isEmpty())
        assertEquals(0.0, loaded.meta.durationSec, 1e-9)

        assertTrue(repo.saveFlight(flightId = -1, sampleRateHz = 300, samples = emptyList()).isFailure)
        assertTrue(repo.saveFlight(flightId = 65_536, sampleRateHz = 300, samples = emptyList()).isFailure)
        assertTrue(repo.saveFlight(flightId = 1, sampleRateHz = 65_536, samples = emptyList()).isFailure)
    }

    // =========================================================================
    // F10: Serialized GATT Operation Queue (Errors, Cancellations, Timeouts)
    // =========================================================================

    @Test
    fun t2_f10_01_initiationFalseAndExceptionFailImmediatelyAndAdvanceQueue() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))

        val r1 = queue.requestMtu { false }
        assertTrue(r1.exceptionOrNull() is GattOperationInitiationException)
        assertNull(queue.activeOperationType)

        val r2 = queue.discoverServices { throw IllegalStateException("GATT dead") }
        assertTrue(r2.exceptionOrNull() is IllegalStateException)
        assertNull(queue.activeOperationType)

        var token3 = -1L
        val j3 = async { queue.writeCharacteristic { t -> token3 = t; true } }
        runCurrent()
        assertTrue(queue.completeSuccess(token3, Unit))
        assertTrue(j3.await().isSuccess)
    }

    @Test
    fun t2_f10_02_mismatchedTokenTypeOrTagCompletionsAreIgnoredSafely() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        var activeToken = -1L
        val job = async {
            queue.writeDescriptor(tag = BleUuids.STATUS_CHAR_UUID) { t ->
                activeToken = t
                true
            }
        }
        runCurrent()

        assertFalse(queue.completeSuccess(activeToken + 99L, Unit))
        assertFalse(queue.completeActiveWithStatus(GattOperationType.READ_CHARACTERISTIC, 0, ByteArray(0)))
        assertFalse(
            queue.completeActiveWithStatus(
                type = GattOperationType.WRITE_DESCRIPTOR,
                status = 0,
                value = Unit,
                tag = BleUuids.DATA_CHAR_UUID,
            )
        )
        assertEquals(GattOperationType.WRITE_DESCRIPTOR, queue.activeOperationType)

        assertTrue(
            queue.completeActiveWithStatus(
                type = GattOperationType.WRITE_DESCRIPTOR,
                status = 0,
                value = Unit,
                tag = BleUuids.STATUS_CHAR_UUID,
            )
        )
        assertTrue(job.await().isSuccess)
    }

    @Test
    fun t2_f10_03_cancellingQueuedOpRemovesOnlyThatOpWithoutDisruptingActiveOrNext() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        var t1 = -1L
        var t3 = -1L
        val j1 = async { queue.requestMtu { t -> t1 = t; true } }
        val j2 = async { queue.discoverServices { true } }
        val j3 = async { queue.readRemoteRssi { t -> t3 = t; true } }
        runCurrent()
        assertEquals(2, queue.pendingCount)

        j2.cancel(CancellationException("user cancelled"))
        runCurrent()
        assertEquals(1, queue.pendingCount)

        assertTrue(queue.completeSuccess(t1, 247))
        runCurrent()
        assertEquals(247, j1.await().getOrThrow())
        assertTrue(j2.isCancelled)

        assertEquals(GattOperationType.READ_REMOTE_RSSI, queue.activeOperationType)
        assertTrue(queue.completeSuccess(t3, -60))
        assertEquals(-60, j3.await().getOrThrow())
    }

    @Test
    fun t2_f10_04_cancellingActiveOpTriggersFallbackTimeoutAndAdvancesNextOp() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 500L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        var t2 = -1L
        val j1 = async { queue.readCharacteristic { true } }
        val j2 = async { queue.writeCharacteristic { t -> t2 = t; true } }
        runCurrent()

        j1.cancel(CancellationException("caller abandoned"))
        runCurrent()
        assertEquals(GattOperationType.READ_CHARACTERISTIC, queue.activeOperationType)
        assertEquals(-1L, t2)

        advanceTimeBy(500L)
        runCurrent()
        assertEquals(GattOperationType.WRITE_CHARACTERISTIC, queue.activeOperationType)
        assertTrue(t2 > 0L)
        assertTrue(queue.completeSuccess(t2, Unit))
        assertTrue(j2.await().isSuccess)
    }

    @Test
    fun t2_f10_05_queueRejectsNonPositiveTimeoutsAndStaleCancelAllIsSafe() = runTest {
        assertFailsIllegalArgument { GattOperationQueue(defaultTimeoutMs = 0L) }
        assertFailsIllegalArgument { GattOperationQueue(defaultTimeoutMs = -100L) }

        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        var threw = false
        try {
            queue.enqueue<Unit>(GattOperationType.REQUEST_MTU, timeoutMs = 0L) { true }
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        queue.cancelAll(GattDisconnectedException("idle"))
        assertNull(queue.activeOperationType)
        assertEquals(0, queue.pendingCount)
    }

    // =========================================================================
    // F11: BLE Discovery, Connection & Auto-Reconnect (Errors & Edge States)
    // =========================================================================

    @Test
    fun t2_f11_01_connectionLifecycleDropMidConnectingAndTransportFailuresRecoverCleanly() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            val api31Missing = BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.S)
            vm.refreshPermissions(granted = false, missingPermissions = api31Missing)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.permissionsGranted)
            assertEquals(api31Missing, vm.uiState.value.permissionMissingList)

            vm.refreshPermissions(granted = true, missingPermissions = api31Missing)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.permissionsGranted)
            assertTrue(vm.uiState.value.permissionMissingList.isEmpty())

            vm.stopScan()
            vm.refreshStatus()
            assertNull(vm.uiState.value.transferState.lastError)
            vm.syncNow()
            advanceUntilIdle()
            assertEquals(1, ble.scanStopCount)
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals("Cannot sync: BLE device is not connected", vm.uiState.value.transferState.lastError)
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.clearTransferError()
            vm.startScan()
            advanceUntilIdle()
            assertEquals(BleConnectionState.Scanning, vm.uiState.value.transferState.connectionState)

            val targetAddress = "00:11:22:33:44:55"
            ble.setConnecting(name = null, address = targetAddress)
            advanceUntilIdle()
            assertEquals(BleConnectionState.Connecting(null, targetAddress), vm.uiState.value.transferState.connectionState)
            assertFalse(vm.uiState.value.transferState.connectionState.isConnected)

            vm.refreshStatus()
            vm.syncNow()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.transferState.lastError)
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.clearTransferError()
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertNull(vm.uiState.value.transferState.statusMessage)

            assertTrue(vm.uiState.value.discoveredDevices.isEmpty())
            vm.connectToDevice(targetAddress)
            advanceUntilIdle()
            assertEquals(listOf(targetAddress to true), ble.connectRequests)
            assertEquals(
                BleConnectionState.Connected("SmartFrisbee-ESP32", targetAddress),
                vm.uiState.value.transferState.connectionState,
            )
            vm.stopScan()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)

            ble.readStatusSupplier = { Result.failure(GattDisconnectedException("GATT link lost during readStatus")) }
            vm.refreshStatus()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("Failed to read status: GATT link lost during readStatus") == true)
            assertNull(vm.uiState.value.transferState.currentStatus)

            ble.failWriteControlWith = { IllegalStateException("GATT writeControl rejected") }
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 5L)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("GATT writeControl rejected") == true)

            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertNull(vm.uiState.value.transferState.currentStatus)
            assertEquals("BLE Disconnected", vm.uiState.value.transferState.statusMessage)

            assertTrue(ble.simulateAutoReconnectIfEnabled())
            advanceUntilIdle()
            assertEquals(
                BleConnectionState.Connected("SmartFrisbee-ESP32", targetAddress),
                vm.uiState.value.transferState.connectionState,
            )
            assertEquals(listOf(targetAddress to true, targetAddress to true), ble.connectRequests)
        }
    }

    @Test
    fun t2_f11_02_autoReconnectDisabledPreventsReconnectAfterUnexpectedDrop() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoReconnect(false)
            vm.connectToDevice("AA:BB:CC:DD:EE:FF")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)

            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertFalse(ble.simulateAutoReconnectIfEnabled())
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
        }
    }

    @Test
    fun t2_f11_03_blankNamesAndNullAddressesAndNullRssiFormatSafely() {
        assertEquals(
            "Device: 11:22:33:44:55:66  (RSSI --)",
            HomeFormatters.formatDeviceBannerLine(BleConnectionState.Connecting(deviceName = "  ", address = "11:22:33:44:55:66"), null),
        )
        assertEquals(
            "Device: Connecting...  (RSSI --)",
            HomeFormatters.formatDeviceBannerLine(BleConnectionState.Connecting(deviceName = null, address = null), null),
        )
        assertEquals(
            "Device: SmartFrisbee-ESP32  (RSSI --)",
            HomeFormatters.formatDeviceBannerLine(BleConnectionState.Connected(deviceName = "", address = ""), null),
        )
        assertEquals(
            "BLE: Connected",
            HomeFormatters.formatBlePillText(BleConnectionState.Connected("SmartFrisbee-ESP32", "AA:BB"), null),
        )
    }

    @Test
    fun t2_f11_04_mtuBoundaries23Vs247Vs517PropagateToUiState() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            ble.setConnected(mtu = 23, rssi = -70)
            advanceUntilIdle()
            assertEquals(23, vm.uiState.value.transferState.mtu)
            assertEquals("MTU: 23 bytes | IMU: -- | Mag: --", HomeFormatters.formatCapabilitiesBannerLine(23, null))

            ble.setMtu(247)
            advanceUntilIdle()
            assertEquals(247, vm.uiState.value.transferState.mtu)

            ble.setMtu(517)
            advanceUntilIdle()
            assertEquals(517, vm.uiState.value.transferState.mtu)
        }
    }

    @Test
    fun t2_f11_05_discoveredDevicesClearAndRssiNullTransitionsWorkCleanly() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            ble.setDiscoveredDevices(
                listOf(
                    DiscoveredBleDevice(null, "11:22:33:44:55:66", -92),
                    DiscoveredBleDevice("SmartFrisbee-ESP32", "AA:BB:CC:DD:EE:FF", -45),
                )
            )
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.discoveredDevices.size)

            ble.setDiscoveredDevices(emptyList())
            ble.setRssi(null)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.discoveredDevices.isEmpty())
            assertNull(vm.uiState.value.transferState.rssi)
        }
    }

    // =========================================================================
    // F12: Disc State Tracking (0..4) & Telemetry Metrics (Boundaries & Errors)
    // =========================================================================

    @Test
    fun t2_f12_01_staticWaitProgressTracksExactBoundaries0_3999_4000_65535() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder, staticThresholdMs = 4_000) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 1, sampleCount = 5L, staticMs = 0)
            advanceUntilIdle()
            assertEquals(0.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 1e-6f)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 1, sampleCount = 5L, staticMs = 3_999)
            advanceUntilIdle()
            assertEquals(3999f / 4000f, vm.uiState.value.transferState.staticWaitProgressFraction, 1e-6f)
            assertTrue(vm.uiState.value.transferState.staticWaitProgressFraction < 1.0f)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 1, sampleCount = 5L, staticMs = 4_000)
            advanceUntilIdle()
            assertEquals(1.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 1e-6f)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 1, sampleCount = 5L, staticMs = 65_535)
            advanceUntilIdle()
            assertEquals(1.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 1e-6f)
        }
    }

    @Test
    fun t2_f12_02_malformedStatusPacketSetsErrorWithoutClobberingLastValidStatus() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 9, sampleCount = 15L, staticMs = 2_000)
            advanceUntilIdle()

            ble.emitRawStatus(byteArrayOf(0x03, 0x06, 0x09, 0x00, 0x0F))
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.transferState.lastError)
            assertEquals(DiscState.STATIC_WAIT, vm.uiState.value.transferState.currentStatus?.state)
            assertEquals(9, vm.uiState.value.transferState.currentStatus?.flightId)
        }
    }

    @Test
    fun t2_f12_03_unknownDiscStateCodeFromWireDisablesSync() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitRawStatus(
                SimulatedEsp32Transport.encodeStatusPacket(
                    stateCode = 0xFE,
                    flagsRaw = 0x06,
                    flightId = 3,
                    sampleCount = 10L,
                    sampleRateHz = 300,
                    staticMs = 4000,
                )
            )
            advanceUntilIdle()

            val transfer = vm.uiState.value.transferState
            assertEquals(DiscState.UNKNOWN, transfer.currentStatus?.state)
            assertFalse(transfer.isManualSyncAllowed)
            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    @Test
    fun t2_f12_04_zeroElapsedClockProducesZeroThroughputWithoutNaNOrInfinity() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(
            dispatcherRule = mainDispatcherRule,
            tempFolder = tempFolder,
            clockMs = { 5_000L },
        ) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 5, sampleCount = 6L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 5, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()

            val progress = vm.uiState.value.transferState.transferProgress!!
            assertEquals(0L, progress.elapsedMs)
            assertEquals(0.0, progress.bytesPerSecond, 1e-9)
            assertTrue(progress.throughputKbPerSec.isFinite())
        }
    }

    @Test
    fun t2_f12_05_refreshStatusFailureSetsErrorAndDisconnectedRefreshIsNoOp() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.refreshStatus()
            advanceUntilIdle()
            assertNull(vm.uiState.value.transferState.lastError)

            ble.readStatusSupplier = { Result.failure(IOException("GATT read status 133")) }
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()
            vm.refreshStatus()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("GATT read status 133") == true)
        }
    }

    // =========================================================================
    // F13: Static-Gated Auto-Sync & Manual Sync (Boundaries & Write Failures)
    // =========================================================================

    @Test
    fun t2_f13_01_sampleCountAboveMaxSampleCountRejectedInAutoAndManualSync() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(
                state = DiscState.TRANSFER_READY,
                flightId = 77,
                sampleCount = TelemetryTransferManager.MAX_SAMPLE_COUNT.toLong() + 1L,
            )
            advanceUntilIdle()

            assertTrue(ble.writtenControlPayloads.isEmpty())
            assertFalse(vm.uiState.value.transferState.isManualSyncAllowed)
            assertTrue(vm.uiState.value.transferState.lastError?.contains("exceeds limit") == true)

            vm.syncNow()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    @Test
    fun t2_f13_02_boundarySampleCountOneTriggersWhileSampleCountZeroDoesNot() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()
            assertTrue(ble.startTransferIndices().isEmpty())
            assertFalse(vm.uiState.value.transferState.isManualSyncAllowed)

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 1L)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t2_f13_03_repeatedSyncNowWhileTransferActiveIsIgnoredIdempotently() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 3, sampleCount = 10L)
            advanceUntilIdle()

            vm.syncNow()
            vm.syncNow()
            vm.syncNow()
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t2_f13_04_startTransferWriteFailureSetsErrorAndAllowsCleanRetry() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            var shouldFail = true
            ble.failWriteControlWith = { payload ->
                if (shouldFail && payload[0] == BleUuids.OPCODE_START_TRANSFER) IOException("Busy") else null
            }

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 14, sampleCount = 4L)
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.transferState.lastError)
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            shouldFail = false
            vm.syncNow()
            advanceUntilIdle()
            assertNull(vm.uiState.value.transferState.lastError)
            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t2_f13_05_manualSyncOnTransferReadyZeroSamplesSetsStatusWithoutError() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 5, sampleCount = 0L)
            advanceUntilIdle()

            vm.syncNow()
            advanceUntilIdle()
            assertNull(vm.uiState.value.transferState.lastError)
            assertEquals("No buffered flight samples to sync", vm.uiState.value.transferState.statusMessage)
            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    // =========================================================================
    // F14: Interruption & next_missing_idx Resume (Corrupt Chunks, OOB, Restart)
    // =========================================================================

    @Test
    fun t2_f14_01_malformedDataPacketSetsErrorAndPreservesPartialBuffer() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 18, sampleCount = 5L)
            advanceUntilIdle()

            ble.emitWireDataChunk(18, 0L, samples.subList(0, 2))
            ble.emitRawData(ByteArray(13))
            advanceUntilIdle()

            assertTrue(vm.uiState.value.transferState.lastError?.contains("Malformed DATA chunk") == true)
            assertEquals(2, vm.uiState.value.transferState.partialBufferedCount)

            ble.emitWireDataChunk(18, 2L, samples.subList(2, 5))
            advanceUntilIdle()
            assertEquals(listOf(18), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
        }
    }

    @Test
    fun t2_f14_02_wrongFlightIdAndOutOfBoundsChunkIndicesAreIgnoredSafely() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 20, sampleCount = 5L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 999, firstIdx = 0L, samples = samples)
            ble.emitWireDataChunk(flightId = 20, firstIdx = 5L, samples = samples.subList(0, 2))
            ble.emitWireDataChunk(flightId = 20, firstIdx = 3L, samples = samples.subList(0, 4))
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            ble.emitWireDataChunk(flightId = 20, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            assertEquals(listOf(20), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
        }
    }

    @Test
    fun t2_f14_03_persistedPartialBufferRestoredOnStartupResumesAtFirstGap() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("restart_resume")
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedRawSample() }
        val repo1 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        repo1.savePartialBuffer(
            flightId = 33,
            sampleCount = 6,
            sampleRateHz = 300,
            samples = arrayOf(samples[0], samples[1], null, null, samples[4], null),
            receivedMask = booleanArrayOf(true, true, false, false, true, false),
        )

        val repo2 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo2) { vm, ble, _, _ ->
            assertEquals(3, vm.uiState.value.transferState.partialBufferedCount)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 33, sampleCount = 6L)
            advanceUntilIdle()

            assertEquals(listOf(2L), ble.startTransferIndices())
        }
    }

    @Test
    fun t2_f14_04_sampleCountMismatchOrIdleStatusDiscardsStalePartialBuffer() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 50, sampleCount = 6L)
            advanceUntilIdle()
            ble.emitWireDataChunk(50, 0L, samples.subList(0, 3))
            advanceUntilIdle()
            assertEquals(3, vm.uiState.value.transferState.partialBufferedCount)

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 50, sampleCount = 8L)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.transferState.partialBufferedCount)
            assertEquals(listOf(0L, 0L), ble.startTransferIndices())

            ble.emitWireDataChunk(50, 0L, samples.subList(0, 2))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IDLE, flightId = 50, sampleCount = 0L)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.transferState.partialBufferedCount)
            assertNull(repo.loadPartialBuffer())
        }
    }

    @Test
    fun t2_f14_05_pauseWhenIdleIsNoOpAndFailedPauseWriteStillPersistsPartialBuffer() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()
            vm.pauseTransfer()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.setAutoSync(true)
            ble.failWriteControlWith = { payload ->
                if (payload[0] == BleUuids.OPCODE_PAUSE_TRANSFER) IOException("Pause write failed") else null
            }
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 60, sampleCount = 6L)
            advanceUntilIdle()
            ble.emitWireDataChunk(60, 0L, samples.subList(0, 3))
            advanceUntilIdle()

            vm.pauseTransfer()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("Pause transfer failed") == true)
            assertEquals(3, repo.loadPartialBuffer()?.receivedCount)
        }
    }

    // =========================================================================
    // F15: Verified Commit & ACK_FLIGHT Gating (Boundaries & Partial Recovery)
    // =========================================================================

    @Test
    fun t2_f15_01_singleSampleFlightCommitsAndSendsAckFlight() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val one = SimulatedEsp32Transport.buildTrajectoryWireSamples(1)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 1L)
            advanceUntilIdle()

            ble.emitWireDataChunk(1, 0L, one)
            advanceUntilIdle()

            assertEquals(listOf(1), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
            assertEquals(1, vm.uiState.value.flights.single().sampleCount)
        }
    }

    @Test
    fun t2_f15_02_singleMissingGapPreventsCommitAndAckUntilGapFilled() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { _, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5)
            ble.connect(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 71, sampleCount = 5L)
            advanceUntilIdle()

            ble.emitWireDataChunk(71, 0L, samples.subList(0, 2))
            ble.emitWireDataChunk(71, 3L, samples.subList(3, 5))
            advanceUntilIdle()

            assertTrue(repo.flights.value.isEmpty())
            assertTrue(ble.ackedFlightIds().isEmpty())

            ble.emitWireDataChunk(71, 2L, samples.subList(2, 3))
            advanceUntilIdle()
            assertEquals(1, repo.flights.value.size)
            assertEquals(listOf(71), ble.ackedFlightIds())
        }
    }

    @Test
    fun t2_f15_03_failedSaveFlightThenRetrySyncNowCommitsWithoutRedownloading() = runTest(mainDispatcherRule.dispatcher) {
        val delegate = mainDispatcherRule.createRepository(tempFolder)
        var failSave = true
        val repo = object : FlightRepository by delegate {
            override suspend fun saveFlight(
                flightId: Int,
                sampleRateHz: Int,
                samples: List<RawTelemetrySample>,
            ): Result<SavedFlightMeta> {
                if (failSave) return Result.failure(IOException("Transient IO failure"))
                return delegate.saveFlight(flightId, sampleRateHz, samples)
            }
        }

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 72, sampleCount = 4L)
            advanceUntilIdle()

            ble.emitWireDataChunk(72, 0L, samples)
            advanceUntilIdle()
            assertTrue(ble.ackedFlightIds().isEmpty())
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            failSave = false
            vm.syncNow()
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(listOf(72), ble.ackedFlightIds())
            assertEquals(1, delegate.flights.value.size)
        }
    }

    @Test
    fun t2_f15_04_uint16MaxFlightId65535CommitsAndSendsExactAckBytes() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { _, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(2)
            ble.connect(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 65_535, sampleCount = 2L)
            advanceUntilIdle()

            ble.emitWireDataChunk(65_535, 0L, samples)
            advanceUntilIdle()

            assertEquals(listOf(65_535), ble.ackedFlightIds())
            assertTrue(ble.writtenControlPayloads.any { it.contentEquals(byteArrayOf(0x02, 0xFF.toByte(), 0xFF.toByte())) })
            assertEquals(65_535, repo.flights.value.single().flightId)
        }
    }

    @Test
    fun t2_f15_05_periodicPartialCheckpointingPersistsEvery32SamplesMidStream() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { _, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(40)
            ble.connect(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 75, sampleCount = 40L)
            advanceUntilIdle()

            for (start in 0 until 36 step 9) {
                ble.emitWireDataChunk(75, start.toLong(), samples.subList(start, start + 9))
            }
            advanceUntilIdle()

            val persisted = repo.loadPartialBuffer()
            assertNotNull(persisted)
            assertEquals(36, persisted!!.receivedCount)
            assertEquals(36, persisted.nextMissingIdx)
            assertTrue(ble.ackedFlightIds().isEmpty())
        }
    }

    // =========================================================================
    // F16: Android DSP Pipeline Boundary & Edge Cases
    // =========================================================================

    @Test
    fun t2_f16_01_fftReturnsZeroWhenMagFieldIsConstantOrBelowNoiseFloor() {
        val flatMag = List(150) { i ->
            RawTelemetrySample.fromPhysical(
                timestampMs = i * 3L,
                mxUt = 25.0,
                myUt = -10.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val rpm = MagnetometerRpmEstimator.estimateRpmSeries(flatMag, 300)
        assertTrue(rpm.all { it == 0.0 })
    }

    @Test
    fun t2_f16_02_fftHandlesShortSampleListsWithoutCrashing() {
        val tiny = List(3) { i ->
            RawTelemetrySample.fromPhysical(timestampMs = i * 3L, mxUt = 20.0, myUt = 5.0)
        }
        val rpm = MagnetometerRpmEstimator.estimateRpmSeries(tiny, 300)
        assertEquals(3, rpm.size)
        assertTrue(rpm.all { it == 0.0 })
    }

    @Test
    fun t2_f16_03_sessionProcessorHandlesSingleSampleAndZeroRateSafely() {
        val one = listOf(RawTelemetrySample.fromPhysical(timestampMs = 10L))
        val res = SessionProcessor.process(one, sampleRateHz = 0)
        assertEquals(0, res.throwCount)
        assertEquals(1, res.processedSamples.size)
        assertTrue(res.processedSamples[0].speedMps.isFinite())
    }

    @Test
    fun t2_f16_04_sessionProcessorOutOfBoundsThrowIndexReturnsEmptySlices() {
        val raw = SimulatedEsp32Transport.buildTrajectoryWireSamples(10).map { it.toExpectedRawSample() }
        val res = SessionProcessor.process(raw, sampleRateHz = 300)
        assertTrue(res.rawSamplesForThrow(raw, 99).isEmpty())
        assertTrue(res.processedSamplesForThrow(99).isEmpty())
    }

    @Test
    fun t2_f16_05_fftRejectsInvalidFftSizeOrWindowSize() {
        val samples = List(16) { RawTelemetrySample.fromPhysical(timestampMs = it * 3L) }
        assertFailsIllegalArgument {
            MagnetometerRpmEstimator.estimateRpmSeries(samples, 300, fftSize = 300)
        }
        assertFailsIllegalArgument {
            MagnetometerRpmEstimator.estimateRpmSeries(samples, 300, windowSize = 1)
        }
    }

    // =========================================================================
    // F17: Screen 1 Home Status, Progress & Controls State (Degenerate Inputs)
    // =========================================================================

    @Test
    fun t2_f17_01_homeFormattersClampNegativeIdsCountsNaNDurationsAndZeroRate() {
        assertEquals("#00", HomeFormatters.formatFlightNumber(0))
        assertEquals("#00", HomeFormatters.formatFlightNumber(-10))
        assertEquals("#65535", HomeFormatters.formatFlightNumber(65_535))
        assertEquals("0", HomeFormatters.formatSampleCount(-5))
        assertEquals("0", HomeFormatters.formatSampleCount(-100L))
        assertEquals("0.0 s", HomeFormatters.formatDurationSec(Double.NaN))
        assertEquals("0.0 s", HomeFormatters.formatDurationSec(-4.5))
        assertEquals("0.0 s", HomeFormatters.formatDurationSec(Double.POSITIVE_INFINITY))
        assertEquals("100  (-- s @ -- Hz)", HomeFormatters.formatSamplesWithRate(100L, 0))
    }

    @Test
    fun t2_f17_02_homeFormattersClampStaticWaitDetailAndNaNFraction() {
        assertEquals("0 / 4,000 ms (0%)", HomeFormatters.formatStaticWaitDetail(-50, Float.NaN, 4_000))
        assertEquals("65,535 / 4,000 ms (100%)", HomeFormatters.formatStaticWaitDetail(65_535, 2.0f, 4_000))
        assertEquals("1,000 / 4,000 ms (0%)", HomeFormatters.formatStaticWaitDetail(1_000, -0.5f, 4_000))
    }

    @Test
    fun t2_f17_03_homeFormattersHandleFailFlagsNullStatusAndNegativeThroughput() {
        assertEquals("MTU: 23 bytes | IMU: -- | Mag: --", HomeFormatters.formatCapabilitiesBannerLine(23, null))
        val badFlags = DiscStatus(DiscState.IDLE, StatusFlags(psramFull = true, magOk = false, imuOk = false), 1, 0L, 300, 0)
        assertEquals("MTU: 247 bytes | IMU: FAIL | Mag: FAIL", HomeFormatters.formatCapabilitiesBannerLine(247, badFlags))

        val negativeBpsProgress = TransferProgress(flightId = 1, receivedSamples = 0, totalSamples = 10, elapsedMs = 0L, bytesPerSecond = -50.0)
        assertEquals("0 / 10 samples  •  0.0 s  •  0.0 KB/s", HomeFormatters.formatTransferProgressLine(negativeBpsProgress))
    }

    @Test
    fun t2_f17_04_homeFormattersEnforceDotDecimalsUnderLocaleFrance() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("12.4 s", HomeFormatters.formatDurationSec(12.4))
            assertEquals("29.8 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
            assertEquals("21.4 m/s (77.0 km/h)", HomeFormatters.formatPeakSpeed(21.4, 77.04))
            val line = HomeFormatters.formatTransferProgressLine(TransferProgress(4, 100, 200, 1500L, 2133.3))
            assertTrue(line.contains("1.5 s"))
            assertTrue(line.contains("2.1 KB/s"))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun t2_f17_05_resolveDiscBadgeHandlesDisconnectedWithStatusNullAndUnknown() {
        val inFlight = DiscStatus(DiscState.IN_FLIGHT, StatusFlags(), 2, 10L, 300, 0)
        assertEquals(
            DiscBadgeInfo("DISCONNECTED", DiscBadgeTone.DISCONNECTED, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = false, status = inFlight),
        )
        assertEquals(
            DiscBadgeInfo("IDLE", DiscBadgeTone.IDLE, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = true, status = null),
        )
        assertEquals(
            DiscBadgeInfo("UNKNOWN", DiscBadgeTone.UNKNOWN, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = true, status = inFlight.copy(state = DiscState.UNKNOWN)),
        )
    }

    // =========================================================================
    // F18: Screen 2 Flight Summary, Plots & Markers (Edge Math)
    // =========================================================================

    @Test
    fun t2_f18_01_flightDetailFormatterHandlesNaNInfinityAndNegativeInputs() {
        assertEquals("Flight #00 (0.0 s)", FlightDetailFormatter.formatTopBarTitle(-1, Double.NaN))
        assertEquals("0.0 m/s (0.0 km/h)", FlightDetailFormatter.formatPeakSpeed(-5.0, Double.POSITIVE_INFINITY))
        assertEquals("1,320 RPM (7,920 deg/s)", FlightDetailFormatter.formatPeakSpin(-1320.0, -7920.0))
        assertEquals("0 RPM (0 deg/s)", FlightDetailFormatter.formatPeakSpin(Double.NaN, Double.POSITIVE_INFINITY))
        assertEquals("±18.4° / ±0.0°", FlightDetailFormatter.formatMaxRollPitch(-18.4, Double.NaN))
        assertEquals("0 samples", FlightDetailFormatter.formatSampleMeta(-10, 0))
        assertEquals("0.00 s", FlightDetailFormatter.formatScrubTimestamp(Double.NaN))
        assertEquals("—", FlightDetailFormatter.formatSeriesValue(Double.NaN, "m/s"))
        assertEquals("—", FlightDetailFormatter.formatSeriesValue(Double.POSITIVE_INFINITY, "RPM"))
    }

    @Test
    fun t2_f18_02_chartMathHandlesEmptySingleEqualDomainsAndViewportClamping() {
        assertEquals(0, TelemetryChartMath.extractTimesSec(emptyList()).size)

        val emptyDomain = TelemetryChartMath.computeTimeDomain(DoubleArray(0))
        assertFalse(emptyDomain.isSinglePoint)
        assertEquals(1.0, emptyDomain.maxSec - emptyDomain.minSec, 1e-9)

        val singleDomain = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.0))
        assertTrue(singleDomain.isSinglePoint)
        assertEquals(-0.5, singleDomain.minSec, 1e-9)
        assertEquals(0.5, singleDomain.maxSec, 1e-9)

        val equalDomain = TelemetryChartMath.computeTimeDomain(doubleArrayOf(2.0, 2.0, 2.0))
        assertEquals(1.5, equalDomain.minSec, 1e-9)
        assertEquals(2.5, equalDomain.maxSec, 1e-9)

        val full = TelemetryChartMath.fullViewport(TimeDomain(0.0, 10.0, 10.0, false))
        assertEquals(full, TelemetryChartMath.zoomViewport(full, Double.NaN, 0.5))
        assertEquals(full, TelemetryChartMath.zoomViewport(full, 0.0, 0.5))
        assertEquals(full, TelemetryChartMath.zoomViewport(full, -2.0, 0.5))

        val maxZoomed = TelemetryChartMath.zoomViewport(full, 10_000.0, 0.5)
        assertTrue(maxZoomed.visibleSpanSec >= 0.2 - 1e-6)

        val pannedLeftClamp = TelemetryChartMath.panViewport(maxZoomed, deltaXFraction = 100.0)
        assertEquals(0.0, pannedLeftClamp.startSec, 1e-9)
        val pannedRightClamp = TelemetryChartMath.panViewport(maxZoomed, deltaXFraction = -100.0)
        assertEquals(10.0, pannedRightClamp.endSec, 1e-9)
    }

    @Test
    fun t2_f18_03_chartMathHandlesNonMonotonicNaNAndEmptyDecimationSafely() {
        assertTrue(TelemetryChartMath.visibleIndexRange(DoubleArray(0), 0.0, 1.0).isEmpty())
        val nonMono = doubleArrayOf(0.5, 0.1, 0.9, 0.3)
        assertEquals(0..3, TelemetryChartMath.visibleIndexRange(nonMono, 0.2, 0.4))

        val nanSeries = listOf(
            ChartSeriesSpec("s", "S", "u", 0L, doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY))
        )
        val nanY = TelemetryChartMath.computeYAxisRange(nanSeries, 0..1)
        assertEquals(-1.0, nanY.min, 1e-9)
        assertEquals(1.0, nanY.max, 1e-9)

        val flatSeries = listOf(
            ChartSeriesSpec("s", "S", "u", 0L, doubleArrayOf(5.0, 5.0, 5.0))
        )
        val flatY = TelemetryChartMath.computeYAxisRange(flatSeries, 0..2)
        assertTrue(flatY.max > flatY.min)

        assertTrue(TelemetryChartMath.decimateMinMax(nonMono, doubleArrayOf(1.0, 2.0), 0..1, maxBuckets = 0).isEmpty())
        assertNull(TelemetryChartMath.findNearestSampleIndex(DoubleArray(0), 1.0))
        assertNull(TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(0.0, 1.0), Double.NaN))
    }

    @Test
    fun t2_f18_04_emptyThrowsProducesEmptyMarkersAndIdleIntervals() {
        val (windUps, events) = TelemetryChartMath.buildEventMarkers(emptyList())
        assertTrue(windUps.isEmpty())
        assertTrue(events.isEmpty())
        assertTrue(TelemetryChartMath.detectIdleIntervals(emptyList(), DoubleArray(0)).isEmpty())
    }

    @Test
    fun t2_f18_05_accelSeriesToggleAndDegeneratePixelMappingAreSafe() {
        val raw = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedRawSample() }
        val analysis = SessionProcessor.process(raw, sampleRateHz = 300)
        val accelOnly = TelemetryChartMath.buildSeriesForTab(
            TelemetryPlotTab.ACCELERATION,
            analysis.processedSamples,
            AccelPlotUnit.G,
            includeAccelComponents = false,
        )
        assertEquals(listOf("Accel Mag"), accelOnly.map { it.label })

        val zeroSpanVp = PlotViewport(2.0, 2.0, 2.0, 2.0)
        assertEquals(10f, TelemetryChartMath.mapTimeToX(2.0, zeroSpanVp, 10f, 0f), 1e-6f)
        assertEquals(2.0, TelemetryChartMath.mapXToTime(50f, zeroSpanVp, 10f, 0f), 1e-9)

        val yRange = TelemetryChartMath.computeYAxisRange(accelOnly, 0..4)
        assertEquals(5f, TelemetryChartMath.mapValueToY(1.0, yRange, 5f, 0f), 1e-6f)
        assertEquals(listOf(2.0), TelemetryChartMath.computeTimeTicks(zeroSpanVp))
    }

    // =========================================================================
    // F19: Flights History Tab, Delete Isolation & Navigation (Errors & Races)
    // =========================================================================

    @Test
    fun t2_f19_01_selectMissingOrCorruptFlightPopulatesSelectedFlightError() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("vm_corrupt_select")
        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedRawSample() }
        val meta = repo.saveFlight(1, 300, samples).getOrThrow()
        assertTrue(File(dir, "${meta.id}.bin").delete())

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, _ ->
            vm.selectFlight("nonexistent")
            advanceUntilIdle()
            assertNull(vm.uiState.value.selectedFlight)
            assertFalse(vm.uiState.value.isSelectedFlightLoading)
            assertNotNull(vm.uiState.value.selectedFlightError)

            vm.selectFlight(meta.id)
            advanceUntilIdle()
            assertNull(vm.uiState.value.selectedFlight)
            assertNotNull(vm.uiState.value.selectedFlightError)
        }
    }

    @Test
    fun t2_f19_02_deleteMissingFlightSetsActionErrorAndPreservesSavedFlights() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedRawSample() }
        val meta = repo.saveFlight(2, 300, samples).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, _ ->
            vm.deleteFlight("missing_flight_id")
            advanceUntilIdle()

            assertNull(vm.uiState.value.flightActionMessage)
            assertTrue(vm.uiState.value.flightActionError?.contains("Failed to delete flight") == true)
            assertEquals(listOf(meta.id), vm.uiState.value.flights.map { it.id })

            vm.clearFlightActionFeedback()
            advanceUntilIdle()
            assertNull(vm.uiState.value.flightActionError)
        }
    }

    @Test
    fun t2_f19_03_rapidSelectFlightCancelsSlowPreviousLoadAndAppliesLatest() = runTest(mainDispatcherRule.dispatcher) {
        val delegate = mainDispatcherRule.createRepository(tempFolder)
        val samplesA = SimulatedEsp32Transport.buildTrajectoryWireSamples(2).map { it.toExpectedRawSample() }
        val samplesB = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedRawSample() }
        val metaA = delegate.saveFlight(1, 300, samplesA).getOrThrow()
        val metaB = delegate.saveFlight(2, 300, samplesB).getOrThrow()

        val gateA = CompletableDeferred<Unit>()
        val gatedRepo = object : FlightRepository by delegate {
            override suspend fun loadFlight(id: String) =
                if (id == metaA.id) {
                    gateA.await()
                    delegate.loadFlight(id)
                } else {
                    delegate.loadFlight(id)
                }
        }

        withMainViewModel(mainDispatcherRule, tempFolder, repo = gatedRepo) { vm, _, _, _ ->
            vm.selectFlight(metaA.id)
            runCurrent()
            assertTrue(vm.uiState.value.isSelectedFlightLoading)

            vm.selectFlight(metaB.id)
            gateA.complete(Unit)
            advanceUntilIdle()

            assertEquals(metaB.id, vm.uiState.value.selectedFlight?.meta?.id)
            assertFalse(vm.uiState.value.isSelectedFlightLoading)
        }
    }

    @Test
    fun t2_f19_04_viewModelFactoryRejectsForeignClassAndStoreClearTriggersOnRelease() = runTest(mainDispatcherRule.dispatcher) {
        var releaseCount = 0
        val factory = MainViewModel.Factory(
            bleTransport = SimulatedEsp32Transport(),
            flightRepository = mainDispatcherRule.createRepository(tempFolder),
            csvExportPort = RecordingCsvExportPort(),
            onRelease = { releaseCount++ },
        )

        class ForeignViewModel : ViewModel()
        assertFailsIllegalArgument { factory.create(ForeignViewModel::class.java) }

        val store = ViewModelStore()
        androidx.lifecycle.ViewModelProvider(store, factory)[MainViewModel::class.java]
        advanceUntilIdle()
        assertEquals(0, releaseCount)

        store.clear()
        advanceUntilIdle()
        assertEquals(1, releaseCount)
    }

    @Test
    fun t2_f19_05_duplicateFlightIdsAfterDeviceResetSaveAsDistinctHistoryEntries() = runTest(mainDispatcherRule.dispatcher) {
        var epochMs = 1_700_000_000_000L
        val repo = mainDispatcherRule.createRepository(tempFolder, clockEpochMs = { epochMs })
        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, ble, _, _ ->
            ble.autoRespondToCommands = true
            vm.connectToDevice(ble.deviceAddress)

            ble.stageFlight(flightId = 1, sampleRateHz = 300, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3))
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 3L)
            advanceUntilIdle()

            epochMs += 10_000L
            ble.stageFlight(flightId = 1, sampleRateHz = 300, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5))
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 5L)
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.flights.size)
            val ids = vm.uiState.value.flights.map { it.id }
            assertEquals(2, ids.toSet().size)
            assertEquals(listOf(5, 3), vm.uiState.value.flights.map { it.sampleCount })
        }
    }

    // =========================================================================
    // F20: Export Tab & End-to-End Flow Wiring (Errors, Locale, Complex Resumes)
    // =========================================================================

    @Test
    fun t2_f20_01_exportAndShareByMissingIdSetLoadErrorWithoutInvokingPort() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, _, _, csv ->
            vm.exportRawToDownloadsById("missing_id")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError?.contains("Failed to load flight for export") == true)
            assertTrue(csv.downloadsExports.isEmpty())

            vm.clearExportStatusMessage()
            vm.shareRawCsvById("missing_id")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isExportError)
            assertTrue(csv.shareExports.isEmpty())
        }
    }

    @Test
    fun t2_f20_02_shareFailureSetsErrorAndSubsequentDownloadClearsErrorState() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedRawSample() }
        val meta = repo.saveFlight(9, 300, samples).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
            csv.nextShareError = IOException("No share target available")
            vm.shareRawCsvById(meta.id)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError?.contains("No share target available") == true)
            assertNull(vm.uiState.value.lastExportResult)

            vm.exportRawToDownloadsById(meta.id)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isExportError)
            assertNull(vm.uiState.value.exportError)
            assertEquals("Downloads", vm.uiState.value.lastExportResult?.destinationLabel)
            assertEquals(1, csv.downloadsExports.size)
        }
    }

    @Test
    fun t2_f20_03_exportEmptySampleFlightUnderLocaleFranceEmitsExactHeaderOnlyCsv() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val meta = repo.saveFlight(0, 0, emptyList()).getOrThrow()
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
                vm.exportRawToDownloadsById(meta.id)
                advanceUntilIdle()
                assertFalse(vm.uiState.value.isExportError)
                val exported = csv.downloadsExports.single()
                assertEquals("${CsvFormatter.RAW_CSV_HEADER}\n", exported.csvContent)
                assertTrue(exported.fileName.startsWith("smart_frisbee_raw_flight_00_"))
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun t2_f20_04_endToEndMultiInterruptionBleDropAndThrowResumeExportsExactCsv() = runTest(mainDispatcherRule.dispatcher) {
        val wireSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(20, sampleRateHz = 300)
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, csv ->
            ble.autoRespondToCommands = true
            ble.chunkSizeSamples = 3
            ble.stageFlight(flightId = 88, sampleRateHz = 300, samples = wireSamples)
            ble.disconnectAfterSamplesInCurrentStream = 6

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 88, sampleCount = 20L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(6, vm.uiState.value.transferState.partialBufferedCount)

            ble.autoRespondToCommands = false
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 88, sampleCount = 20L, sampleRateHz = 300)
            advanceUntilIdle()
            ble.emitWireDataChunk(flightId = 88, firstIdx = 6L, samples = wireSamples.subList(6, 11))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 88, sampleCount = 20L, sampleRateHz = 300, staticMs = 0)
            advanceUntilIdle()
            assertEquals(11, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            ble.autoRespondToCommands = true
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 88, sampleCount = 20L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L, 6L, 11L), ble.startTransferIndices())
            assertEquals(listOf(88), ble.ackedFlightIds())

            val savedId = vm.uiState.value.flights.single().id
            vm.exportRawToDownloadsById(savedId)
            advanceUntilIdle()

            val lines = csv.downloadsExports.single().csvContent.trimEnd('\n').split('\n')
            assertEquals(21, lines.size)
            assertEquals(CsvFormatter.RAW_CSV_HEADER, lines[0])
            for (i in wireSamples.indices) {
                assertEquals(
                    CsvFormatter.formatRow(wireSamples[i].toExpectedRawSample()),
                    lines[i + 1],
                )
            }
        }
    }

    @Test
    fun t2_f20_05_endToEndUint16MaxFlightZeroRateUnderLocaleFrance() = runTest(mainDispatcherRule.dispatcher) {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val wireSamples = listOf(
                WireSample(
                    timestampMs = 1_000L,
                    axRaw = 2048,
                    ayRaw = -1024,
                    azRaw = 4096,
                    gzRaw = -16384,
                ),
                WireSample(
                    timestampMs = 3_500L,
                    axRaw = 0,
                    ayRaw = 0,
                    azRaw = 2048,
                    gzRaw = -8192,
                ),
            )
            withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, csv ->
                ble.autoRespondToCommands = true
                ble.stageFlight(flightId = 65_535, sampleRateHz = 0, samples = wireSamples)

                vm.connectToDevice(ble.deviceAddress)
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 65_535, sampleCount = 2L, sampleRateHz = 0)
                advanceUntilIdle()

                assertEquals(listOf(65_535), ble.ackedFlightIds())
                val meta = vm.uiState.value.flights.single()
                assertEquals(65_535, meta.flightId)
                assertEquals(2.5, meta.durationSec, 1e-9)

                vm.shareRawCsvById(meta.id)
                advanceUntilIdle()
                val shared = csv.shareExports.single()
                assertTrue(shared.fileName.startsWith("smart_frisbee_raw_flight_65535_"))
                val lines = shared.csvContent.trimEnd('\n').split('\n')
                assertEquals(3, lines.size)
                assertEquals(23, lines[1].split(',').size)
                assertTrue(lines[1].split(',').subList(10, 22).all { it.contains('.') })
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    private inline fun assertFailsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
