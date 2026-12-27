// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test

class MqttBootReceiverTest {
    @Before
    fun setUp() {
        mockkObject(HaMqttBridgeService)
        mockkObject(AutomationRuntimeBridge)
        mockkObject(DefaultHomePersistence)
    }

    @After
    fun tearDown() {
        unmockkObject(HaMqttBridgeService)
        unmockkObject(AutomationRuntimeBridge)
        unmockkObject(DefaultHomePersistence)
    }

    @Test
    fun tvBootCompletedSkipsMqttServiceAndAutomationInit() {
        val pm = mockk<PackageManager> {
            every { hasSystemFeature("android.software.leanback") } returns true
        }
        val context = mockk<Context>(relaxed = true) {
            every { packageManager } returns pm
        }
        val intent = mockk<Intent> {
            every { action } returns Intent.ACTION_BOOT_COMPLETED
        }
        every { DefaultHomePersistence.isConfigured(context) } returns false

        MqttBootReceiver().onReceive(context, intent)

        verify(exactly = 0) { HaMqttBridgeService.start(any()) }
        verify(exactly = 0) { AutomationRuntimeBridge.ensureInitialized(any()) }
        verify(exactly = 0) { AutomationRuntimeBridge.dispatchBootCompleted() }
    }
}
