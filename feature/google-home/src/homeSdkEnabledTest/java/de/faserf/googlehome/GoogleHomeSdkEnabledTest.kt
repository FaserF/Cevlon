// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleHomeSdkEnabledTest {
    private val sampleStructure = GoogleHomeStructure(
        id = "struct-1",
        name = "Home",
        rooms = listOf(
            GoogleHomeRoom(
                id = "room-1",
                name = "Living Room",
                structureId = "struct-1",
                devices = listOf(
                    GoogleHomeDevice(
                        id = "dev-1",
                        name = "Floor Lamp",
                        roomId = "room-1",
                        structureId = "struct-1",
                        type = GoogleHomeDeviceType.LIGHT,
                        traits = listOf(GoogleHomeTrait.OnOff(false), GoogleHomeTrait.Brightness(40)),
                        source = "gms_home_sdk",
                    ),
                ),
            ),
        ),
    )

    @Test
    fun liveBridgeRequiresOauthAndAvailableGateway() = runTest {
        val unavailableGateway = object : GmsHomeClientGateway {
            override val isAvailable: Boolean = false
            override suspend fun fetchSnapshot() = Result.failure<GoogleHomeSnapshot>(IllegalStateException("no sdk"))
            override suspend fun dispatchCommand(command: GoogleHomeCommand) = GoogleHomeCommandResult(false, "no sdk")
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft) = Result.failure<GoogleHomeAutomation>(IllegalStateException("no sdk"))
        }

        val noOauth = LiveHomeClientAdapterBridge(oauthClientId = "", gateway = unavailableGateway)
        assertFalse(noOauth.isAvailable)
        assertTrue(noOauth.fetchSnapshot().isFailure)
        assertFalse(noOauth.dispatchCommand(GoogleHomeCommand("dev-1", "on_off", "turn_on")).success)

        val noSdk = LiveHomeClientAdapterBridge(oauthClientId = "client-123.apps.googleusercontent.com", gateway = unavailableGateway)
        assertFalse(noSdk.isAvailable)
        assertTrue(noSdk.fetchSnapshot().isFailure)
        assertFalse(noSdk.dispatchCommand(GoogleHomeCommand("dev-1", "on_off", "turn_on")).success)
    }

    @Test
    fun liveBridgeDelegatesSnapshotCommandsAndAutomationsToGateway() = runTest {
        val dispatched = mutableListOf<GoogleHomeCommand>()
        val createdDrafts = mutableListOf<GoogleHomeAutomationDraft>()
        val fakeGateway = object : GmsHomeClientGateway {
            override val isAvailable: Boolean = true
            override suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot> = Result.success(
                GoogleHomeSnapshot(structures = listOf(sampleStructure), sourceDeviceId = "gms-home-sdk"),
            )
            override suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
                dispatched += command
                return GoogleHomeCommandResult(true, "Executed via GMS HomeClient", command.deviceId, command.requestId)
            }
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
                createdDrafts += draft
                return Result.success(
                    GoogleHomeAutomation(
                        id = "gms-auto-1",
                        name = draft.name,
                        structureId = "struct-1",
                        enabled = true,
                        trigger = draft.trigger,
                        actions = draft.actions,
                    ),
                )
            }
        }

        val bridge = LiveHomeClientAdapterBridge(
            oauthClientId = "client-123.apps.googleusercontent.com",
            gateway = fakeGateway,
        )
        assertTrue(bridge.isAvailable)
        assertTrue(GoogleHomeSdkDriverFactory.IS_SDK_ENABLED)

        val driver = AndroidGoogleHomeSdkDriver(context = null, oauthClientId = "client-123.apps.googleusercontent.com", sdkAdapter = bridge)
        assertTrue(driver.capabilities.value.nativeSdkAvailable)
        assertEquals("gms_home_sdk", driver.capabilities.value.driverKind)

        val snapRes = driver.refresh()
        assertTrue(snapRes.isSuccess)
        assertEquals(1, driver.structuresFlow.value.first().allDevices().size)

        val cmd = GoogleHomeCommand("dev-1", "on_off", "turn_on", requestId = "req-1")
        val cmdRes = driver.executeCommand(cmd)
        assertTrue(cmdRes.success)
        assertEquals(1, dispatched.size)
        assertEquals(cmd, dispatched.first())
        assertTrue(driver.structuresFlow.value.first().allDevices().first().isOn)

        val draft = GoogleHomeAutomationDraft(
            name = "Evening Lamp",
            originalPrompt = "Turn on floor lamp at 20:00",
            trigger = GoogleHomeTrigger("time", "At 20:00", "20:00"),
            actions = listOf(GoogleHomeActionSpec("dev-1", "Floor Lamp", "on_off", "turn_on")),
        )
        val autoRes = driver.createAutomation(draft)
        assertTrue(autoRes.isSuccess)
        assertEquals("gms-auto-1", autoRes.getOrThrow().id)
        assertEquals(1, createdDrafts.size)
    }
}
