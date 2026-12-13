package com.example.smartplantcare

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.smartplantcare.iot.DeviceConfig
import com.example.smartplantcare.iot.DeviceStatus
import com.example.smartplantcare.iot.DeviceTelemetry
import com.example.smartplantcare.iot.DeviceWeather
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import com.example.smartplantcare.iot.IotDomainLogic
import com.example.smartplantcare.ui.theme.AppTheme
import com.example.smartplantcare.ui.theme.SmartPlantCareAppTheme
import com.example.smartplantcare.ui.theme.SmartPlantCareTheme
import com.example.smartplantcare.ui.theme.screens.homescreen.ProCropZoneCard
import com.example.smartplantcare.ui.theme.screens.homescreen.RainGuardCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MyPlantsDashboardInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun cropCardsFitNarrowAndLargeTextAndKeepManualControls() {
        val appearance = mutableStateOf(AppTheme.DEFAULT)
        val dark = mutableStateOf(false)
        val fontScale = mutableStateOf(1f)
        val panelWidth = mutableStateOf(360.dp)
        val selectedSeconds = mutableStateOf(4)
        val watering = mutableStateOf(false)
        val soakEndsAt = mutableStateOf<Long?>(null)
        var stopCount = 0
        val crops = DeviceTelemetry().zones
        val config = DeviceConfig()
        compose.setContent {
            val cropsContent: @Composable () -> Unit = {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.value)) {
                    Column(Modifier.width(panelWidth.value).verticalScroll(rememberScrollState())) {
                        crops.forEachIndexed { index, crop ->
                            ProCropZoneCard(
                                zone = crop.copy(valid = index != 1, pct = 0f.takeIf { index == 0 }, needsWater = index == 0),
                                cropConfig = config.cropConfig(crop.slug),
                                cropPhoto = null,
                                canManagePhoto = false,
                                isPhotoBusy = false,
                                onPhotoClick = {},
                                isDeviceOnline = index != 2,
                                isAutoIrrigation = false,
                                isWateringThisZone = index == 0 && watering.value,
                                isSoakingThisZone = index == 0 && soakEndsAt.value != null,
                                soakEndsAtMs = soakEndsAt.value.takeIf { index == 0 },
                                isStartingThisZone = false,
                                selectedPulseSec = if (index == 0) selectedSeconds.value else 4,
                                lockReason = if (index == 2) "Device offline" else null,
                                canControl = true,
                                isBusy = false,
                                onSelectPulseSec = { selectedSeconds.value = it },
                                onWaterClick = { watering.value = true },
                                onStopClick = { stopCount++ }
                            )
                        }
                    }
                }
            }
            if (dark.value) SmartPlantCareTheme(darkTheme = true, content = cropsContent)
            else SmartPlantCareAppTheme(appearance.value, content = cropsContent)
        }

        assertTextFits("0%")
        val regularPlant = compose.onNodeWithText("Tomato").fetchSemanticsNode().boundsInRoot
        val regularReading = compose.onNodeWithText("0%").fetchSemanticsNode().boundsInRoot
        assertTrue(regularReading.left > regularPlant.right)
        compose.onAllNodes(hasText("8s"))[0].performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Water Tomato").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Stop watering now").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, stopCount)
            watering.value = false
            appearance.value = AppTheme.WARM
            fontScale.value = 1.5f
            panelWidth.value = 300.dp
        }
        compose.runOnIdle { soakEndsAt.value = IotDomainLogic.estimatedServerNowMs() + 125_000L }
        assertTextFits("Soaking")
        assertTextFits("0%")
        val countdown = SemanticsMatcher("soaking countdown in minutes and seconds") { node ->
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
                .any { it.text.matches(Regex("[0-3]:[0-5][0-9]")) }
        }
        compose.onNode(countdown, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Water Tomato").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { soakEndsAt.value = null }

        assertTextFits("Tomato")
        val stackedPlant = compose.onNodeWithText("Tomato").fetchSemanticsNode().boundsInRoot
        val stackedReading = compose.onNodeWithText("0%").fetchSemanticsNode().boundsInRoot
        assertTrue(stackedReading.top >= stackedPlant.bottom)
        listOf("Tomato", "Water Tomato", "Chili", "Unavailable", "Eggplant", "Offline", "Water Eggplant")
            .forEach(::assertTextFits)
        compose.onNodeWithText("Water Eggplant").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { dark.value = true }
        listOf("0%", "Eggplant").forEach(::assertTextFits)
    }

    @Test
    fun rainGuardDistinguishesForecastSensorAndProtectionStates() {
        val now = 1_800_000_000_000L
        val fresh = DeviceWeather(valid = true, rainProbabilityPct = 70, fetchedAt = now - 60_000,
            validUntil = now + 60_000)
        val snapshot = mutableStateOf(LiveDeviceSnapshot(deviceId = "test", weather = fresh))
        val phoneOnline = mutableStateOf(true)
        val deviceOnline = mutableStateOf(true)
        val refreshing = mutableStateOf(false)
        var refreshCount = 0
        compose.setContent {
            SmartPlantCareAppTheme(AppTheme.WARM) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                    Box(Modifier.width(300.dp).verticalScroll(rememberScrollState())) {
                        RainGuardCard(
                            snapshot = snapshot.value,
                            isDeviceOnline = deviceOnline.value,
                            isPhoneOnline = phoneOnline.value,
                            isOwner = true,
                            isRefreshing = refreshing.value,
                            nowMs = now,
                            onRefreshWeather = { refreshCount++ },
                            modifier = Modifier.width(300.dp)
                        )
                    }
                }
            }
        }

        listOf("Rain forecast · next 3 hours", "70%", "Rain sensor", "Dry", "Protection active")
            .forEach(::assertTextFits)
        compose.onNodeWithContentDescription("Refresh rain forecast").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, refreshCount)
            snapshot.value = snapshot.value.copy(
                weather = fresh.copy(fetchedAt = now - 3_600_000, validUntil = now),
                status = DeviceStatus(rainSuspensionActive = true, rainRecoveryRemainingSec = 65),
                telemetry = DeviceTelemetry(rainRawWet = true)
            )
        }
        listOf("Forecast outdated", "Wet", "Irrigation suspended", "Dry recovery · 01:05 remaining")
            .forEach(::assertTextFits)
        compose.onNodeWithText("70%").assertDoesNotExist()

        compose.runOnIdle {
            snapshot.value = snapshot.value.copy(
                weather = DeviceWeather(),
                config = DeviceConfig(mode = "INDOOR"),
                status = DeviceStatus(mode = "INDOOR"),
                telemetry = DeviceTelemetry(rainValid = false)
            )
            refreshing.value = true
        }
        listOf("Refreshing forecast", "Unavailable", "Inactive in Indoor mode").forEach(::assertTextFits)
        compose.runOnIdle { refreshing.value = false }
        assertTextFits("Forecast unavailable")
        compose.runOnIdle {
            snapshot.value = snapshot.value.copy(config = DeviceConfig(mode = "OUTDOOR"))
            phoneOnline.value = false
            deviceOnline.value = false
        }
        listOf("Phone offline", "Offline", "Protection status offline").forEach(::assertTextFits)
        compose.onNodeWithContentDescription("Refresh rain forecast").performScrollTo().assertIsNotEnabled()
    }

    private fun assertTextFits(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        node.assertNoOverflow(text)
    }

    private fun SemanticsNodeInteraction.assertNoOverflow(text: String) {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        val layout = results.single()
        // The paragraph can keep its full constraint while the Text node shrinks to painted width.
        val clipped = layout.didOverflowHeight || (0 until layout.lineCount).any { line ->
            layout.isLineEllipsized(line) || layout.getLineRight(line) > layout.size.width + 1f ||
                layout.getLineLeft(line) < -1f
        }
        assertTrue("$text is clipped in ${layout.size}", !clipped)
    }
}
