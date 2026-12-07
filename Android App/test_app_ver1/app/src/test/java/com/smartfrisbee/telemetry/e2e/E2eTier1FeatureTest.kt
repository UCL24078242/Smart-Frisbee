package com.smartfrisbee.telemetry.e2e

import android.Manifest
import android.os.Build
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.ble.GattDisconnectedException
import com.smartfrisbee.telemetry.ble.GattOperationFailedException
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
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetryChunk
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.ui.DiscBadgeInfo
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.charts.SpinPlotUnit
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.charts.TimeDomain
import com.smartfrisbee.telemetry.ui.navigation.AppRoutes
import com.smartfrisbee.telemetry.ui.navigation.BottomNavTab
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tier 1 E2E Equivalence-Class Test Suite:
 * 5 distinct requirement-driven tests per feature across all 20 features (F1..F20 = 100 tests).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier1FeatureTest {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    // =========================================================================
    // F1: Toolchain & Build / APK Structure
    // =========================================================================

    @Test
    fun t1_f01_01_appBuildGradleConfiguresAndroidSdkVersionsAndNamespace() {
        val gradle = AppManifestInspector.appBuildGradleKts()
        assertTrue(gradle.contains("namespace = \"com.smartfrisbee.telemetry\""))
        assertTrue(gradle.contains("applicationId = \"com.smartfrisbee.telemetry\""))
        assertTrue(gradle.contains("compileSdk = 36"))
        assertTrue(gradle.contains("targetSdk = 35"))
        assertTrue(gradle.contains("minSdk = 26"))
    }

    @Test
    fun t1_f01_02_rootAndAppGradleEnableComposeSerializationAndJvm17() {
        val rootGradle = AppManifestInspector.rootBuildGradleKts()
        val appGradle = AppManifestInspector.appBuildGradleKts()
        val props = AppManifestInspector.gradleProperties()

        assertTrue(rootGradle.contains("com.android.application"))
        assertTrue(rootGradle.contains("org.jetbrains.kotlin.plugin.compose"))
        assertTrue(rootGradle.contains("org.jetbrains.kotlin.plugin.serialization"))

        assertTrue(appGradle.contains("compose = true"))
        assertTrue(appGradle.contains("JavaVersion.VERSION_17"))
        assertTrue(appGradle.contains("JvmTarget.JVM_17"))
        assertTrue(props.contains("android.useAndroidX=true"))
    }

    @Test
    fun t1_f01_03_requiredDependenciesForComposeNavigationCoroutinesSerializationPresent() {
        val appGradle = AppManifestInspector.appBuildGradleKts()
        val requiredArtifacts = listOf(
            "androidx.compose:compose-bom",
            "androidx.compose.material3:material3",
            "androidx.navigation:navigation-compose",
            "androidx.lifecycle:lifecycle-viewmodel-compose",
            "androidx.lifecycle:lifecycle-runtime-compose",
            "org.jetbrains.kotlinx:kotlinx-coroutines-android",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
            "junit:junit",
            "org.jetbrains.kotlinx:kotlinx-coroutines-test",
        )
        for (artifact in requiredArtifacts) {
            assertTrue("Missing dependency $artifact", appGradle.contains(artifact))
        }
    }

    @Test
    fun t1_f01_04_applicationComponentClassesAreLoadableOnJvmClasspath() {
        val classes = listOf(
            "com.smartfrisbee.telemetry.model.BleUuids",
            "com.smartfrisbee.telemetry.protocol.BinaryCodec",
            "com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator",
            "com.smartfrisbee.telemetry.csv.CsvFormatter",
            "com.smartfrisbee.telemetry.storage.FileFlightRepository",
            "com.smartfrisbee.telemetry.ble.GattOperationQueue",
            "com.smartfrisbee.telemetry.ble.BlePermissionHelper",
            "com.smartfrisbee.telemetry.transfer.TelemetryTransferManager",
            "com.smartfrisbee.telemetry.ui.MainViewModel",
            "com.smartfrisbee.telemetry.ui.HomeFormatters",
            "com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath",
        )
        for (fqcn in classes) {
            val loaded = Class.forName(fqcn)
            assertEquals(fqcn, loaded.name)
        }
    }

    @Test
    fun t1_f01_05_stringsXmlDefinesAppNamePermissionRationalesAndShareTitle() {
        val stringsXml = AppManifestInspector.stringsXml()
        val stringNodes = AppManifestInspector.parseXmlElements(stringsXml, "string")
        val byName = stringNodes.associate { it.getAttribute("name") to it.textContent.trim() }

        assertEquals("Smart Frisbee Telemetry", byName["app_name"])
        assertTrue(byName["ble_permission_rationale"]?.isNotBlank() == true)
        assertTrue(byName["location_permission_rationale"]?.isNotBlank() == true)
        assertTrue(byName["csv_share_chooser_title"]?.isNotBlank() == true)
    }

    // =========================================================================
    // F2: AndroidManifest BLE Permissions & FileProvider
    // =========================================================================

    @Test
    fun t1_f02_01_manifestDeclaresAndroid12BlePermissionsWithNeverForLocation() {
        val manifest = AppManifestInspector.manifestXml()
        val permissions = AppManifestInspector.parseXmlElements(manifest, "uses-permission")
        val byName = permissions.associateBy {
            with(AppManifestInspector) { it.androidAttr("name") }
        }

        val scanPerm = byName["android.permission.BLUETOOTH_SCAN"]
        assertNotNull("BLUETOOTH_SCAN must be declared", scanPerm)
        val scanFlags = with(AppManifestInspector) { scanPerm!!.androidAttr("usesPermissionFlags") }
        assertTrue("BLUETOOTH_SCAN must include neverForLocation", scanFlags.contains("neverForLocation"))

        val connectPerm = byName["android.permission.BLUETOOTH_CONNECT"]
        assertNotNull("BLUETOOTH_CONNECT must be declared", connectPerm)
        assertEquals("", with(AppManifestInspector) { connectPerm!!.androidAttr("maxSdkVersion") })
    }

    @Test
    fun t1_f02_02_manifestDeclaresLegacyBleAndLocationPermissionsCappedAtApi30() {
        val manifest = AppManifestInspector.manifestXml()
        val permissions = AppManifestInspector.parseXmlElements(manifest, "uses-permission")
        val byName = permissions.associateBy {
            with(AppManifestInspector) { it.androidAttr("name") }
        }

        val legacyPerms = listOf(
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_ADMIN",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
        )
        for (name in legacyPerms) {
            val elem = byName[name]
            assertNotNull("Legacy permission $name must be declared", elem)
            val maxSdk = with(AppManifestInspector) { elem!!.androidAttr("maxSdkVersion") }
            assertEquals("$name must have maxSdkVersion=30", "30", maxSdk)
        }
    }

    @Test
    fun t1_f02_03_manifestDeclaresBleRequiredFeatureAndFileProvider() {
        val manifest = AppManifestInspector.manifestXml()
        val features = AppManifestInspector.parseXmlElements(manifest, "uses-feature")
        val bleFeature = features.firstOrNull {
            with(AppManifestInspector) { it.androidAttr("name") == "android.hardware.bluetooth_le" }
        }
        assertNotNull("bluetooth_le uses-feature must be declared", bleFeature)
        assertEquals("true", with(AppManifestInspector) { bleFeature!!.androidAttr("required") })

        val providers = AppManifestInspector.parseXmlElements(manifest, "provider")
        val fileProvider = providers.firstOrNull {
            with(AppManifestInspector) { it.androidAttr("name") == "androidx.core.content.FileProvider" }
        }
        assertNotNull("FileProvider must be declared", fileProvider)
        assertEquals(
            "\${applicationId}.fileprovider",
            with(AppManifestInspector) { fileProvider!!.androidAttr("authorities") },
        )
        assertEquals("false", with(AppManifestInspector) { fileProvider!!.androidAttr("exported") })
        assertEquals("true", with(AppManifestInspector) { fileProvider!!.androidAttr("grantUriPermissions") })

        val metaNodes = AppManifestInspector.parseXmlElements(manifest, "meta-data")
        assertTrue(metaNodes.any {
            with(AppManifestInspector) {
                it.androidAttr("name") == "android.support.FILE_PROVIDER_PATHS" &&
                    it.androidAttr("resource") == "@xml/file_paths"
            }
        })
    }

    @Test
    fun t1_f02_04_filePathsXmlDeclaresCacheFilesAndExternalDownloadsExports() {
        val pathsXml = AppManifestInspector.filePathsXml()
        val cachePaths = AppManifestInspector.parseXmlElements(pathsXml, "cache-path")
        val filesPaths = AppManifestInspector.parseXmlElements(pathsXml, "files-path")
        val externalDownloads = AppManifestInspector.parseXmlElements(pathsXml, "external-files-path")

        assertTrue(cachePaths.any { it.getAttribute("path") == "exports/" })
        assertTrue(filesPaths.any { it.getAttribute("path") == "exports/" })
        assertTrue(externalDownloads.any { it.getAttribute("path") == "Download/" })
    }

    @Test
    fun t1_f02_05_blePermissionHelperPartitionsPermissionsByApiLevel() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.O),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.R),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.S),
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.requiredPermissions(35),
        )
        assertTrue(BlePermissionHelper.connectPermissions(Build.VERSION_CODES.R).isEmpty())
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT),
            BlePermissionHelper.connectPermissions(Build.VERSION_CODES.S),
        )
    }

    // =========================================================================
    // F3: Core Domain Models & UUID Contracts
    // =========================================================================

    @Test
    fun t1_f03_01_bleUuidsAndProtocolConstantsMatchGattSpec() {
        assertEquals("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.SERVICE_UUID.toString())
        assertEquals("7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.STATUS_CHAR_UUID.toString())
        assertEquals("7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.DATA_CHAR_UUID.toString())
        assertEquals("7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.CONTROL_CHAR_UUID.toString())
        assertEquals("00002902-0000-1000-8000-00805f9b34fb", BleUuids.CCCD_UUID.toString())

        assertEquals(247, BleUuids.TARGET_MTU)
        assertEquals(12, BleUuids.STATUS_PAYLOAD_BYTES)
        assertEquals(6, BleUuids.DATA_HEADER_BYTES)
        assertEquals(32, BleUuids.TELEMETRY_SAMPLE_BYTES)
        assertEquals(7, BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU)
        assertEquals(230, BleUuids.DATA_HEADER_BYTES + 7 * BleUuids.TELEMETRY_SAMPLE_BYTES)
    }

    @Test
    fun t1_f03_02_discStateCodesAndStaticControlAllowancesMatchSpec() {
        assertEquals(DiscState.IDLE, DiscState.fromCode(0))
        assertEquals(DiscState.IN_FLIGHT, DiscState.fromCode(1))
        assertEquals(DiscState.STATIC_WAIT, DiscState.fromCode(2))
        assertEquals(DiscState.TRANSFER_READY, DiscState.fromCode(3))
        assertEquals(DiscState.TRANSFERRING, DiscState.fromCode(4))
        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(99))

        assertTrue(DiscState.IDLE.isStaticControlAllowed)
        assertTrue(DiscState.TRANSFER_READY.isStaticControlAllowed)
        assertFalse(DiscState.IN_FLIGHT.isStaticControlAllowed)
        assertFalse(DiscState.STATIC_WAIT.isStaticControlAllowed)
        assertFalse(DiscState.TRANSFERRING.isStaticControlAllowed)
        assertFalse(DiscState.UNKNOWN.isStaticControlAllowed)
    }

    @Test
    fun t1_f03_03_statusFlagsAndSampleFlagsExtractIndependentBitfields() {
        val statusFlags = StatusFlags.fromRaw(0x05) // psramFull=1, magOk=0, calibrated=1
        assertTrue(statusFlags.psramFull)
        assertFalse(statusFlags.magOk)
        assertTrue(statusFlags.calibrated)

        val magOnlyStatus = StatusFlags.fromRaw(0x02)
        assertFalse(magOnlyStatus.psramFull)
        assertTrue(magOnlyStatus.magOk)
        assertFalse(magOnlyStatus.calibrated)

        val sampleFlags = SampleFlags.fromRaw(0x0002)
        assertFalse(sampleFlags.zuptActive)
        assertTrue(sampleFlags.magHandoverActive)

        val bothSampleFlags = SampleFlags.fromRaw(0x0003)
        assertTrue(bothSampleFlags.zuptActive)
        assertTrue(bothSampleFlags.magHandoverActive)
    }

    @Test
    fun t1_f03_04_discStatusAndTelemetrySampleComputeDerivedUnits() {
        val status = DiscStatus(
            state = DiscState.TRANSFER_READY,
            flags = StatusFlags(psramFull = false, magOk = true, calibrated = true),
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 100,
            staticMs = 4000,
        )
        assertEquals(39_680L, status.payloadBytes)
        assertEquals(12.4, status.estimatedDurationSec, 1e-9)

        val sample = TelemetrySample(
            timestampMs = 500L,
            rollDeg = 1.0,
            pitchDeg = -2.0,
            yawDeg = 3.0,
            aLinXMps2 = 0.0,
            aLinYMps2 = 0.0,
            aLinZMps2 = 9.81,
            velXMps = 10.0,
            velYMps = 0.0,
            velZMps = 0.0,
            speedMps = 10.0,
            magSpinDps = 7920.0,
            gyroSpinDps = 7900.0,
            flags = SampleFlags.BIT_MAG_HANDOVER,
        )
        assertEquals(1320.0, sample.magSpinRpm, 1e-9)
        assertEquals(22.0, sample.magSpinHz, 1e-9)
        assertFalse(sample.isZuptActive)
        assertTrue(sample.isMagHandoverActive)
    }

    @Test
    fun t1_f03_05_partialTransferStateTracksReceivedCountAndNextMissingIdx() {
        val s = WireSample(timestampMs = 10L).toExpectedTelemetrySample()
        val gapped = PartialTransferState(
            flightId = 8,
            sampleCount = 5,
            sampleRateHz = 100,
            samples = listOf(s, s, null, s, null),
            receivedMask = listOf(true, true, false, true, false),
        )
        assertEquals(3, gapped.receivedCount)
        assertEquals(2, gapped.nextMissingIdx)
        assertFalse(gapped.isComplete)

        val complete = PartialTransferState(
            flightId = 8,
            sampleCount = 2,
            sampleRateHz = 100,
            samples = listOf(s, s),
            receivedMask = listOf(true, true),
        )
        assertEquals(2, complete.receivedCount)
        assertEquals(2, complete.nextMissingIdx)
        assertTrue(complete.isComplete)
    }

    // =========================================================================
    // F4: STATUS 12-Byte Little-Endian Decoder
    // =========================================================================

    @Test
    fun t1_f04_01_decodeStatusParsesSpecTransferReadyPacket() {
        val wire = SimulatedEsp32Transport.encodeStatusPacket(
            stateCode = 3,
            flagsRaw = 0x06,
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 100,
            staticMs = 4000,
        )
        val decoded = BinaryCodec.decodeStatus(wire).getOrThrow()
        assertEquals(DiscState.TRANSFER_READY, decoded.state)
        assertFalse(decoded.flags.psramFull)
        assertTrue(decoded.flags.magOk)
        assertTrue(decoded.flags.calibrated)
        assertEquals(4, decoded.flightId)
        assertEquals(1240L, decoded.sampleCount)
        assertEquals(100, decoded.sampleRateHz)
        assertEquals(4000, decoded.staticMs)
    }

    @Test
    fun t1_f04_02_decodeStatusDecodesAllFiveDiscStatesFromWire() {
        val pairs = listOf(
            0 to DiscState.IDLE,
            1 to DiscState.IN_FLIGHT,
            2 to DiscState.STATIC_WAIT,
            3 to DiscState.TRANSFER_READY,
            4 to DiscState.TRANSFERRING,
        )
        for ((code, expected) in pairs) {
            val bytes = SimulatedEsp32Transport.encodeStatusPacket(
                stateCode = code,
                flagsRaw = 0x02,
                flightId = 1,
                sampleCount = 10L,
                sampleRateHz = 50,
                staticMs = 1000,
            )
            assertEquals(expected, BinaryCodec.decodeStatus(bytes).getOrThrow().state)
        }
    }

    @Test
    fun t1_f04_03_decodeStatusDecodesFlagCombinationsFromWire() {
        val combos = listOf(0x00, 0x01, 0x02, 0x04, 0x03, 0x07)
        for (flags in combos) {
            val bytes = SimulatedEsp32Transport.encodeStatusPacket(
                stateCode = 0,
                flagsRaw = flags,
                flightId = 2,
                sampleCount = 0L,
                sampleRateHz = 100,
                staticMs = 0,
            )
            val decoded = BinaryCodec.decodeStatus(bytes).getOrThrow().flags
            assertEquals((flags and 0x01) != 0, decoded.psramFull)
            assertEquals((flags and 0x02) != 0, decoded.magOk)
            assertEquals((flags and 0x04) != 0, decoded.calibrated)
        }
    }

    @Test
    fun t1_f04_04_decodeStatusPreservesLittleEndianByteOrderAndUnsignedWidth() {
        // Explicit byte-by-byte LE packet: state=2, flags=0x07, flightId=0x1234,
        // sampleCount=0x00010203, sampleRateHz=0x01F4 (500), staticMs=0x0FA0 (4000)
        val raw = byteArrayOf(
            0x02,
            0x07,
            0x34, 0x12,
            0x03, 0x02, 0x01, 0x00,
            0xF4.toByte(), 0x01,
            0xA0.toByte(), 0x0F,
        )
        val decoded = BinaryCodec.decodeStatus(raw).getOrThrow()
        assertEquals(DiscState.STATIC_WAIT, decoded.state)
        assertEquals(0x1234, decoded.flightId)
        assertEquals(0x00010203L, decoded.sampleCount)
        assertEquals(500, decoded.sampleRateHz)
        assertEquals(4000, decoded.staticMs)
    }

    @Test
    fun t1_f04_05_decodeStatusDistinguishesIdleZeroFlightFromActiveFlight() {
        val idle = BinaryCodec.decodeStatus(
            SimulatedEsp32Transport.encodeStatusPacket(0, 0x06, 4, 0L, 100, 0)
        ).getOrThrow()
        val inFlight = BinaryCodec.decodeStatus(
            SimulatedEsp32Transport.encodeStatusPacket(1, 0x06, 5, 320L, 100, 0)
        ).getOrThrow()

        assertEquals(DiscState.IDLE, idle.state)
        assertEquals(0L, idle.sampleCount)
        assertEquals(DiscState.IN_FLIGHT, inFlight.state)
        assertEquals(320L, inFlight.sampleCount)
        assertEquals(3.2, inFlight.estimatedDurationSec, 1e-9)
    }

    // =========================================================================
    // F5: DATA Notification Chunk Decoder & Unit Scaling
    // =========================================================================

    @Test
    fun t1_f05_01_decodeDataChunkParsesSevenSampleMaxMtuPacket() {
        val wireSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(7, sampleRateHz = 100)
        val packet = SimulatedEsp32Transport.encodeDataChunkFromWire(flightId = 4, firstIdx = 0L, samples = wireSamples)
        assertEquals(230, packet.size)

        val chunk = BinaryCodec.decodeDataChunk(packet).getOrThrow()
        assertEquals(4, chunk.flightId)
        assertEquals(0L, chunk.firstIdx)
        assertEquals(7, chunk.samples.size)
        for (i in wireSamples.indices) {
            assertEquals(wireSamples[i].toExpectedTelemetrySample(), chunk.samples[i])
        }
    }

    @Test
    fun t1_f05_02_decodeDataChunkAppliesCentidegreeAndCentiUnitScaling() {
        val wire = WireSample(
            timestampMs = 1234L,
            rollCdeg = -1845,
            pitchCdeg = 920,
            yawCdeg = -17999,
            aLinXCms2 = 125,
            aLinYCms2 = -50,
            aLinZCms2 = 981,
            velXCms = 2140,
            velYCms = -321,
            velZCms = 45,
            speedCms = 2164,
        )
        val packet = SimulatedEsp32Transport.encodeDataChunkFromWire(flightId = 1, firstIdx = 0L, samples = listOf(wire))
        val s = BinaryCodec.decodeDataChunk(packet).getOrThrow().samples.single()

        assertEquals(1234L, s.timestampMs)
        assertEquals(-18.45, s.rollDeg, 1e-9)
        assertEquals(9.20, s.pitchDeg, 1e-9)
        assertEquals(-179.99, s.yawDeg, 1e-9)
        assertEquals(1.25, s.aLinXMps2, 1e-9)
        assertEquals(-0.50, s.aLinYMps2, 1e-9)
        assertEquals(9.81, s.aLinZMps2, 1e-9)
        assertEquals(21.40, s.velXMps, 1e-9)
        assertEquals(-3.21, s.velYMps, 1e-9)
        assertEquals(0.45, s.velZMps, 1e-9)
        assertEquals(21.64, s.speedMps, 1e-9)
    }

    @Test
    fun t1_f05_03_decodeDataChunkComputesSpinRpmAndHzFromMagSpinDps() {
        val wire = WireSample(
            timestampMs = 50L,
            magSpinDps = 7920,
            gyroSpinDps = 7895,
        )
        val packet = SimulatedEsp32Transport.encodeDataChunkFromWire(flightId = 2, firstIdx = 0L, samples = listOf(wire))
        val s = BinaryCodec.decodeDataChunk(packet).getOrThrow().samples.single()

        assertEquals(7920.0, s.magSpinDps, 1e-9)
        assertEquals(1320.0, s.magSpinRpm, 1e-9)
        assertEquals(22.0, s.magSpinHz, 1e-9)
        assertEquals(7895.0, s.gyroSpinDps, 1e-9)
    }

    @Test
    fun t1_f05_04_decodeDataChunkPreservesSampleBitflagsAndReserved() {
        val wire = listOf(
            WireSample(timestampMs = 0L, flags = 0x00, reserved = 0),
            WireSample(timestampMs = 10L, flags = 0x01, reserved = 0x1234),
            WireSample(timestampMs = 20L, flags = 0x02, reserved = 0xABCD),
            WireSample(timestampMs = 30L, flags = 0x03, reserved = 0xFFFF),
        )
        val packet = SimulatedEsp32Transport.encodeDataChunkFromWire(flightId = 3, firstIdx = 10L, samples = wire)
        val decoded = BinaryCodec.decodeDataChunk(packet).getOrThrow().samples

        assertFalse(decoded[0].isZuptActive)
        assertFalse(decoded[0].isMagHandoverActive)
        assertTrue(decoded[1].isZuptActive)
        assertFalse(decoded[1].isMagHandoverActive)
        assertEquals(0x1234, decoded[1].reserved)
        assertFalse(decoded[2].isZuptActive)
        assertTrue(decoded[2].isMagHandoverActive)
        assertEquals(0xABCD, decoded[2].reserved)
        assertTrue(decoded[3].isZuptActive)
        assertTrue(decoded[3].isMagHandoverActive)
        assertEquals(0xFFFF, decoded[3].reserved)
    }

    @Test
    fun t1_f05_05_decodeDataChunkHandlesSingleAndMultiChunkIndices() {
        val all = SimulatedEsp32Transport.buildTrajectoryWireSamples(15)
        val c0 = BinaryCodec.decodeDataChunk(SimulatedEsp32Transport.encodeDataChunkFromWire(6, 0L, all.subList(0, 7))).getOrThrow()
        val c1 = BinaryCodec.decodeDataChunk(SimulatedEsp32Transport.encodeDataChunkFromWire(6, 7L, all.subList(7, 14))).getOrThrow()
        val c2 = BinaryCodec.decodeDataChunk(SimulatedEsp32Transport.encodeDataChunkFromWire(6, 14L, all.subList(14, 15))).getOrThrow()

        assertEquals(0L, c0.firstIdx)
        assertEquals(7, c0.samples.size)
        assertEquals(7L, c1.firstIdx)
        assertEquals(7, c1.samples.size)
        assertEquals(14L, c2.firstIdx)
        assertEquals(1, c2.samples.size)
        assertEquals(all[14].toExpectedTelemetrySample(), c2.samples[0])
    }

    // =========================================================================
    // F6: CONTROL Command Encoder (0x01..0x05)
    // =========================================================================

    @Test
    fun t1_f06_01_encodeStartTransferProducesFiveByteLittleEndianPayload() {
        assertArrayEquals(
            byteArrayOf(0x01, 0x00, 0x00, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0L)),
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0xD8.toByte(), 0x04, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(1240L)),
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x78, 0x56, 0x34, 0x12),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0x12345678L)),
        )
    }

    @Test
    fun t1_f06_02_encodeAckFlightProducesThreeByteLittleEndianPayload() {
        assertArrayEquals(
            byteArrayOf(0x02, 0x04, 0x00),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(4)),
        )
        assertArrayEquals(
            byteArrayOf(0x02, 0x34, 0x12),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(0x1234)),
        )
    }

    @Test
    fun t1_f06_03_encodePauseTransferProducesOneBytePayload() {
        assertArrayEquals(byteArrayOf(0x03), BinaryCodec.encodeControl(ControlCommand.PauseTransfer))
    }

    @Test
    fun t1_f06_04_encodeCalibrateProducesOneBytePayload() {
        assertArrayEquals(byteArrayOf(0x04), BinaryCodec.encodeControl(ControlCommand.Calibrate))
    }

    @Test
    fun t1_f06_05_encodeZeroYawVelProducesOneBytePayload() {
        assertArrayEquals(byteArrayOf(0x05), BinaryCodec.encodeControl(ControlCommand.ZeroYawVel))
    }

    // =========================================================================
    // F7: Flight Summary Calculator
    // =========================================================================

    @Test
    fun t1_f07_01_summaryComputesDurationFromSampleCountAndRate() {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(1240, sampleRateHz = 100)
            .map { it.toExpectedTelemetrySample() }
        val summary = FlightSummaryCalculator.calculate(flightId = 4, sampleRateHz = 100, samples = samples)

        assertEquals(4, summary.flightId)
        assertEquals(1240, summary.sampleCount)
        assertEquals(100, summary.sampleRateHz)
        assertEquals(12.4, summary.durationSec, 1e-9)
    }

    @Test
    fun t1_f07_02_summaryComputesPeakSpeedInMpsAndKmh() {
        val samples = listOf(
            WireSample(timestampMs = 0L, speedCms = 500).toExpectedTelemetrySample(),
            WireSample(timestampMs = 10L, speedCms = 2140).toExpectedTelemetrySample(),
            WireSample(timestampMs = 20L, speedCms = 1500).toExpectedTelemetrySample(),
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 1, sampleRateHz = 100, samples = samples)
        assertEquals(21.4, summary.peakSpeedMps, 1e-9)
        assertEquals(21.4 * 3.6, summary.peakSpeedKmh, 1e-9)
    }

    @Test
    fun t1_f07_03_summaryComputesPeakSpinUsingAbsoluteMagnitude() {
        val samples = listOf(
            WireSample(timestampMs = 0L, magSpinDps = 6000).toExpectedTelemetrySample(),
            WireSample(timestampMs = 10L, magSpinDps = -7920).toExpectedTelemetrySample(),
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 2, sampleRateHz = 100, samples = samples)
        assertEquals(7920.0, summary.peakSpinDps, 1e-9)
        assertEquals(1320.0, summary.peakSpinRpm, 1e-9)
    }

    @Test
    fun t1_f07_04_summaryComputesMaxAbsRollAndPitchAcrossSigns() {
        val samples = listOf(
            WireSample(timestampMs = 0L, rollCdeg = -1840, pitchCdeg = 420).toExpectedTelemetrySample(),
            WireSample(timestampMs = 10L, rollCdeg = 1200, pitchCdeg = -920).toExpectedTelemetrySample(),
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 3, sampleRateHz = 100, samples = samples)
        assertEquals(18.4, summary.maxAbsRollDeg, 1e-9)
        assertEquals(9.2, summary.maxAbsPitchDeg, 1e-9)
    }

    @Test
    fun t1_f07_05_summaryFallsBackToTimestampsWhenSampleRateZero() {
        val samples = listOf(
            WireSample(timestampMs = 1000L, speedCms = 100).toExpectedTelemetrySample(),
            WireSample(timestampMs = 2500L, speedCms = 800).toExpectedTelemetrySample(),
            WireSample(timestampMs = 5250L, speedCms = 400).toExpectedTelemetrySample(),
        )
        val summary = FlightSummaryCalculator.calculate(flightId = 5, sampleRateHz = 0, samples = samples)
        assertEquals(4.25, summary.durationSec, 1e-9)
    }

    // =========================================================================
    // F8: 15-Column CSV Formatter & Exporter
    // =========================================================================

    @Test
    fun t1_f08_01_csvHeaderMatchesPythonTelemetryLoggerColumnOrder() {
        val expected =
            "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"
        assertEquals(expected, CsvFormatter.CSV_HEADER)
        assertEquals(15, CsvFormatter.CSV_HEADER.split(',').size)
    }

    @Test
    fun t1_f08_02_csvRowFormatsEngineeringUnitsAndPrecision() {
        val sample = TelemetrySample(
            timestampMs = 1234L,
            rollDeg = -18.4,
            pitchDeg = 9.2,
            yawDeg = 179.95,
            aLinXMps2 = 1.234,
            aLinYMps2 = -0.5,
            aLinZMps2 = 9.81,
            velXMps = 12.345,
            velYMps = -3.21,
            velZMps = 0.005,
            speedMps = 12.756,
            magSpinDps = 7920.0,
            magSpinRpm = 1320.0,
            magSpinHz = 22.0,
            gyroSpinDps = 7910.25,
            flags = 0x03,
            reserved = 0x1234,
        )
        val row = CsvFormatter.formatRow(sample)
        assertEquals(
            "1234,-18.40,9.20,179.95,1.234,-0.500,9.810,12.345,-3.210,0.005,12.756,7920.00,1320.00,22.000,7910.25",
            row,
        )
    }

    @Test
    fun t1_f08_03_csvFormattingUsesDotDecimalUnderNonUsLocale() {
        val sample = WireSample(
            timestampMs = 250L,
            rollCdeg = 1234,
            pitchCdeg = -567,
            yawCdeg = 8901,
            aLinXCms2 = 111,
            aLinYCms2 = -222,
            aLinZCms2 = 981,
            velXCms = 1500,
            velYCms = -300,
            velZCms = 50,
            speedCms = 1531,
            magSpinDps = 3600,
            gyroSpinDps = 3590,
        ).toExpectedTelemetrySample()

        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val csv = CsvFormatter.formatCsv(listOf(sample))
            val lines = csv.trimEnd('\n').split('\n')
            assertEquals(2, lines.size)
            val cols = lines[1].split(',')
            assertEquals(15, cols.size)
            assertTrue(cols.drop(1).all { it.contains('.') })
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun t1_f08_04_csvDefaultFileNameIncludesZeroPaddedFlightIdAndUtcTimestamp() {
        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            val name = CsvFormatter.defaultFileName(flightId = 4, savedAtEpochMs = 1_700_000_000_000L)
            assertEquals("smart_frisbee_flight_04_20231114_221320.csv", name)
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    @Test
    fun t1_f08_05_recordingCsvExportPortExportsToDownloadsAndShareSheet() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(flightId = 4, sampleRateHz = 100, samples = samples).getOrThrow()
        val flight = repo.loadFlight(meta.id).getOrThrow()

        val exporter = RecordingCsvExportPort()
        val dl = exporter.exportToDownloads(flight).getOrThrow()
        val sh = exporter.shareCsv(flight).getOrThrow()

        assertEquals("Downloads", dl.destinationLabel)
        assertEquals("Share Sheet", sh.destinationLabel)
        assertEquals(1, exporter.downloadsExports.size)
        assertEquals(1, exporter.shareExports.size)
        val lines = exporter.downloadsExports.single().csvContent.trimEnd('\n').split('\n')
        assertEquals(6, lines.size)
        assertEquals(CsvFormatter.CSV_HEADER, lines[0])
    }

    // =========================================================================
    // F9: Local Flight & Partial-Buffer Persistence
    // =========================================================================

    @Test
    fun t1_f09_01_saveAndLoadFlightRoundTripsAllSamplesAndMetadata() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(12).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(flightId = 7, sampleRateHz = 100, samples = samples).getOrThrow()

        val loaded = repo.loadFlight(meta.id).getOrThrow()
        assertEquals(meta, loaded.meta)
        assertEquals(samples, loaded.samples)
    }

    @Test
    fun t1_f09_02_savedFlightsPersistAcrossRepositoryReinstantiation() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("persist_dir")
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(8).map { it.toExpectedTelemetrySample() }
        val repo1 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val meta = repo1.saveFlight(flightId = 9, sampleRateHz = 50, samples = samples).getOrThrow()

        val repo2 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        assertEquals(1, repo2.flights.value.size)
        val loaded = repo2.loadFlight(meta.id).getOrThrow()
        assertEquals(samples, loaded.samples)
        assertEquals(50, loaded.meta.sampleRateHz)
    }

    @Test
    fun t1_f09_03_deleteFlightRemovesBinaryAndIndexEntry() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("delete_dir")
        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val s1 = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
        val s2 = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedTelemetrySample() }
        val m1 = repo.saveFlight(flightId = 1, sampleRateHz = 100, samples = s1).getOrThrow()
        val m2 = repo.saveFlight(flightId = 2, sampleRateHz = 100, samples = s2).getOrThrow()

        assertTrue(File(dir, "${m1.id}.bin").isFile)
        assertTrue(repo.deleteFlight(m1.id).isSuccess)
        assertFalse(File(dir, "${m1.id}.bin").exists())
        assertEquals(listOf(m2.id), repo.flights.value.map { it.id })
        assertTrue(repo.loadFlight(m1.id).isFailure)
        assertEquals(s2, repo.loadFlight(m2.id).getOrThrow().samples)
    }

    @Test
    fun t1_f09_04_saveAndLoadPartialBufferPreservesNonContiguousMaskAcrossRestart() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("partial_dir")
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedTelemetrySample() }
        val repo1 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        repo1.savePartialBuffer(
            flightId = 14,
            sampleCount = 6,
            sampleRateHz = 100,
            samples = arrayOf(samples[0], samples[1], null, null, samples[4], null),
            receivedMask = booleanArrayOf(true, true, false, false, true, false),
        )

        val repo2 = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val restored = repo2.loadPartialBuffer()
        assertNotNull(restored)
        restored!!
        assertEquals(14, restored.flightId)
        assertEquals(6, restored.sampleCount)
        assertEquals(3, restored.receivedCount)
        assertEquals(2, restored.nextMissingIdx)
        assertEquals(samples[0], restored.samples[0])
        assertEquals(samples[1], restored.samples[1])
        assertNull(restored.samples[2])
        assertEquals(samples[4], restored.samples[4])
    }

    @Test
    fun t1_f09_05_clearPartialBufferRemovesPartialFileWithoutAffectingCommittedFlights() = runTest(mainDispatcherRule.dispatcher) {
        val dir = tempFolder.newFolder("clear_partial")
        val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(flightId = 3, sampleRateHz = 100, samples = samples).getOrThrow()

        repo.savePartialBuffer(
            flightId = 4,
            sampleCount = 4,
            sampleRateHz = 100,
            samples = arrayOf(samples[0], null, null, null),
            receivedMask = booleanArrayOf(true, false, false, false),
        )
        assertNotNull(repo.loadPartialBuffer())

        repo.clearPartialBuffer()
        assertNull(repo.loadPartialBuffer())
        assertEquals(samples, repo.loadFlight(meta.id).getOrThrow().samples)
    }

    // =========================================================================
    // F10: Serialized GATT Operation Queue
    // =========================================================================

    @Test
    fun t1_f10_01_queueExecutesSingleInFlightOperationAtATime() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        val inFlight = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)
        val tokens = mutableListOf<Long>()

        val jobs = (1..4).map {
            async {
                queue.enqueue<Int>(GattOperationType.WRITE_CHARACTERISTIC, label = "op$it") { token ->
                    val current = inFlight.incrementAndGet()
                    maxObserved.updateAndGet { prev -> maxOf(prev, current) }
                    tokens.add(token)
                    true
                }
            }
        }

        runCurrent()
        assertEquals(1, tokens.size)
        assertEquals(3, queue.pendingCount)

        for (i in 0 until 4) {
            inFlight.decrementAndGet()
            assertTrue(queue.completeSuccess(tokens[i], i + 10))
            runCurrent()
        }

        assertEquals(listOf(10, 11, 12, 13), jobs.map { it.await().getOrThrow() })
        assertEquals(1, maxObserved.get())
        assertNull(queue.activeOperationType)
    }

    @Test
    fun t1_f10_02_queueSupportsAllSixGattOperationTypes() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        val observedTypes = mutableListOf<GattOperationType>()

        val job = async {
            val mtu = queue.requestMtu { observedTypes.add(queue.activeOperationType!!); true }.getOrThrow()
            queue.discoverServices { observedTypes.add(queue.activeOperationType!!); true }.getOrThrow()
            queue.writeDescriptor(tag = BleUuids.STATUS_CHAR_UUID) { observedTypes.add(queue.activeOperationType!!); true }.getOrThrow()
            val status = queue.readCharacteristic(tag = BleUuids.STATUS_CHAR_UUID) { observedTypes.add(queue.activeOperationType!!); true }.getOrThrow()
            queue.writeCharacteristic(tag = BleUuids.CONTROL_CHAR_UUID) { observedTypes.add(queue.activeOperationType!!); true }.getOrThrow()
            val rssi = queue.readRemoteRssi { observedTypes.add(queue.activeOperationType!!); true }.getOrThrow()
            Triple(mtu, status.size, rssi)
        }

        runCurrent()
        assertTrue(queue.completeActiveWithStatus(GattOperationType.REQUEST_MTU, 0, 247))
        runCurrent()
        assertTrue(queue.completeActiveWithStatus(GattOperationType.DISCOVER_SERVICES, 0, Unit))
        runCurrent()
        assertTrue(queue.completeActiveWithStatus(GattOperationType.WRITE_DESCRIPTOR, 0, Unit, BleUuids.STATUS_CHAR_UUID))
        runCurrent()
        assertTrue(queue.completeActiveWithStatus(GattOperationType.READ_CHARACTERISTIC, 0, ByteArray(12), BleUuids.STATUS_CHAR_UUID))
        runCurrent()
        assertTrue(queue.completeActiveWithStatus(GattOperationType.WRITE_CHARACTERISTIC, 0, Unit, BleUuids.CONTROL_CHAR_UUID))
        runCurrent()
        assertTrue(queue.completeActiveWithStatus(GattOperationType.READ_REMOTE_RSSI, 0, -58))

        assertEquals(Triple(247, 12, -58), job.await())
        assertEquals(
            listOf(
                GattOperationType.REQUEST_MTU,
                GattOperationType.DISCOVER_SERVICES,
                GattOperationType.WRITE_DESCRIPTOR,
                GattOperationType.READ_CHARACTERISTIC,
                GattOperationType.WRITE_CHARACTERISTIC,
                GattOperationType.READ_REMOTE_RSSI,
            ),
            observedTypes,
        )
    }

    @Test
    fun t1_f10_03_queueMapsNonZeroGattStatusToFailure() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        val writeJob = async {
            queue.writeCharacteristic(tag = BleUuids.CONTROL_CHAR_UUID) { true }
        }
        runCurrent()
        assertTrue(
            queue.completeActiveWithStatus(
                type = GattOperationType.WRITE_CHARACTERISTIC,
                status = 133,
                value = Unit,
                tag = BleUuids.CONTROL_CHAR_UUID,
            )
        )
        val ex = writeJob.await().exceptionOrNull()
        assertTrue(ex is GattOperationFailedException)
        assertEquals(133, (ex as GattOperationFailedException).status)
    }

    @Test
    fun t1_f10_04_queueTimeoutsFailActiveOpAndAdvanceNextOp() = runTest {
        val queue = GattOperationQueue(defaultTimeoutMs = 1_000L, fallbackDispatcher = StandardTestDispatcher(testScheduler))
        var secondToken = -1L
        val first = async { queue.requestMtu { true } }
        val second = async {
            queue.discoverServices { token ->
                secondToken = token
                true
            }
        }
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertTrue(first.await().exceptionOrNull() is GattOperationTimeoutException)
        assertEquals(GattOperationType.DISCOVER_SERVICES, queue.activeOperationType)
        assertTrue(queue.completeSuccess(secondToken, Unit))
        assertTrue(second.await().isSuccess)
    }

    @Test
    fun t1_f10_05_queueCancelAllFailsPendingOpsOnDisconnectAndRemainsReusable() = runTest {
        val queue = GattOperationQueue(fallbackDispatcher = StandardTestDispatcher(testScheduler))
        val j1 = async { queue.readCharacteristic { true } }
        val j2 = async { queue.writeCharacteristic { true } }
        runCurrent()

        queue.cancelAll(GattDisconnectedException("link dropped"))
        runCurrent()

        assertTrue(j1.await().exceptionOrNull() is GattDisconnectedException)
        assertTrue(j2.await().exceptionOrNull() is GattDisconnectedException)
        assertNull(queue.activeOperationType)
        assertEquals(0, queue.pendingCount)

        var freshToken = -1L
        val j3 = async { queue.requestMtu { t -> freshToken = t; true } }
        runCurrent()
        assertTrue(queue.completeSuccess(freshToken, 247))
        assertEquals(247, j3.await().getOrThrow())
    }

    // =========================================================================
    // F11: BLE Discovery, Connection & Auto-Reconnect
    // =========================================================================

    @Test
    fun t1_f11_01_scanLifecycleUpdatesConnectionStateAndDiscoveredDevices() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.startScan()
            advanceUntilIdle()
            assertEquals(1, ble.scanStartCount)
            assertEquals(BleConnectionState.Scanning, vm.uiState.value.transferState.connectionState)

            ble.setDiscoveredDevices(
                listOf(DiscoveredBleDevice("SmartFrisbee-ESP32", "AA:BB:CC:DD:EE:FF", -58))
            )
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.discoveredDevices.size)
            assertEquals("SmartFrisbee-ESP32", vm.uiState.value.discoveredDevices.single().name)

            vm.stopScan()
            advanceUntilIdle()
            assertEquals(1, ble.scanStopCount)
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
        }
    }

    @Test
    fun t1_f11_02_connectPropagatesDeviceBannerMtuAndRssiToUiState() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            ble.setDiscoveredDevices(
                listOf(DiscoveredBleDevice("SmartFrisbee-ESP32", "11:22:33:44:55:66", -61))
            )
            vm.connectToDevice("11:22:33:44:55:66")
            ble.setMtu(247)
            ble.setRssi(-61)
            advanceUntilIdle()

            val transfer = vm.uiState.value.transferState
            assertTrue(transfer.connectionState is BleConnectionState.Connected)
            assertEquals(247, transfer.mtu)
            assertEquals(-61, transfer.rssi)
            assertEquals(
                "Device: SmartFrisbee-ESP32  (RSSI -61)",
                HomeFormatters.formatDeviceBannerLine(transfer.connectionState, transfer.rssi),
            )
        }
    }

    @Test
    fun t1_f11_03_autoReconnectTogglePropagatesPreferenceToTransportAndConnect() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            assertTrue(vm.uiState.value.transferState.autoReconnectEnabled)
            vm.setAutoReconnect(false)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.autoReconnectEnabled)
            assertFalse(ble.autoReconnectEnabledState)

            vm.connectToDevice("AA:BB:CC:DD:EE:FF")
            advanceUntilIdle()
            assertEquals(listOf("AA:BB:CC:DD:EE:FF" to false), ble.connectRequests)

            vm.setAutoReconnect(true)
            advanceUntilIdle()
            assertEquals(listOf(false, true), ble.autoReconnectHistory)
        }
    }

    @Test
    fun t1_f11_04_unexpectedDisconnectTriggersTransportAutoReconnectWhenEnabled() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice("AA:BB:CC:DD:EE:FF")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)

            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)

            assertTrue(ble.simulateAutoReconnectIfEnabled())
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)
        }
    }

    @Test
    fun t1_f11_05_explicitDisconnectClearsActiveStatusAndStopsReconnect() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice("AA:BB:CC:DD:EE:FF")
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.transferState.currentStatus)

            vm.disconnect()
            advanceUntilIdle()

            assertEquals(1, ble.explicitDisconnectCount)
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertNull(vm.uiState.value.transferState.currentStatus)
        }
    }

    // =========================================================================
    // F12: Disc State Tracking (0..4) & Telemetry Metrics
    // =========================================================================

    @Test
    fun t1_f12_01_statusPacketsTransitionUiThroughAllFiveDiscStates() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()

            val sequence = listOf(
                DiscState.IDLE,
                DiscState.IN_FLIGHT,
                DiscState.STATIC_WAIT,
                DiscState.TRANSFER_READY,
                DiscState.TRANSFERRING,
            )
            for (state in sequence) {
                ble.emitStatus(state, flightId = 3, sampleCount = 10L, staticMs = 2000)
                advanceUntilIdle()
                assertEquals(state, vm.uiState.value.transferState.currentStatus?.state)
            }
        }
    }

    @Test
    fun t1_f12_02_staticWaitFractionTracksElapsedMsAgainstThreshold() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(
            dispatcherRule = mainDispatcherRule,
            tempFolder = tempFolder,
            staticThresholdMs = 4_000,
        ) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()

            val checks = listOf(0 to 0.0f, 1_000 to 0.25f, 2_000 to 0.5f, 4_000 to 1.0f)
            for ((staticMs, expected) in checks) {
                ble.emitStatus(DiscState.STATIC_WAIT, flightId = 5, sampleCount = 20L, staticMs = staticMs)
                advanceUntilIdle()
                assertEquals(expected, vm.uiState.value.transferState.staticWaitProgressFraction, 1e-5f)
            }
        }
    }

    @Test
    fun t1_f12_03_transferProgressTracksReceivedSamplesFractionAndThroughput() = runTest(mainDispatcherRule.dispatcher) {
        var nowMs = 10_000L
        withMainViewModel(
            dispatcherRule = mainDispatcherRule,
            tempFolder = tempFolder,
            clockMs = { nowMs },
        ) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(10)
            ble.connect(ble.deviceAddress, autoConnect = true)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 12, sampleCount = 10L, sampleRateHz = 100)
            advanceUntilIdle()

            nowMs = 10_500L
            ble.emitWireDataChunk(flightId = 12, firstIdx = 0L, samples = samples.subList(0, 5))
            advanceUntilIdle()

            val progress = vm.uiState.value.transferState.transferProgress
            assertNotNull(progress)
            progress!!
            assertEquals(12, progress.flightId)
            assertEquals(5, progress.receivedSamples)
            assertEquals(10, progress.totalSamples)
            assertEquals(0.5f, progress.fraction, 1e-5f)
            assertEquals(500L, progress.elapsedMs)
            assertEquals(320.0, progress.bytesPerSecond, 1e-6)
            assertEquals(0.32, progress.throughputKbPerSec, 1e-6)
        }
    }

    @Test
    fun t1_f12_04_statusFlagsReflectPsramMagAndCalibratedState() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.setMtu(247)
            ble.emitStatus(
                state = DiscState.IDLE,
                flightId = 1,
                sampleCount = 0L,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK,
            )
            advanceUntilIdle()

            val status = vm.uiState.value.transferState.currentStatus!!
            assertTrue(status.flags.psramFull)
            assertTrue(status.flags.magOk)
            assertFalse(status.flags.calibrated)
            assertEquals(
                "MTU: 247 bytes | Mag: OK | Cal: Needed",
                HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, status),
            )
        }
    }

    @Test
    fun t1_f12_05_refreshStatusReadsStatusCharacteristicAndUpdatesState() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            ble.stageFlight(
                flightId = 17,
                sampleRateHz = 100,
                samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3),
            )
            ble.readStatusSupplier = {
                Result.success(
                    SimulatedEsp32Transport.encodeStatusPacket(
                        stateCode = DiscState.STATIC_WAIT.code,
                        flagsRaw = 0x06,
                        flightId = 17,
                        sampleCount = 3L,
                        sampleRateHz = 100,
                        staticMs = 2_000,
                    )
                )
            }
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()

            vm.refreshStatus()
            advanceUntilIdle()

            val status = vm.uiState.value.transferState.currentStatus
            assertNotNull(status)
            assertEquals(DiscState.STATIC_WAIT, status?.state)
            assertEquals(17, status?.flightId)
            assertEquals(2_000, status?.staticMs)
        }
    }

    // =========================================================================
    // F13: Static-Gated Auto-Sync & Manual Sync
    // =========================================================================

    @Test
    fun t1_f13_01_autoSyncTriggersStartTransferZeroOnTransferReadyWithSamples() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { _, ble, _, _ ->
            ble.connect(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 4, sampleCount = 7L, sampleRateHz = 100)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t1_f13_02_autoSyncSuppressedDuringIdleInFlightStaticWaitAndZeroSamples() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { _, ble, _, _ ->
            ble.connect(ble.deviceAddress)
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 10L)
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 2, sampleCount = 10L)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 2, sampleCount = 10L, staticMs = 3_900)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 0L)
            advanceUntilIdle()

            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    @Test
    fun t1_f13_03_autoSyncDisabledWaitsForManualSyncNow() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 8, sampleCount = 5L)
            advanceUntilIdle()

            assertTrue(ble.writtenControlPayloads.isEmpty())
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            vm.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t1_f13_04_reEnablingAutoSyncWhileTransferReadyStartsPendingTransfer() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 9, sampleCount = 4L)
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.setAutoSync(true)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t1_f13_05_manualSyncRejectedWithErrorOutsideTransferReady() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.syncNow()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.transferState.lastError)
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.clearTransferError()
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 10, sampleCount = 5L, staticMs = 1_500)
            advanceUntilIdle()

            vm.syncNow()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.transferState.lastError)
            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    // =========================================================================
    // F14: Interruption & next_missing_idx Resume
    // =========================================================================

    @Test
    fun t1_f14_01_bleDisconnectMidTransferPreservesPartialAndResumesAtNextMissingIdx() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(10)
            ble.stageFlight(flightId = 15, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true
            ble.chunkSizeSamples = 2
            ble.disconnectAfterSamplesInCurrentStream = 4

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 15, sampleCount = 10L)
            advanceUntilIdle()

            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals(4, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            // Reconnect and become TRANSFER_READY -> resumes from index 4 and completes
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 15, sampleCount = 10L)
            advanceUntilIdle()

            assertEquals(listOf(0L, 4L), ble.startTransferIndices())
            assertEquals(listOf(15), ble.ackedFlightIds())
            assertEquals(1, vm.uiState.value.flights.size)
        }
    }

    @Test
    fun t1_f14_02_throwInterruptionPreservesPartialAndResumesSameFlightId() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 21, sampleCount = 6L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 21, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 21, sampleCount = 6L)
            advanceUntilIdle()

            assertEquals(3, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 21, sampleCount = 6L)
            advanceUntilIdle()
            assertEquals(listOf(0L, 3L), ble.startTransferIndices())
        }
    }

    @Test
    fun t1_f14_03_throwInterruptionWithNewFlightIdDiscardsOldPartialBuffer() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 10, sampleCount = 6L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 10, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            assertEquals(3, vm.uiState.value.transferState.partialBufferedCount)

            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 11, sampleCount = 4L)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.transferState.partialBufferedCount)

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 4L)
            advanceUntilIdle()
            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t1_f14_04_pauseTransferSendsPauseOpcodeAndResumesFromNextMissingIdx() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 25, sampleCount = 6L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 25, firstIdx = 0L, samples = samples.subList(0, 2))
            advanceUntilIdle()

            vm.pauseTransfer()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.autoSyncEnabled)
            assertTrue(ble.decodedCommands.any { it is DecodedControlPayload.PauseTransfer })
            assertEquals(2, vm.uiState.value.transferState.partialBufferedCount)

            // ESP32 sends TRANSFER_READY after pause -> should NOT auto-sync, waits for syncNow()
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 25, sampleCount = 6L)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            vm.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L, 2L), ble.startTransferIndices())
        }
    }

    @Test
    fun t1_f14_05_duplicateChunksAreIdempotentAndOutOfOrderChunksResumeAtFirstGap() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 31, sampleCount = 6L)
            advanceUntilIdle()

            // Receive 0..1, duplicate 0..1, and out-of-order 4..5
            ble.emitWireDataChunk(flightId = 31, firstIdx = 0L, samples = samples.subList(0, 2))
            ble.emitWireDataChunk(flightId = 31, firstIdx = 0L, samples = samples.subList(0, 2))
            ble.emitWireDataChunk(flightId = 31, firstIdx = 4L, samples = samples.subList(4, 6))
            advanceUntilIdle()
            assertEquals(4, vm.uiState.value.transferState.partialBufferedCount)

            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 31, sampleCount = 6L)
            advanceUntilIdle()

            assertEquals(listOf(0L, 2L), ble.startTransferIndices())
        }
    }

    // =========================================================================
    // F15: Verified Commit & ACK_FLIGHT Gating
    // =========================================================================

    @Test
    fun t1_f15_01_ackFlightSentOnlyAfterAllSamplesReceivedAndPersisted() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 40, sampleCount = 4L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 40, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            assertTrue(ble.ackedFlightIds().isEmpty())
            assertTrue(repo.flights.value.isEmpty())

            ble.emitWireDataChunk(flightId = 40, firstIdx = 3L, samples = samples.subList(3, 4))
            advanceUntilIdle()
            assertEquals(listOf(40), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
            assertEquals(40, vm.uiState.value.transferState.lastSavedFlightMeta?.flightId)
        }
    }

    @Test
    fun t1_f15_02_ackFlightNotSentWhenRepositorySaveFails() = runTest(mainDispatcherRule.dispatcher) {
        val delegate = mainDispatcherRule.createRepository(tempFolder)
        val failingRepo = object : FlightRepository by delegate {
            override suspend fun saveFlight(
                flightId: Int,
                sampleRateHz: Int,
                samples: List<TelemetrySample>,
            ): Result<SavedFlightMeta> = Result.failure(IOException("Disk full"))
        }

        withMainViewModel(
            dispatcherRule = mainDispatcherRule,
            tempFolder = tempFolder,
            repo = failingRepo,
        ) { vm, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 41, sampleCount = 3L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 41, firstIdx = 0L, samples = samples)
            advanceUntilIdle()

            assertTrue(ble.ackedFlightIds().isEmpty())
            assertNotNull(vm.uiState.value.transferState.lastError)
            assertEquals(3, vm.uiState.value.transferState.partialBufferedCount)
            assertNotNull(delegate.loadPartialBuffer())
        }
    }

    @Test
    fun t1_f15_03_ackFlightClearsPartialBufferAndNotifiesPeripheralToIdle() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(7)
            ble.stageFlight(flightId = 42, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 42, sampleCount = 7L)
            advanceUntilIdle()

            assertEquals(listOf(42), ble.ackedFlightIds())
            assertNull(ble.stagedFlight)
            assertNull(repo.loadPartialBuffer())
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            assertEquals(0L, vm.uiState.value.transferState.currentStatus?.sampleCount)
        }
    }

    @Test
    fun t1_f15_04_ackWriteFailureStillPreservesLocalSavedFlight() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, repo, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3)
            ble.failWriteControlWith = { payload ->
                if (payload.isNotEmpty() && payload[0] == BleUuids.OPCODE_ACK_FLIGHT) {
                    IOException("GATT write failed")
                } else {
                    null
                }
            }

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 43, sampleCount = 3L)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 43, firstIdx = 0L, samples = samples)
            advanceUntilIdle()

            assertEquals(1, repo.flights.value.size)
            assertEquals(43, vm.uiState.value.transferState.lastSavedFlightMeta?.flightId)
            assertTrue(vm.uiState.value.transferState.lastError?.contains("ACK_FLIGHT") == true)
            assertNull(repo.loadPartialBuffer())
        }
    }

    @Test
    fun t1_f15_05_duplicateTrailingTransferReadyAfterAckDoesNotRedownload() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { _, ble, _, _ ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(2)
            ble.connect(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 2L)
            advanceUntilIdle()
            ble.emitWireDataChunk(flightId = 44, firstIdx = 0L, samples = samples)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(listOf(44), ble.ackedFlightIds())

            // Trailing TRANSFER_READY with same flightId before IDLE must not trigger a re-download
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 2L)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            // IDLE resets guard
            ble.emitStatus(DiscState.IDLE, flightId = 44, sampleCount = 0L)
            advanceUntilIdle()
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 2L)
            advanceUntilIdle()
            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
        }
    }

    // =========================================================================
    // F16: Static-Only Control Gating (CALIBRATE / ZERO_YAW_VEL)
    // =========================================================================

    @Test
    fun t1_f16_01_calibrateAndZeroYawVelAllowedInIdle() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()

            assertEquals(
                listOf(DecodedControlPayload.Calibrate, DecodedControlPayload.ZeroYawVel),
                ble.decodedCommands,
            )
        }
    }

    @Test
    fun t1_f16_02_calibrateAndZeroYawVelAllowedInTransferReady() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.setAutoSync(false)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 10L)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()

            assertEquals(
                listOf(DecodedControlPayload.Calibrate, DecodedControlPayload.ZeroYawVel),
                ble.decodedCommands,
            )
        }
    }

    @Test
    fun t1_f16_03_controlsBlockedAndRejectedDuringInFlight() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 3, sampleCount = 5L)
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
    fun t1_f16_04_controlsBlockedDuringStaticWaitAndTransferring() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            for (state in listOf(DiscState.STATIC_WAIT, DiscState.TRANSFERRING)) {
                ble.emitStatus(state, flightId = 4, sampleCount = 5L, staticMs = 2_000)
                advanceUntilIdle()
                assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
                vm.calibrateImu()
                vm.zeroYawVel()
                advanceUntilIdle()
            }
            assertTrue(ble.writtenControlPayloads.isEmpty())
        }
    }

    @Test
    fun t1_f16_05_controlsBlockedWhenDisconnected() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()

            assertTrue(ble.writtenControlPayloads.isEmpty())
            assertNotNull(vm.uiState.value.transferState.lastError)
        }
    }

    // =========================================================================
    // F17: Screen 1 Home Status, Progress & Controls State
    // =========================================================================

    @Test
    fun t1_f17_01_homeScreenDisplaysBlePillAndDeviceBannerAcrossStates() {
        assertEquals("BLE: Disconnected", HomeFormatters.formatBlePillText(BleConnectionState.Disconnected, null))
        assertEquals("BLE: Scanning", HomeFormatters.formatBlePillText(BleConnectionState.Scanning, null))
        assertEquals("BLE: Connecting", HomeFormatters.formatBlePillText(BleConnectionState.Connecting("SmartFrisbee-ESP32"), null))
        assertEquals(
            "BLE: Connected (-58)",
            HomeFormatters.formatBlePillText(BleConnectionState.Connected("SmartFrisbee-ESP32", "AA:BB"), -58),
        )
        assertEquals(
            "Device: SmartFrisbee-ESP32  (RSSI -58)",
            HomeFormatters.formatDeviceBannerLine(BleConnectionState.Connected("SmartFrisbee-ESP32", "AA:BB"), -58),
        )
    }

    @Test
    fun t1_f17_02_homeScreenDisplaysCapabilitiesAndSamplePayloadSummary() {
        val status = DiscStatus(
            state = DiscState.TRANSFER_READY,
            flags = StatusFlags(psramFull = false, magOk = true, calibrated = true),
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 100,
            staticMs = 4000,
        )
        assertEquals("MTU: 247 bytes | Mag: OK | Cal: OK", HomeFormatters.formatCapabilitiesBannerLine(247, status))
        assertEquals("#04", HomeFormatters.formatFlightNumber(status.flightId))
        assertEquals("1,240  (12.4 s @ 100 Hz)", HomeFormatters.formatSamplesWithRate(1240L, 100))
        assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
    }

    @Test
    fun t1_f17_03_homeScreenResolvesDiscBadgeToneAndPulsePerState() {
        fun statusOf(state: DiscState) = DiscStatus(state, StatusFlags(), 1, 10L, 100, 0)

        assertEquals(
            DiscBadgeInfo("DISCONNECTED", DiscBadgeTone.DISCONNECTED, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = false, status = null),
        )
        assertEquals(
            DiscBadgeInfo("IN_FLIGHT", DiscBadgeTone.IN_FLIGHT, shouldPulse = true),
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusOf(DiscState.IN_FLIGHT)),
        )
        assertEquals(
            DiscBadgeInfo("STATIC_WAIT", DiscBadgeTone.STATIC_WAIT, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusOf(DiscState.STATIC_WAIT)),
        )
        assertEquals(
            DiscBadgeInfo("TRANSFER_READY", DiscBadgeTone.TRANSFER_READY, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusOf(DiscState.TRANSFER_READY)),
        )
        assertEquals(
            DiscBadgeInfo("TRANSFERRING", DiscBadgeTone.TRANSFERRING, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusOf(DiscState.TRANSFERRING)),
        )
    }

    @Test
    fun t1_f17_04_homeScreenFormatsStaticWaitAndTransferProgressDetails() {
        assertEquals(
            "3,000 / 4,000 ms (75%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 3_000, fraction = 0.75f, thresholdMs = 4_000),
        )
        val progressLine = HomeFormatters.formatTransferProgressLine(
            com.smartfrisbee.telemetry.model.TransferProgress(
                flightId = 4,
                receivedSamples = 620,
                totalSamples = 1240,
                elapsedMs = 2_000L,
                bytesPerSecond = 9_920.0,
            )
        )
        assertEquals("620 / 1,240 samples  •  2.0 s  •  9.9 KB/s", progressLine)
    }

    @Test
    fun t1_f17_05_homeViewModelReflectsPermissionCheckAndDismissActions() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
            vm.refreshPermissions(granted = false, missingPermissions = listOf(Manifest.permission.BLUETOOTH_SCAN))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.permissionsGranted)
            assertEquals(listOf(Manifest.permission.BLUETOOTH_SCAN), vm.uiState.value.permissionMissingList)

            vm.refreshPermissions(granted = true)
            vm.calibrateImu() // triggers error while disconnected
            advanceUntilIdle()
            assertTrue(vm.uiState.value.permissionsGranted)
            assertNotNull(vm.uiState.value.transferState.lastError)

            vm.clearTransferError()
            advanceUntilIdle()
            assertNull(vm.uiState.value.transferState.lastError)

            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.transferState.statusMessage)
            vm.clearTransferStatusMessage()
            advanceUntilIdle()
            assertNull(vm.uiState.value.transferState.statusMessage)
        }
    }

    // =========================================================================
    // F18: Screen 2 Flight Summary, Plots & Handover Shading
    // =========================================================================

    @Test
    fun t1_f18_01_screen2FormattersRenderTopBarAndSummaryCards() {
        assertEquals("Flight #04 (12.4 s)", FlightDetailFormatter.formatTopBarTitle(4, 12.4))
        assertEquals("21.4 m/s (77.0 km/h)", FlightDetailFormatter.formatPeakSpeed(21.4, 77.04))
        assertEquals("1,320 RPM (7,920 deg/s)", FlightDetailFormatter.formatPeakSpin(1320.0, 7920.0))
        assertEquals("±18.4° / ±9.2°", FlightDetailFormatter.formatMaxRollPitch(18.4, 9.2))
        assertEquals("1,240 samples @ 100 Hz", FlightDetailFormatter.formatSampleMeta(1240, 100))
    }

    @Test
    fun t1_f18_02_fourPlotTabsBuildExpectedSeriesAndUnits() {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }

        val orientation = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ORIENTATION, samples)
        assertEquals(listOf("Roll", "Pitch", "Yaw"), orientation.map { it.label })

        val speed = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPEED, samples, includeVelocityComponents = true)
        assertEquals(listOf("Speed", "Vel X", "Vel Y", "Vel Z"), speed.map { it.label })

        val spinDps = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, samples, SpinPlotUnit.DPS)
        assertEquals(listOf("deg/s", "deg/s"), spinDps.map { it.unit })

        val spinRpm = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, samples, SpinPlotUnit.RPM)
        assertEquals(listOf("RPM", "RPM"), spinRpm.map { it.unit })
        assertEquals(samples[2].magSpinRpm, spinRpm[0].values[2], 1e-6)

        val accel = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ACCEL, samples)
        assertEquals(listOf("Accel X", "Accel Y", "Accel Z"), accel.map { it.label })
    }

    @Test
    fun t1_f18_03_spinPlotDetectsExplicitAndHeuristicMagHandoverIntervals() {
        val times = DoubleArray(6) { it * 0.1 }
        val explicitSamples = List(6) { i ->
            WireSample(
                timestampMs = i * 100L,
                magSpinDps = 2000,
                gyroSpinDps = 2000,
                flags = if (i in 2..4) SampleFlags.BIT_MAG_HANDOVER else 0,
            ).toExpectedTelemetrySample()
        }
        val explicitIntervals = TelemetryChartMath.detectHandoverIntervals(explicitSamples, times)
        assertEquals(1, explicitIntervals.size)
        assertEquals(2..4, explicitIntervals[0].startIdx..explicitIntervals[0].endIdx)

        val heuristicSamples = List(6) { i ->
            WireSample(
                timestampMs = i * 100L,
                magSpinDps = if (i in 1..2) 4500 else 1200,
                gyroSpinDps = if (i in 1..2) 4400 else 1200,
                flags = 0,
            ).toExpectedTelemetrySample()
        }
        val heuristicIntervals = TelemetryChartMath.detectHandoverIntervalsWithFallback(heuristicSamples, times)
        assertEquals(1, heuristicIntervals.size)
        assertEquals(1..2, heuristicIntervals[0].startIdx..heuristicIntervals[0].endIdx)
    }

    @Test
    fun t1_f18_04_plotViewportSupportsZoomPanAndNearestSampleScrub() {
        val domain = TimeDomain(0.0, 10.0, 10.0, isSinglePoint = false)
        val full = TelemetryChartMath.fullViewport(domain)

        val zoomed = TelemetryChartMath.zoomViewport(full, zoomScaleFactor = 2.0, focusFraction = 0.5)
        assertTrue(zoomed.isZoomed)
        assertEquals(2.5, zoomed.startSec, 1e-9)
        assertEquals(7.5, zoomed.endSec, 1e-9)

        val panned = TelemetryChartMath.panViewport(zoomed, deltaXFraction = -0.2)
        assertEquals(3.5, panned.startSec, 1e-9)
        assertEquals(8.5, panned.endSec, 1e-9)

        val pinched = TelemetryChartMath.pinchAndPanViewport(
            viewport = full,
            prevCentroidX = 500f,
            currCentroidX = 500f,
            prevSpan = 100f,
            currSpan = 200f,
            plotLeftPx = 0f,
            plotWidthPx = 1000f,
        )
        assertEquals(5.0, pinched.visibleSpanSec, 1e-6)

        val times = DoubleArray(101) { it * 0.1 }
        assertEquals(35, TelemetryChartMath.findNearestSampleIndex(times, 3.52))
    }

    @Test
    fun t1_f18_05_plotDecimationPreservesExtremaAcrossLargeFlight() {
        val n = 1000
        val times = DoubleArray(n) { it * 0.01 }
        val values = DoubleArray(n) { 5.0 }
        values[333] = 24.8
        values[334] = -7.6

        val decimated = TelemetryChartMath.decimateMinMax(times, values, 0 until n, maxBuckets = 80)
        assertTrue(decimated.size <= 160)
        assertTrue(decimated.any { it.sampleIndex == 333 && it.yValue == 24.8 })
        assertTrue(decimated.any { it.sampleIndex == 334 && it.yValue == -7.6 })
        for (i in 1 until decimated.size) {
            assertTrue(decimated[i].sampleIndex > decimated[i - 1].sampleIndex)
        }
    }

    // =========================================================================
    // F19: Flights History Tab, Delete Isolation & Navigation
    // =========================================================================

    @Test
    fun t1_f19_01_completedTransferPopulatesFlightsListNewestFirstAndTriggersNewlySaved() = runTest(mainDispatcherRule.dispatcher) {
        var epochMs = 1_700_000_000_000L
        val repo = mainDispatcherRule.createRepository(tempFolder, clockEpochMs = { epochMs })

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, ble, _, _ ->
            ble.autoRespondToCommands = true
            vm.connectToDevice(ble.deviceAddress)

            ble.stageFlight(flightId = 1, sampleRateHz = 100, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3))
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 1, sampleCount = 3L)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.newlySavedFlight?.flightId)
            vm.consumeNewlySavedFlight()
            advanceUntilIdle()
            assertNull(vm.uiState.value.newlySavedFlight)

            epochMs += 60_000L
            ble.stageFlight(flightId = 2, sampleRateHz = 100, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4))
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 4L)
            advanceUntilIdle()

            assertEquals(listOf(2, 1), vm.uiState.value.flights.map { it.flightId })
            assertEquals(2, vm.uiState.value.newlySavedFlight?.flightId)
        }
    }

    @Test
    fun t1_f19_02_selectFlightLoadsSamplesAndClearsSelectionCleanly() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(flightId = 6, sampleRateHz = 100, samples = samples).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, _ ->
            vm.selectFlight(meta.id)
            advanceUntilIdle()
            assertEquals(meta.id, vm.uiState.value.selectedFlight?.meta?.id)
            assertEquals(samples, vm.uiState.value.selectedFlight?.samples)

            vm.clearSelectedFlight()
            advanceUntilIdle()
            assertNull(vm.uiState.value.selectedFlight)
            assertNull(vm.uiState.value.selectedFlightError)
        }
    }

    @Test
    fun t1_f19_03_deleteSelectedFlightClearsDetailExportAndNewlySavedRefs() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, ble, _, _ ->
            ble.autoRespondToCommands = true
            ble.stageFlight(flightId = 11, sampleRateHz = 100, samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3))
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 3L)
            advanceUntilIdle()

            val id = vm.uiState.value.flights.single().id
            vm.selectFlight(id)
            vm.selectExportFlight(id)
            advanceUntilIdle()
            assertEquals(id, vm.uiState.value.selectedFlight?.meta?.id)
            assertEquals(id, vm.uiState.value.exportSelectedFlightId)
            assertEquals(id, vm.uiState.value.newlySavedFlight?.id)

            vm.deleteFlight(id)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.flights.isEmpty())
            assertNull(vm.uiState.value.selectedFlight)
            assertNull(vm.uiState.value.exportSelectedFlightId)
            assertNull(vm.uiState.value.newlySavedFlight)
            assertEquals("Deleted flight", vm.uiState.value.flightActionMessage)
        }
    }

    @Test
    fun t1_f19_04_deleteUnselectedFlightPreservesCurrentSelectedFlight() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samplesA = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
        val samplesB = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }
        val metaA = repo.saveFlight(flightId = 1, sampleRateHz = 100, samples = samplesA).getOrThrow()
        val metaB = repo.saveFlight(flightId = 2, sampleRateHz = 100, samples = samplesB).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, _ ->
            vm.selectFlight(metaA.id)
            vm.selectExportFlight(metaA.id)
            advanceUntilIdle()

            vm.deleteFlight(metaB.id)
            advanceUntilIdle()

            assertEquals(listOf(metaA.id), vm.uiState.value.flights.map { it.id })
            assertEquals(metaA.id, vm.uiState.value.selectedFlight?.meta?.id)
            assertEquals(metaA.id, vm.uiState.value.exportSelectedFlightId)
        }
    }

    @Test
    fun t1_f19_05_routesAndBottomNavTabsCoverHomeFlightsExportAndDetail() {
        assertEquals(listOf("Home", "Flights", "Export"), BottomNavTab.entries.map { it.label })
        assertEquals(listOf(AppRoutes.HOME, AppRoutes.FLIGHTS, AppRoutes.EXPORT), BottomNavTab.entries.map { it.route })
        assertEquals("flight/{id}", AppRoutes.FLIGHT_DETAIL)
    }

    // =========================================================================
    // F20: Export Tab & End-to-End Flow Wiring
    // =========================================================================

    @Test
    fun t1_f20_01_endToEndWireTransferToDownloadsExportProducesExact15ColCsv() = runTest(mainDispatcherRule.dispatcher) {
        val wireSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(14, sampleRateHz = 100)
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, csv ->
            ble.autoRespondToCommands = true
            ble.stageFlight(flightId = 4, sampleRateHz = 100, samples = wireSamples)

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 4, sampleCount = 14L, sampleRateHz = 100)
            advanceUntilIdle()

            assertEquals(listOf(4), ble.ackedFlightIds())
            val savedId = vm.uiState.value.flights.single().id

            vm.exportCsvToDownloadsById(savedId)
            advanceUntilIdle()

            assertEquals(1, csv.downloadsExports.size)
            val exported = csv.downloadsExports.single()
            val lines = exported.csvContent.trimEnd('\n').split('\n')
            assertEquals(15, lines.size)
            assertEquals(CsvFormatter.CSV_HEADER, lines[0])

            val expectedSample0 = wireSamples[0].toExpectedTelemetrySample()
            assertEquals(CsvFormatter.formatRow(expectedSample0), lines[1])
            assertFalse(vm.uiState.value.isExportError)
            assertEquals("Downloads", vm.uiState.value.lastExportResult?.destinationLabel)
        }
    }

    @Test
    fun t1_f20_02_endToEndWireTransferToShareSheetProducesExact15ColCsv() = runTest(mainDispatcherRule.dispatcher) {
        val wireSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(9, sampleRateHz = 100)
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, csv ->
            ble.autoRespondToCommands = true
            ble.stageFlight(flightId = 7, sampleRateHz = 100, samples = wireSamples)

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 9L, sampleRateHz = 100)
            advanceUntilIdle()

            val savedId = vm.uiState.value.flights.single().id
            vm.shareCsvById(savedId)
            advanceUntilIdle()

            assertEquals(1, csv.shareExports.size)
            val shared = csv.shareExports.single()
            assertTrue(shared.fileName.startsWith("smart_frisbee_flight_07_"))
            assertTrue(shared.fileName.endsWith(".csv"))
            assertEquals(10, shared.csvContent.trimEnd('\n').split('\n').size)
            assertEquals("Share Sheet", vm.uiState.value.lastExportResult?.destinationLabel)
        }
    }

    @Test
    fun t1_f20_03_exportTabSelectionTracksExportingAndResultState() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val m1 = repo.saveFlight(1, 100, SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }).getOrThrow()
        val m2 = repo.saveFlight(2, 100, SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
            vm.selectExportFlight(m2.id)
            advanceUntilIdle()
            assertEquals(m2.id, vm.uiState.value.exportSelectedFlightId)

            vm.exportCsvToDownloadsById(m2.id)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isExporting)
            assertNull(vm.uiState.value.exportingFlightId)
            assertEquals(m2.id, csv.downloadsExports.single().flight.meta.id)
            assertTrue(vm.uiState.value.exportStatusMessage?.contains("Downloads") == true)
            assertTrue(vm.uiState.value.flights.any { it.id == m1.id })
        }
    }

    @Test
    fun t1_f20_04_exportFailureSurfacesErrorAndClearExportStatusResetsIt() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val meta = repo.saveFlight(5, 100, SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
            csv.nextDownloadError = IOException("Permission denied")
            vm.exportCsvToDownloadsById(meta.id)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError?.contains("Permission denied") == true)
            assertNull(vm.uiState.value.lastExportResult)

            vm.clearExportStatusMessage()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isExportError)
            assertNull(vm.uiState.value.exportError)
            assertNull(vm.uiState.value.exportStatusMessage)
        }
    }

    @Test
    fun t1_f20_05_exportFromScreen2SelectedFlightObjectSucceedsAndMatchesRepoData() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(8, 100, samples).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
            vm.selectFlight(meta.id)
            advanceUntilIdle()
            val selected = vm.uiState.value.selectedFlight!!

            vm.exportCsvToDownloads(selected)
            vm.shareCsv(selected)
            advanceUntilIdle()

            assertEquals(1, csv.downloadsExports.size)
            assertEquals(1, csv.shareExports.size)
            assertEquals(CsvFormatter.formatCsv(samples), csv.downloadsExports.single().csvContent)
            assertEquals(CsvFormatter.formatCsv(samples), csv.shareExports.single().csvContent)
        }
    }
}
