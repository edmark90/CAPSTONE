package com.example.smartplantcare

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.iot.*
import com.example.smartplantcare.ui.theme.screens.homescreen.ReservoirWeatherCards
import com.example.smartplantcare.ui.theme.screens.homescreen.BotanicalClimateMetrics
import com.example.smartplantcare.ui.theme.screens.homescreen.SharedBoxWelcomeDialog
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run locally on an emulator with networking disabled; no real account or ESP32 required. */
@RunWith(AndroidJUnit4::class)
class SensorWelcomeLayoutInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    // A text paragraph retains its maximum constraint even when the Text node
    // shrinks to intrinsic width. Inspect painted lines, not paragraph width.
    private fun TextLayoutResult.isClipped(): Boolean = didOverflowHeight ||
        (0 until lineCount).any {
            isLineEllipsized(it) || getLineRight(it) > size.width + 1f || getLineLeft(it) < -1f
        }

    @Test
    fun liveMissingAndWetReadingsFitCompactAndLargeTextLayouts() {
        val now = IotDomainLogic.estimatedServerNowMs()
        val normal = LiveDeviceSnapshot("layout-fixture",
            meta = DeviceMeta(locationName = "A long garden location with several district names"),
            status = DeviceStatus(online = true, reservoirSysState = "NORMAL"),
            telemetry = DeviceTelemetry(reservoirPct = 73f, reservoirValid = true, rainValid = true),
            weather = DeviceWeather(valid = true, rainProbabilityPct = 85, fetchedAt = now - 60_000,
                validUntil = now + 60_000))
        val missing = normal.copy(telemetry = normal.telemetry.copy(reservoirPct = null, reservoirValid = false, rainValid = false),
            weather = normal.weather.copy(valid = false, rainProbabilityPct = -1))
        val wet = normal.copy(status = normal.status.copy(rainSuspensionActive = true, rainRecoveryRemainingSec = 299),
            telemetry = normal.telemetry.copy(rainRawWet = true, rainWetConfirmed = true))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for ((width, scale) in listOf(320 to 1f, 380 to 1f, 320 to 1.6f)) {
                for ((index, fixture) in listOf(normal, missing, wet).withIndex()) {
                    scenario.onActivity { activity -> activity.setContent {
                        val density = LocalDensity.current.density
                        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                            MaterialTheme {
                                Box(Modifier.width(width.dp).fillMaxSize()) {
                                    Column(Modifier.verticalScroll(rememberScrollState())) {
                                        ReservoirWeatherCards(fixture, true, false, false, {}, nowMs = now)
                                    }
                                }
                            }
                        }
                    } }
                    compose.waitForIdle()
                    for (text in listOf("Water Tank", "Rain Guard", "Rain sensor", "73%", "85%", "Dry", "Wet", "--", "Unavailable", "Irrigation suspended")) {
                        val nodes = compose.onAllNodesWithText(text, useUnmergedTree = true)
                        repeat(nodes.fetchSemanticsNodes().size) { n ->
                            val results = mutableListOf<TextLayoutResult>()
                            nodes[n].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                            assertTrue("$text is clipped at ${width}dp / scale $scale: ${results.map { "size=${it.size}, width=${it.didOverflowWidth}, height=${it.didOverflowHeight}, lines=${it.lineCount}, paragraph=${it.multiParagraph.width} x ${it.multiParagraph.height}, right=${it.getLineRight(0)}" }}", results.none { it.isClipped() })
                        }
                    }
                    if (index == 0 && scale == 1f || index == 2 && scale > 1f) {
                        val instrumentation = InstrumentationRegistry.getInstrumentation()
                        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
                        val output = File(instrumentation.targetContext.getExternalFilesDir(null), "sensors-${width}-${scale}.png")
                        output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    @Test
    fun climateLabelsAndValuesReflowWithoutClipping() {
        val readings = DeviceTelemetry(dhtValid = true, temperatureC = -9.5f, humidityPct = 100f,
            lightValid = true, lightBrightnessPct = 100f, reservoirValid = true, reservoirPct = 100f)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for ((width, scale) in listOf(280 to 1f, 320 to 1.6f, 320 to 2f, 600 to 1f)) {
                for (online in listOf(true, false)) {
                    scenario.onActivity { activity -> activity.setContent {
                        val density = LocalDensity.current.density
                        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                            MaterialTheme {
                                Box(Modifier.width(width.dp).verticalScroll(rememberScrollState())) {
                                    BotanicalClimateMetrics(readings, online)
                                }
                            }
                        }
                    } }
                    compose.waitForIdle()
                    for (text in listOf("Temperature", "Humidity", "Light", "Water",
                        if (online) "-9.5 °C" else "-- °C", if (online) "100%" else "--")) {
                        val nodes = compose.onAllNodesWithText(text, useUnmergedTree = true)
                        assertTrue("Missing $text", nodes.fetchSemanticsNodes().isNotEmpty())
                        repeat(nodes.fetchSemanticsNodes().size) { n ->
                            val layouts = mutableListOf<TextLayoutResult>()
                            nodes[n].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                            assertTrue("Clipped $text at $width / $scale: ${layouts.map { "size=${it.size}, width=${it.didOverflowWidth}, height=${it.didOverflowHeight}, lines=${it.lineCount}, paragraph=${it.multiParagraph.width} x ${it.multiParagraph.height}, right=${it.getLineRight(0)}" }}", layouts.none { it.isClipped() })
                        }
                    }
                    if (online && (width == 280 || width == 320 && scale == 2f)) {
                        val instrumentation = InstrumentationRegistry.getInstrumentation()
                        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
                        File(instrumentation.targetContext.getExternalFilesDir(null), "climate-$width-$scale.png").outputStream().use {
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    @Test
    fun welcomeShowsOwnerNameAndInitialWhenPhotoIsMissingOrUnavailable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (photo in listOf("", "https://127.0.0.1:1/missing-photo.jpg")) {
                scenario.onActivity { activity -> activity.setContent {
                    val density = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density, 1.4f)) {
                        var show by remember(photo) { mutableStateOf(true) }
                        MaterialTheme {
                            if (show) SharedBoxWelcomeDialog(SharedBoxWelcome("box", boxName = "Shared Garden",
                                ownerName = "Elena Reyes", ownerEmail = "elena@example.com", ownerPhotoUrl = photo),
                                onDismiss = { show = false })
                        }
                    }
                } }
                compose.waitForIdle()
                compose.onNodeWithText("Welcome from Elena Reyes!").assertExists()
                compose.onNodeWithText("Elena Reyes").assertExists()
                compose.onNodeWithText("E").assertExists()
                compose.onNodeWithText("elena@example.com").assertExists()
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
                File(instrumentation.targetContext.getExternalFilesDir(null), "owner-welcome.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
                compose.onNodeWithText("Open plant box").performClick()
                compose.onNodeWithText("Welcome from Elena Reyes!").assertDoesNotExist()
            }
        }
    }
}
