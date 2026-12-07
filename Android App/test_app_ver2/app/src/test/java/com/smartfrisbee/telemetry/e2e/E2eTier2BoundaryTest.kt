package com.smartfrisbee.telemetry.e2e

import android.Manifest
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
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
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.model.TransferProgress
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.ui.DiscBadgeInfo
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.MainViewModel
import com.smartfrisbee.telemetry.ui.charts.PlotViewport
import com.smartfrisbee.telemetry.ui.charts.SpinPlotUnit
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
import java.security.MessageDigest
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
    fun t2_f01_02_releaseBuildTypeAndVersionMetadataConfigured() {
        val gradle = AppManifestInspector.appBuildGradleKts()
        val versionCode = Regex("""versionCode\s*=\s*(\d+)""").find(gradle)?.groupValues?.get(1)?.toInt()
        val versionName = Regex("""versionName\s*=\s*"([^"]+)"""").find(gradle)?.groupValues?.get(1)

        assertTrue(versionCode != null && versionCode >= 1)
        assertFalse(versionName.isNullOrBlank())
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
    fun t2_f01_05_esp32FirmwareRemainsUntouchedAndPythonLoggerHeaderMatches() {
        val workspaceRoot = AppManifestInspector.findProjectRoot().parentFile?.parentFile
        assertNotNull(workspaceRoot)
        val inoFile = File(workspaceRoot, "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino")
        assertTrue("Missing .ino file at ${inoFile.absolutePath}", inoFile.isFile)
        val digest = MessageDigest.getInstance("SHA-256").digest(inoFile.readBytes())
        val hex = digest.joinToString("") { "%02x".format(it) }
        assertEquals(
            "c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada",
            hex,
        )

        val pyFile = File(workspaceRoot, "Code/esp32_pico_imu_telemetry/python_telemetry_logger.py")
        assertTrue(pyFile.isFile)
        val pyText = pyFile.readText(Charsets.UTF_8)
        for (col in CsvFormatter.CSV_HEADER.split(',')) {
            assertTrue("Python logger missing CSV column $col", pyText.contains("\"$col\""))
        }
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
        val invalidCodes = listOf(-100, -1, 5, 6, 255, Int.MAX_VALUE)
        for (code in invalidCodes) {
            val state = DiscState.fromCode(code)
            assertEquals("Code $code should map to UNKNOWN", DiscState.UNKNOWN, state)
            assertFalse(state.isStaticControlAllowed)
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
        assertEquals(0xFFFFFFFFL * 32L, maxStatus.payloadBytes)

        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), -1, 0L, 100, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 65_536, 0L, 100, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, -1L, 100, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, 0x1_0000_0000L, 100, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, 0L, 65_536, 0) }
        assertFailsIllegalArgument { DiscStatus(DiscState.IDLE, StatusFlags(), 0, 0L, 100, 65_536) }
    }

    @Test
    fun t2_f03_03_telemetrySampleValidatesUnsignedFieldsAndNegativeSpeed() {
        val validMax = TelemetrySample(
            timestampMs = 0xFFFFFFFFL,
            rollDeg = -327.68,
            pitchDeg = 327.67,
            yawDeg = 0.0,
            aLinXMps2 = 0.0,
            aLinYMps2 = 0.0,
            aLinZMps2 = 0.0,
            velXMps = 0.0,
            velYMps = 0.0,
            velZMps = 0.0,
            speedMps = 655.35,
            magSpinDps = -32768.0,
            gyroSpinDps = 32767.0,
            flags = 0xFFFF,
            reserved = 0xFFFF,
        )
        assertTrue(validMax.isZuptActive)
        assertTrue(validMax.isMagHandoverActive)

        assertFailsIllegalArgument { validMax.copy(timestampMs = -1L) }
        assertFailsIllegalArgument { validMax.copy(timestampMs = 0x1_0000_0000L) }
        assertFailsIllegalArgument { validMax.copy(speedMps = -0.01) }
        assertFailsIllegalArgument { validMax.copy(speedMps = Double.NaN) }
        assertFailsIllegalArgument { validMax.copy(flags = -1) }
        assertFailsIllegalArgument { validMax.copy(flags = 0x10000) }
        assertFailsIllegalArgument { validMax.copy(reserved = -1) }
        assertFailsIllegalArgument { validMax.copy(reserved = 0x10000) }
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
                sampleRateHz = 100,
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
        val valid = SimulatedEsp32Transport.encodeStatusPacket(3, 0x06, 4, 120L, 100, 4000)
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
            sampleRateHz = 100,
            staticMs = 4000,
            trailingBytes = 20,
        )
        assertEquals(32, oversized.size)
        val decoded = BinaryCodec.decodeStatus(oversized).getOrThrow()
        assertEquals(DiscState.TRANSFER_READY, decoded.state)
        assertEquals(42, decoded.flightId)
        assertEquals(500L, decoded.sampleCount)
        assertEquals(100, decoded.sampleRateHz)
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
        for (stateCode in listOf(5, 127, 128, 255)) {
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
            flagsRaw = 0xF8, // high bits 3..7 only
            flightId = 1,
            sampleCount = 0L,
            sampleRateHz = 100,
            staticMs = 0,
        )
        val decoded = BinaryCodec.decodeStatus(packet).getOrThrow()
        assertFalse(decoded.flags.psramFull)
        assertFalse(decoded.flags.magOk)
        assertFalse(decoded.flags.calibrated)
        assertEquals(0xF8, decoded.flags.raw)
    }

    // =========================================================================
    // F5: DATA Notification Chunk Decoder & Unit Scaling (Malformed & Extremes)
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
    fun t2_f05_02_decodeDataChunkFailsWhenPayloadNotMultipleOf32Bytes() {
        val invalidSizes = listOf(7, 12, 20, 37, 39, 69, 231)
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
    fun t2_f05_04_decodeDataChunkPreservesInt16MinMaxAndNegativeSpinSigns() {
        val extremeWire = WireSample(
            timestampMs = 0xFFFFFFFFL,
            rollCdeg = Short.MIN_VALUE,
            pitchCdeg = Short.MAX_VALUE,
            yawCdeg = Short.MIN_VALUE,
            aLinXCms2 = Short.MIN_VALUE,
            aLinYCms2 = Short.MAX_VALUE,
            aLinZCms2 = Short.MIN_VALUE,
            velXCms = Short.MIN_VALUE,
            velYCms = Short.MAX_VALUE,
            velZCms = Short.MIN_VALUE,
            speedCms = 0xFFFF,
            magSpinDps = -7920,
            gyroSpinDps = Short.MIN_VALUE,
            flags = 0xFFFF,
            reserved = 0xFFFF,
        )
        val packet = SimulatedEsp32Transport.encodeDataChunkFromWire(1, 0L, listOf(extremeWire))
        val s = BinaryCodec.decodeDataChunk(packet).getOrThrow().samples.single()

        assertEquals(4_294_967_295L, s.timestampMs)
        assertEquals(-327.68, s.rollDeg, 1e-9)
        assertEquals(327.67, s.pitchDeg, 1e-9)
        assertEquals(-327.68, s.aLinXMps2, 1e-9)
        assertEquals(327.67, s.aLinYMps2, 1e-9)
        assertEquals(-327.68, s.velXMps, 1e-9)
        assertEquals(327.67, s.velYMps, 1e-9)
        assertEquals(655.35, s.speedMps, 1e-9)
        assertEquals(-7920.0, s.magSpinDps, 1e-9)
        assertEquals(-1320.0, s.magSpinRpm, 1e-9)
        assertEquals(-22.0, s.magSpinHz, 1e-9)
        assertEquals(-32768.0, s.gyroSpinDps, 1e-9)
    }

    @Test
    fun t2_f05_05_decodeDataChunkSupportsMtu517FifteenSamplesAndEncodeRejectsNaN() {
        val fifteen = SimulatedEsp32Transport.buildTrajectoryWireSamples(15)
        val mtu517Packet = SimulatedEsp32Transport.encodeDataChunkFromWire(99, 100L, fifteen)
        assertEquals(6 + 15 * 32, mtu517Packet.size) // 486 <= 514 ATT payload at MTU 517
        val decoded = BinaryCodec.decodeDataChunk(mtu517Packet).getOrThrow()
        assertEquals(15, decoded.samples.size)
        assertEquals(100L, decoded.firstIdx)

        val validSample = fifteen[0].toExpectedTelemetrySample()
        assertFailsIllegalArgument { BinaryCodec.encodeSample(validSample.copy(rollDeg = Double.NaN)) }
        assertFailsIllegalArgument { BinaryCodec.encodeSample(validSample.copy(pitchDeg = Double.POSITIVE_INFINITY)) }
        assertFailsIllegalArgument { BinaryCodec.encodeSample(validSample.copy(speedMps = Double.POSITIVE_INFINITY)) }
    }

    // =========================================================================
    // F6: CONTROL Command Encoder (0x01..0x05) (Boundaries & Byte-Order)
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
    fun t2_f06_05_allFiveOpcodesAreUniqueAndHarnessRejectsMalformedControlPayloads() {
        val commands = listOf(
            ControlCommand.StartTransfer(1L),
            ControlCommand.AckFlight(1),
            ControlCommand.PauseTransfer,
            ControlCommand.Calibrate,
            ControlCommand.ZeroYawVel,
        )
        val encoded = commands.map { BinaryCodec.encodeControl(it) }
        assertEquals(5, encoded.map { it[0] }.toSet().size)
        assertEquals(listOf(5, 3, 1, 1, 1), encoded.map { it.size })

        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf()) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x01, 0x00)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x02, 0x00)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x03, 0x00)) is DecodedControlPayload.Unknown)
        assertTrue(SimulatedEsp32Transport.decodeControlPayload(byteArrayOf(0x7F)) is DecodedControlPayload.Unknown)
    }

    // =========================================================================
    // F7: Flight Summary Calculator (Empty, Zero Rate, Negative Spin, NaN)
    // =========================================================================

    @Test
    fun t2_f07_01_calculateEmptySamplesReturnsAllZeroMetrics() {
        val summary = FlightSummaryCalculator.calculate(flightId = 65_535, sampleRateHz = 100, samples = emptyList())
        assertEquals(65_535, summary.flightId)
        assertEquals(0, summary.sampleCount)
        assertEquals(100, summary.sampleRateHz)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(0.0, summary.peakSpeedMps, 1e-9)
        assertEquals(0.0, summary.peakSpeedKmh, 1e-9)
        assertEquals(0.0, summary.peakSpinRpm, 1e-9)
        assertEquals(0.0, summary.peakSpinDps, 1e-9)
        assertEquals(0.0, summary.maxAbsRollDeg, 1e-9)
        assertEquals(0.0, summary.maxAbsPitchDeg, 1e-9)
    }

    @Test
    fun t2_f07_02_calculateSingleSampleWithZeroSampleRateYieldsZeroDuration() {
        val single = WireSample(
            timestampMs = 5_000L,
            rollCdeg = -1250,
            pitchCdeg = 640,
            speedCms = 1450,
            magSpinDps = -3600,
        ).toExpectedTelemetrySample()
        val summary = FlightSummaryCalculator.calculate(flightId = 0, sampleRateHz = 0, samples = listOf(single))
        assertEquals(1, summary.sampleCount)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(14.5, summary.peakSpeedMps, 1e-9)
        assertEquals(3600.0, summary.peakSpinDps, 1e-9)
        assertEquals(600.0, summary.peakSpinRpm, 1e-9)
        assertEquals(12.5, summary.maxAbsRollDeg, 1e-9)
        assertEquals(6.4, summary.maxAbsPitchDeg, 1e-9)
    }

    @Test
    fun t2_f07_03_calculateNonMonotonicTimestampsWithZeroRateReturnsZeroDuration() {
        val samples = listOf(
            WireSample(timestampMs = 500L, speedCms = 400).toExpectedTelemetrySample(),
            WireSample(timestampMs = 200L, speedCms = 900).toExpectedTelemetrySample(),
            WireSample(timestampMs = 900L, speedCms = 600).toExpectedTelemetrySample(),
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 1, sampleRateHz = 0, samples = samples)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(9.0, summary.peakSpeedMps, 1e-9)
    }

    @Test
    fun t2_f07_04_calculateEqualTimestampsWithZeroRateReturnsZeroDuration() {
        val samples = List(4) {
            WireSample(timestampMs = 1_000L, speedCms = 300).toExpectedTelemetrySample()
        }
        val summary = FlightSummaryCalculator.calculate(flightId = 2, sampleRateHz = 0, samples = samples)
        assertEquals(0.0, summary.durationSec, 1e-9)
        assertEquals(4, summary.sampleCount)
    }

    @Test
    fun t2_f07_05_calculateNegativeSpinAndNaNSamplesDoNotPoisonFinitePeaks() {
        val base = WireSample(
            timestampMs = 0L,
            rollCdeg = -1800,
            pitchCdeg = -900,
            speedCms = 1800,
            magSpinDps = -7200,
        ).toExpectedTelemetrySample()
        val nanSample = base.copy(
            timestampMs = 10L,
            rollDeg = Double.NaN,
            pitchDeg = Double.NaN,
            magSpinDps = Double.NaN,
            magSpinRpm = Double.NaN,
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 3, sampleRateHz = 100, samples = listOf(nanSample, base))
        assertEquals(18.0, summary.peakSpeedMps, 1e-9)
        assertEquals(7200.0, summary.peakSpinDps, 1e-9)
        assertEquals(1200.0, summary.peakSpinRpm, 1e-9)
        assertEquals(18.0, summary.maxAbsRollDeg, 1e-9)
        assertEquals(9.0, summary.maxAbsPitchDeg, 1e-9)
    }

    // =========================================================================
    // F8: 15-Column CSV Formatter & Exporter (Locale.FRANCE, Empty, NaN, Bounds)
    // =========================================================================

    @Test
    fun t2_f08_01_formatCsvWithEmptySamplesOutputsHeaderLineOnly() {
        val csv = CsvFormatter.formatCsv(emptyList())
        assertEquals("${CsvFormatter.CSV_HEADER}\n", csv)
        assertEquals(1, csv.trimEnd('\n').split('\n').size)
    }

    @Test
    fun t2_f08_02_formatCsvUnderLocaleFranceAlwaysUsesDotDecimalSeparator() {
        val sample = WireSample(
            timestampMs = 500L,
            rollCdeg = -1845,
            pitchCdeg = 925,
            yawCdeg = -12345,
            aLinXCms2 = 123,
            aLinYCms2 = -456,
            aLinZCms2 = 981,
            velXCms = 1234,
            velYCms = -567,
            velZCms = 89,
            speedCms = 1361,
            magSpinDps = -3600,
            gyroSpinDps = -3595,
        ).toExpectedTelemetrySample()

        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val csv = CsvFormatter.formatCsv(listOf(sample))
            val lines = csv.trimEnd('\n').split('\n')
            assertEquals(2, lines.size)
            val cols = lines[1].split(',')
            assertEquals(15, cols.size)
            assertEquals("500", cols[0])
            assertTrue(cols.drop(1).all { it.contains('.') })
            assertEquals("-3600.00", cols[11])
            assertEquals("-600.00", cols[12])
            assertEquals("-10.000", cols[13])
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun t2_f08_03_formatRowPreservesNegativeSpinSignsAndExtremeWireValues() {
        val extreme = WireSample(
            timestampMs = 0xFFFFFFFFL,
            rollCdeg = Short.MIN_VALUE,
            pitchCdeg = Short.MAX_VALUE,
            yawCdeg = 0,
            aLinXCms2 = Short.MIN_VALUE,
            aLinYCms2 = Short.MAX_VALUE,
            aLinZCms2 = 0,
            velXCms = Short.MIN_VALUE,
            velYCms = Short.MAX_VALUE,
            velZCms = 0,
            speedCms = 65_535,
            magSpinDps = -7920,
            gyroSpinDps = -7915,
        ).toExpectedTelemetrySample()
        val row = CsvFormatter.formatRow(extreme)
        assertEquals(
            "4294967295,-327.68,327.67,0.00,-327.680,327.670,0.000,-327.680,327.670,0.000,655.350,-7920.00,-1320.00,-22.000,-7915.00",
            row,
        )
    }

    @Test
    fun t2_f08_04_defaultFileNameEnforcesUint16FlightIdBoundaries() {
        val zeroName = CsvFormatter.defaultFileName(0, 1_700_000_000_000L)
        val maxName = CsvFormatter.defaultFileName(65_535, 1_700_000_000_000L)
        assertTrue(zeroName.startsWith("smart_frisbee_flight_00_"))
        assertTrue(maxName.startsWith("smart_frisbee_flight_65535_"))
        assertTrue(zeroName.endsWith(".csv"))
        assertTrue(maxName.endsWith(".csv"))

        assertFailsIllegalArgument { CsvFormatter.defaultFileName(-1, 1_700_000_000_000L) }
        assertFailsIllegalArgument { CsvFormatter.defaultFileName(65_536, 1_700_000_000_000L) }
    }

    @Test
    fun t2_f08_05_formatRowHandlesNaNAndInfinityWithoutFormatExceptions() {
        val sample = TelemetrySample(
            timestampMs = 0L,
            rollDeg = Double.NaN,
            pitchDeg = Double.POSITIVE_INFINITY,
            yawDeg = Double.NEGATIVE_INFINITY,
            aLinXMps2 = 0.0,
            aLinYMps2 = 0.0,
            aLinZMps2 = 0.0,
            velXMps = 0.0,
            velYMps = 0.0,
            velZMps = 0.0,
            speedMps = Double.POSITIVE_INFINITY,
            magSpinDps = Double.NaN,
            magSpinRpm = Double.NaN,
            magSpinHz = Double.NaN,
            gyroSpinDps = Double.NEGATIVE_INFINITY,
        )
        val row = CsvFormatter.formatRow(sample)
        val cols = row.split(',')
        assertEquals(15, cols.size)
        assertEquals("NaN", cols[1])
        assertEquals("Infinity", cols[2])
        assertEquals("-Infinity", cols[3])
        assertEquals("Infinity", cols[10])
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

        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(2).map { it.toExpectedTelemetrySample() }
        val saved = repo.saveFlight(flightId = 1, sampleRateHz = 100, samples = samples)
        assertTrue(saved.isSuccess)
        assertEquals(1, repo.flights.value.size)
    }

    @Test
    fun t2_f09_02_loadFlightFailsOnMissingTruncatedOrOversizedBinaryFiles() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("corrupt_bin")
        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(flightId = 5, sampleRateHz = 100, samples = samples).getOrThrow()
        val binFile = File(dir, "${meta.id}.bin")
        val originalBytes = binFile.readBytes()

        // Truncated by 1 byte
        binFile.writeBytes(originalBytes.copyOf(originalBytes.size - 1))
        assertTrue(repo.loadFlight(meta.id).isFailure)

        // Oversized by 32 bytes
        binFile.writeBytes(originalBytes + ByteArray(32))
        assertTrue(repo.loadFlight(meta.id).isFailure)

        // Missing completely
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

        // Too short (< 24 bytes)
        partialFile.writeBytes(ByteArray(12))
        assertNull(repo.loadPartialBuffer())

        // Wrong magic (24 bytes)
        partialFile.writeBytes(ByteArray(24) { 0x42 })
        assertNull(repo.loadPartialBuffer())

        // Valid save followed by truncation
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        repo.savePartialBuffer(
            flightId = 8,
            sampleCount = 3,
            sampleRateHz = 100,
            samples = arrayOf(samples[0], samples[1], null),
            receivedMask = booleanArrayOf(true, true, false),
        )
        val validBytes = partialFile.readBytes()
        partialFile.writeBytes(validBytes.copyOf(validBytes.size - 4))
        assertNull(repo.loadPartialBuffer())

        // Corrupt entry index to non-increasing (second idx = 0 <= first idx = 0)
        val badIdxBytes = validBytes.copyOf()
        val secondIdxOffset = 24 + (4 + 32)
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

        assertTrue(repo.saveFlight(flightId = -1, sampleRateHz = 100, samples = emptyList()).isFailure)
        assertTrue(repo.saveFlight(flightId = 65_536, sampleRateHz = 100, samples = emptyList()).isFailure)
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

        // Calling cancelAll when idle should be a safe no-op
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

            // Granting permissions clears stale missing-permission list
            vm.refreshPermissions(granted = true, missingPermissions = api31Missing)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.permissionsGranted)
            assertTrue(vm.uiState.value.permissionMissingList.isEmpty())

            // Disconnected boundary: stopScan/refreshStatus are safe; syncNow sets error without writing control
            vm.stopScan()
            vm.refreshStatus()
            assertNull(vm.uiState.value.transferState.lastError)
            vm.syncNow()
            advanceUntilIdle()
            assertEquals(1, ble.scanStopCount)
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals("Cannot sync: BLE device is not connected", vm.uiState.value.transferState.lastError)
            assertTrue(ble.writtenControlPayloads.isEmpty())

            // Scanning -> Connecting -> unexpected drop before Connected completes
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
            vm.calibrateImu()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.transferState.lastError)
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.clearTransferError()
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertNull(vm.uiState.value.transferState.statusMessage)

            // Connect directly to an address absent from discoveredDevices; stopScan must not drop link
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

            // Transport readStatus / writeControl failures surface cleanly in transferState.lastError
            ble.readStatusSupplier = { Result.failure(GattDisconnectedException("GATT link lost during readStatus")) }
            vm.refreshStatus()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("Failed to read status: GATT link lost during readStatus") == true)
            assertNull(vm.uiState.value.transferState.currentStatus)

            ble.failWriteControlWith = { IllegalStateException("GATT writeControl rejected") }
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.clearTransferError()
            vm.calibrateImu()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("Command failed: GATT writeControl rejected") == true)

            // Unexpected disconnect mid-Connected clears status and auto-reconnects when enabled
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
            assertEquals("MTU: 23 bytes | Mag: -- | Cal: --", HomeFormatters.formatCapabilitiesBannerLine(23, null))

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

            ble.emitRawStatus(byteArrayOf(0x03, 0x06, 0x09, 0x00, 0x0F)) // only 5 bytes
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.transferState.lastError)
            assertEquals(DiscState.STATIC_WAIT, vm.uiState.value.transferState.currentStatus?.state)
            assertEquals(9, vm.uiState.value.transferState.currentStatus?.flightId)
        }
    }

    @Test
    fun t2_f12_03_unknownDiscStateCodeFromWireDisablesSyncAndStaticControls() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitRawStatus(
                SimulatedEsp32Transport.encodeStatusPacket(
                    stateCode = 0xFE,
                    flagsRaw = 0x06,
                    flightId = 3,
                    sampleCount = 10L,
                    sampleRateHz = 100,
                    staticMs = 4000,
                )
            )
            advanceUntilIdle()

            val transfer = vm.uiState.value.transferState
            assertEquals(DiscState.UNKNOWN, transfer.currentStatus?.state)
            assertFalse(transfer.isStaticControlAllowed)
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
            vm.refreshStatus() // disconnected no-op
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
            ble.emitRawData(ByteArray(13)) // malformed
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

            // Wrong flight ID -> ignored
            ble.emitWireDataChunk(flightId = 999, firstIdx = 0L, samples = samples)
            // Completely OOB indices -> ignored
            ble.emitWireDataChunk(flightId = 20, firstIdx = 5L, samples = samples.subList(0, 2))
            // Partially overlapping: idx 3..6 when sampleCount=5 -> only 3,4 accepted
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
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedTelemetrySample() }
        val repo1 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        repo1.savePartialBuffer(
            flightId = 33,
            sampleCount = 6,
            sampleRateHz = 100,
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

            // Same flightId but changed sampleCount -> discard and start from 0
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 50, sampleCount = 8L)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.transferState.partialBufferedCount)
            assertEquals(listOf(0L, 0L), ble.startTransferIndices())

            // Receive 2 samples then IDLE -> buffer discarded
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
            vm.pauseTransfer() // no-op when IDLE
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
                samples: List<TelemetrySample>,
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

            assertEquals(listOf(0L), ble.startTransferIndices()) // no second START_TRANSFER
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

            // Send 35 samples in 5 chunks of 7 without disconnecting
            for (start in 0 until 35 step 7) {
                ble.emitWireDataChunk(75, start.toLong(), samples.subList(start, start + 7))
            }
            advanceUntilIdle()

            val persisted = repo.loadPartialBuffer()
            assertNotNull(persisted)
            assertEquals(35, persisted!!.receivedCount)
            assertEquals(35, persisted.nextMissingIdx)
            assertTrue(ble.ackedFlightIds().isEmpty())
        }
    }

    // =========================================================================
    // F16: Static-Only Control Gating (Null Status, Unknown, Write Fail, Transitions)
    // =========================================================================

    @Test
    fun t2_f16_01_controlsBlockedWhenConnectedBeforeFirstStatusReceived() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()

            assertNull(vm.uiState.value.transferState.currentStatus)
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)

            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())
            assertNotNull(vm.uiState.value.transferState.lastError)
        }
    }

    @Test
    fun t2_f16_02_controlsBlockedInUnknownDiscState() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitRawStatus(SimulatedEsp32Transport.encodeStatusPacket(99, 0x06, 1, 0L, 100, 0))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())
            assertNotNull(vm.uiState.value.transferState.lastError)
        }
    }

    @Test
    fun t2_f16_03_writeFailureOnStaticControlsSetsErrorWithoutSuccessStatusMessage() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            ble.failWriteControlWith = { IOException("GATT write error 133") }
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()

            vm.calibrateImu()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("GATT write error 133") == true)
            assertFalse(vm.uiState.value.transferState.statusMessage?.contains("Calibration command sent") == true)

            vm.zeroYawVel()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.lastError?.contains("GATT write error 133") == true)
            assertFalse(vm.uiState.value.transferState.statusMessage?.contains("Zero yaw/velocity command sent") == true)
        }
    }

    @Test
    fun t2_f16_04_transitionToInFlightImmediatelyDisablesStaticControls() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 4, sampleCount = 5L)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)

            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 5, sampleCount = 1L)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)

            vm.calibrateImu()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    @Test
    fun t2_f16_05_controlsBlockedAtStaticWait3999MsAndUnlockedAtTransferReady() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 6, sampleCount = 10L, staticMs = 3_999)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.zeroYawVel()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 6, sampleCount = 10L, staticMs = 4_000)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.zeroYawVel()
            advanceUntilIdle()
            assertEquals(listOf(DecodedControlPayload.ZeroYawVel), ble.decodedCommands)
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
        assertEquals("MTU: 23 bytes | Mag: -- | Cal: --", HomeFormatters.formatCapabilitiesBannerLine(23, null))
        val badFlags = DiscStatus(DiscState.IDLE, StatusFlags(psramFull = true, magOk = false, calibrated = false), 1, 0L, 100, 0)
        assertEquals("MTU: 247 bytes | Mag: FAIL | Cal: Needed", HomeFormatters.formatCapabilitiesBannerLine(247, badFlags))

        val negativeBpsProgress = TransferProgress(flightId = 1, receivedSamples = 0, totalSamples = 10, elapsedMs = 0L, bytesPerSecond = -50.0)
        assertEquals("0 / 10 samples  •  0.0 s  •  0.0 KB/s", HomeFormatters.formatTransferProgressLine(negativeBpsProgress))
    }

    @Test
    fun t2_f17_04_homeFormattersEnforceDotDecimalsUnderLocaleFrance() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("12.4 s", HomeFormatters.formatDurationSec(12.4))
            assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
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
        val inFlight = DiscStatus(DiscState.IN_FLIGHT, StatusFlags(), 2, 10L, 100, 0)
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
    // F18: Screen 2 Flight Summary, Plots & Handover Shading (Edge Math)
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
        assertEquals(0, TelemetryChartMath.computeElapsedTimesSec(emptyList(), 100).size)
        val one = listOf(WireSample(timestampMs = 500L).toExpectedTelemetrySample())
        assertArrayEquals(doubleArrayOf(0.0), TelemetryChartMath.computeElapsedTimesSec(one, 100), 1e-9)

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
            com.smartfrisbee.telemetry.ui.charts.ChartSeriesSpec("s", "S", "u", 0L, doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY))
        )
        val nanY = TelemetryChartMath.computeYAxisRange(nanSeries, 0..1)
        assertEquals(-1.0, nanY.min, 1e-9)
        assertEquals(1.0, nanY.max, 1e-9)

        val flatSeries = listOf(
            com.smartfrisbee.telemetry.ui.charts.ChartSeriesSpec("s", "S", "u", 0L, doubleArrayOf(5.0, 5.0, 5.0))
        )
        val flatY = TelemetryChartMath.computeYAxisRange(flatSeries, 0..2)
        assertTrue(flatY.max > flatY.min)

        assertTrue(TelemetryChartMath.decimateMinMax(nonMono, doubleArrayOf(1.0, 2.0), 0..1, maxBuckets = 0).isEmpty())
        assertNull(TelemetryChartMath.findNearestSampleIndex(DoubleArray(0), 1.0))
        assertNull(TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(0.0, 1.0), Double.NaN))
    }

    @Test
    fun t2_f18_04_handoverDetectsNegativeHighSpinAndRespectsExplicitFlagPresence() {
        val times = DoubleArray(4) { it * 0.1 }
        val negHighSpin = List(4) { i ->
            WireSample(
                timestampMs = i * 100L,
                magSpinDps = if (i in 1..2) -4200 else -800,
                gyroSpinDps = if (i in 1..2) -4100 else -800,
                flags = 0,
            ).toExpectedTelemetrySample()
        }
        val heuristic = TelemetryChartMath.detectHandoverIntervalsWithFallback(negHighSpin, times)
        assertEquals(1, heuristic.size)
        assertEquals(1..2, heuristic[0].startIdx..heuristic[0].endIdx)

        // With explicit flag set on sample 0, fallback heuristic on sample 2 must not trigger extra interval
        val mixed = listOf(
            negHighSpin[0].copy(flags = SampleFlags.BIT_MAG_HANDOVER),
            negHighSpin[1],
            negHighSpin[2],
            negHighSpin[3],
        )
        val explicitOnly = TelemetryChartMath.detectHandoverIntervalsWithFallback(mixed, times)
        assertEquals(1, explicitOnly.size)
        assertEquals(0..0, explicitOnly[0].startIdx..explicitOnly[0].endIdx)

        // All-static flight without motion or ZUPT bit returns empty static intervals
        val motionless = List(4) { i -> WireSample(timestampMs = i * 100L).toExpectedTelemetrySample() }
        assertTrue(TelemetryChartMath.detectStaticIntervals(motionless, times).isEmpty())
    }

    @Test
    fun t2_f18_05_speedSeriesToggleAndDegeneratePixelMappingAreSafe() {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val speedOnly = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPEED, samples, includeVelocityComponents = false)
        assertEquals(listOf("Speed"), speedOnly.map { it.label })

        val zeroSpanVp = PlotViewport(2.0, 2.0, 2.0, 2.0)
        assertEquals(10f, TelemetryChartMath.mapTimeToX(2.0, zeroSpanVp, 10f, 0f), 1e-6f)
        assertEquals(2.0, TelemetryChartMath.mapXToTime(50f, zeroSpanVp, 10f, 0f), 1e-9)

        val yRange = TelemetryChartMath.computeYAxisRange(speedOnly, 0..2)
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
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(1, 100, samples).getOrThrow()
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
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(2, 100, samples).getOrThrow()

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
        val samplesA = SimulatedEsp32Transport.buildTrajectoryWireSamples(2).map { it.toExpectedTelemetrySample() }
        val samplesB = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
        val metaA = delegate.saveFlight(1, 100, samplesA).getOrThrow()
        val metaB = delegate.saveFlight(2, 100, samplesB).getOrThrow()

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

            ble.stageFlight(flightId = 1, sampleRateHz = 100, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3))
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 3L)
            advanceUntilIdle()

            epochMs += 10_000L
            ble.stageFlight(flightId = 1, sampleRateHz = 100, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5))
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
            vm.exportCsvToDownloadsById("missing_id")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError?.contains("Failed to load flight for export") == true)
            assertTrue(csv.downloadsExports.isEmpty())

            vm.clearExportStatusMessage()
            vm.shareCsvById("missing_id")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isExportError)
            assertTrue(csv.shareExports.isEmpty())
        }
    }

    @Test
    fun t2_f20_02_shareFailureSetsErrorAndSubsequentDownloadClearsErrorState() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(9, 100, samples).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
            csv.nextShareError = IOException("No share target available")
            vm.shareCsvById(meta.id)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError?.contains("No share target available") == true)
            assertNull(vm.uiState.value.lastExportResult)

            vm.exportCsvToDownloadsById(meta.id)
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
                vm.exportCsvToDownloadsById(meta.id)
                advanceUntilIdle()
                assertFalse(vm.uiState.value.isExportError)
                val exported = csv.downloadsExports.single()
                assertEquals("${CsvFormatter.CSV_HEADER}\n", exported.csvContent)
                assertTrue(exported.fileName.startsWith("smart_frisbee_flight_00_"))
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun t2_f20_04_endToEndMultiInterruptionBleDropAndThrowResumeExportsExactCsv() = runTest(mainDispatcherRule.dispatcher) {
        val wireSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(20, sampleRateHz = 100)
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, csv ->
            ble.autoRespondToCommands = true
            ble.chunkSizeSamples = 3
            ble.stageFlight(flightId = 88, sampleRateHz = 100, samples = wireSamples)
            ble.disconnectAfterSamplesInCurrentStream = 6

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 88, sampleCount = 20L, sampleRateHz = 100)
            advanceUntilIdle()
            assertEquals(6, vm.uiState.value.transferState.partialBufferedCount)

            // Reconnect, resume from 6, receive 5 more samples, then get interrupted by a throw
            ble.autoRespondToCommands = false
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 88, sampleCount = 20L, sampleRateHz = 100)
            advanceUntilIdle()
            ble.emitWireDataChunk(flightId = 88, firstIdx = 6L, samples = wireSamples.subList(6, 11))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 88, sampleCount = 20L, sampleRateHz = 100, staticMs = 0)
            advanceUntilIdle()
            assertEquals(11, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            // Disc lands again -> resume from 11 and finish all 20
            ble.autoRespondToCommands = true
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 88, sampleCount = 20L, sampleRateHz = 100)
            advanceUntilIdle()

            assertEquals(listOf(0L, 6L, 11L), ble.startTransferIndices())
            assertEquals(listOf(88), ble.ackedFlightIds())

            val savedId = vm.uiState.value.flights.single().id
            vm.exportCsvToDownloadsById(savedId)
            advanceUntilIdle()

            val lines = csv.downloadsExports.single().csvContent.trimEnd('\n').split('\n')
            assertEquals(21, lines.size)
            assertEquals(CsvFormatter.CSV_HEADER, lines[0])
            for (i in wireSamples.indices) {
                assertEquals(
                    CsvFormatter.formatRow(wireSamples[i].toExpectedTelemetrySample()),
                    lines[i + 1],
                )
            }
        }
    }

    @Test
    fun t2_f20_05_endToEndUint16MaxFlightNegativeSpinZeroRateUnderLocaleFrance() = runTest(mainDispatcherRule.dispatcher) {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val wireSamples = listOf(
                WireSample(
                    timestampMs = 1_000L,
                    rollCdeg = Short.MIN_VALUE,
                    pitchCdeg = Short.MAX_VALUE,
                    speedCms = 500,
                    magSpinDps = -7920,
                    gyroSpinDps = -7900,
                ),
                WireSample(
                    timestampMs = 3_500L,
                    rollCdeg = 1200,
                    pitchCdeg = -600,
                    speedCms = 2200,
                    magSpinDps = -3600,
                    gyroSpinDps = -3590,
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
                assertEquals(1320.0, meta.summary.peakSpinRpm, 1e-9)
                assertEquals(327.68, meta.summary.maxAbsRollDeg, 1e-9)

                vm.shareCsvById(meta.id)
                advanceUntilIdle()
                val shared = csv.shareExports.single()
                assertTrue(shared.fileName.startsWith("smart_frisbee_flight_65535_"))
                val lines = shared.csvContent.trimEnd('\n').split('\n')
                assertEquals(3, lines.size)
                assertEquals(15, lines[1].split(',').size)
                assertTrue(lines[1].split(',').drop(1).all { it.contains('.') })
                assertTrue(lines[1].contains("-7920.00,-1320.00,-22.000"))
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
