package com.example.smartplantcare

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.data.TreatmentPlan
import com.example.smartplantcare.iot.*
import com.example.smartplantcare.ui.theme.screens.homescreen.HomeScreen
import com.example.smartplantcare.ui.theme.screens.homescreen.MyPlantsDashboardScreen
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise real Compose measurement with a linked offline box, including large text.
 * All action callbacks are inert; the fixture never provisions or controls a device.
 */
@RunWith(AndroidJUnit4::class)
class BotanicalScreensRenderTest {
    @Test
    fun linkedOfflineScreensRenderAtNormalAndLargeText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val now = System.currentTimeMillis()
        val fixture = MyPlantsUiState(
            step = MyPlantsStep.LIVE_DASHBOARD,
            isLoadingInitialDevices = false,
            activeDeviceId = "design-fixture",
            liveSnapshot = LiveDeviceSnapshot(
                deviceId = "design-fixture",
                status = DeviceStatus(lastSeenAt = now - 11 * 60 * 60 * 1000L),
                config = DeviceConfig(mode = "OUTDOOR", autoIrrigationEnabled = true),
                isFromLocalCache = true
            )
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (large in listOf(false, true)) {
                for (home in listOf(true, false)) {
                    scenario.onActivity { activity ->
                        activity.setContent {
                            val density = LocalDensity.current.density
                            val config = android.content.res.Configuration(LocalConfiguration.current)
                            if (large) config.screenWidthDp = 360
                            CompositionLocalProvider(
                                LocalDensity provides Density(density, if (large) 1.5f else 1f),
                                LocalConfiguration provides config
                            ) {
                                MaterialTheme { key(home, large) {
                                    Box(Modifier.widthIn(max = if (large) 360.dp else 600.dp).fillMaxSize()) {
                                        if (home) HomeScreen(
                                            userName = "Edmark Basaya", userEmail = "",
                                            myPlantsUiState = fixture,
                                            plans = listOf(TreatmentPlan(id = "fixture", plantName = "Eggplant", className = "Eggplant_Leaf_Spot"))
                                        ) else MyPlantsDashboardScreen(
                                            uiState = fixture,
                                            onSelectDevice = {}, onAddAnotherDevice = {}, onOpenSubPage = {},
                                            onSwitchMode = {}, onSwitchAutoIrrigation = {}, onSelectPulseSec = { _, _ -> },
                                            onManualWater = {}, onEmergencyStop = {}, onClearEmergency = {}, onMuteBuzzer = {}
                                        )
                                    }
                                } }
                            }
                        }
                    }
                    instrumentation.waitForIdleSync()
                    Thread.sleep(1500)
                    instrumentation.waitForIdleSync()
                    val bitmap = instrumentation.uiAutomation.takeScreenshot()
                    assertNotNull("The screen must render without a measurement crash", bitmap)
                    val name = (if (home) "home" else "plants") + (if (large) "-large" else "")
                    val output = File(instrumentation.targetContext.getExternalFilesDir(null), "$name-reference.png")
                    output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                    // Force the lazy list to compose the care/tools and reservoir/history cards too.
                    repeat(2) {
                        android.os.ParcelFileDescriptor.AutoCloseInputStream(
                            instrumentation.uiAutomation.executeShellCommand("input swipe 500 1800 500 500 350")
                        ).use { it.readBytes() }
                        Thread.sleep(700)
                    }
                    instrumentation.waitForIdleSync()
                    val bottom = instrumentation.uiAutomation.takeScreenshot()
                    assertNotNull(bottom)
                    File(output.parentFile, "$name-bottom-reference.png").outputStream().use {
                        bottom.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bottom.recycle()
                }
            }
        }
    }
}
