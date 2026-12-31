// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleHomeSdkBridgeTest {
    private class FakeEntityId(val id: String)

    private class FakeOnOffTrait(val onOff: Boolean) {
        var lastAction: String? = null

        suspend fun on() {
            delay(1)
            lastAction = "on"
        }

        suspend fun off() {
            delay(1)
            lastAction = "off"
        }

        suspend fun toggle() {
            delay(1)
            lastAction = "toggle"
        }
    }

    private class FakeLevelControlTrait(val currentLevel: Int) {
        var lastLevel: Int? = null

        suspend fun moveToLevel(level: Byte) {
            delay(1)
            lastLevel = level.toUByte().toInt()
        }
    }

    private class FakeOptionsBitmap

    private class FakeFourArgLevelControlTrait(val currentLevel: Int) {
        var lastLevel: Int? = null
        var usedWithOnOff = false

        suspend fun moveToLevelWithOnOff(
            level: Byte,
            transitionTime: Short?,
            optionsMask: FakeOptionsBitmap,
            optionsOverride: FakeOptionsBitmap,
        ) {
            delay(1)
            usedWithOnOff = true
            lastLevel = level.toUByte().toInt()
        }
    }

    private class FakeTraitFactory(val label: String)
    private class FakeDeviceTypeFactory(val label: String)
    private class FakeGmsFactoryRegistry(
        val traits: List<FakeTraitFactory>,
        val types: List<FakeDeviceTypeFactory>,
    )

    private class FakeConnectivity(val connectivityState: String)

    private class FakeStandardTraits(
        val onOff: FakeOnOffTrait? = null,
        val levelControl: FakeLevelControlTrait? = null,
    )

    private class FakeSdkDeviceType(
        val type: String,
        val standardTraits: FakeStandardTraits? = null,
        private val traitSet: Set<Any> = emptySet(),
    ) {
        fun traits(): Set<Any> = traitSet
    }

    private class FakeRealSdkDevice(
        val id: FakeEntityId,
        val name: String,
        private val typeSet: Set<FakeSdkDeviceType>,
        val connectivity: FakeConnectivity = FakeConnectivity("ONLINE"),
    ) {
        fun types(): Flow<Set<FakeSdkDeviceType>> = flowOf(typeSet)
    }

    private class FakeHomeObjectsList<T>(private val items: Set<T>) {
        suspend fun list(): Set<T> {
            delay(1)
            return items
        }
    }

    private class FakeFactoryRegistry(val types: List<Any>, val traits: List<Any>)

    private class FakeHomeConfig(val coroutineContext: kotlin.coroutines.CoroutineContext, val factoryRegistry: FakeFactoryRegistry)

    private class FakeTypeEntry(val type: String)

    private class FakeDeviceWithTypesFlow(
        val id: FakeEntityId,
        val name: String,
        private val typeSet: Set<FakeTypeEntry>,
        private val traitList: Set<Any>,
    ) {
        fun types(): Flow<Set<FakeTypeEntry>> = flowOf(typeSet)
        fun traits(): Flow<Set<Any>> = flowOf(traitList)
    }

    private class FakeDoorLockTrait(val lockState: String) {
        var lastAction: String? = null
        var lastPin: String? = null

        suspend fun lockDoor(pin: String?) {
            delay(1)
            lastAction = "lockDoor"
            lastPin = pin
        }

        suspend fun unlockDoor(pin: String?) {
            delay(1)
            lastAction = "unlockDoor"
            lastPin = pin
        }
    }

    private enum class FakeSetpointMode { HEAT, COOL, BOTH }

    private class FakeThermostatTrait(
        val localTemperature: Short,
        val occupiedHeatingSetpoint: Short,
        val systemMode: String,
    ) {
        var lastMode: FakeSetpointMode? = null
        var lastDeltaTenths: Byte? = null

        suspend fun setpointRaiseLower(mode: FakeSetpointMode, amount: Byte) {
            delay(1)
            lastMode = mode
            lastDeltaTenths = amount
        }
    }

    private class FakeDevice(
        val id: FakeEntityId,
        val name: String,
        val type: String,
        private val traitList: Set<Any>,
        val connectivityState: String = "ONLINE",
    ) {
        fun traits(): Flow<Set<Any>> = flowOf(traitList)
    }

    private class FakeRoom(val id: FakeEntityId, val name: String, private val deviceSet: Set<FakeDevice>) {
        fun devices(): Flow<Set<FakeDevice>> = flowOf(deviceSet)
    }

    private class FakeStructure(val id: FakeEntityId, val name: String, private val roomSet: Set<FakeRoom>) {
        fun rooms(): Flow<Set<FakeRoom>> = flowOf(roomSet)
    }

    private open class FakeHomeClient(
        private val structureSet: Set<FakeStructure>,
        private val deviceSet: Set<FakeDevice>,
    ) {
        fun structures(): Flow<Set<FakeStructure>> = flowOf(structureSet)
        fun devices(): Flow<Set<FakeDevice>> = flowOf(deviceSet)
    }

    private class FakeHomeClientWithCreate : FakeHomeClient(emptySet(), emptySet()) {
        @Suppress("unused")
        fun createAutomation(): Any = Any()
    }

    @Test
    fun bridgeFailsLoudlyWhenOAuthOrRuntimeMissing() = runTest {
        val presentInvoker = object : HomeClientInvoker {
            override val isClientPresent = true
            override suspend fun fetchStructures() = emptyList<GoogleHomeStructure>()
            override suspend fun dispatchTraitCommand(command: GoogleHomeCommand) = GoogleHomeCommandResult(true, "ok")
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft) = Result.failure<GoogleHomeAutomation>(UnsupportedOperationException())
        }
        val noOAuth = LiveHomeClientAdapterBridge(context = null, oauthClientId = "   ", invoker = presentInvoker)
        assertFalse(noOAuth.isAvailable)
        assertTrue(noOAuth.fetchSnapshot().isFailure)
        assertFalse(noOAuth.dispatchCommand(GoogleHomeCommand("d1", "on_off", "turn_on")).success)
        assertTrue(noOAuth.createAutomation(validDraft()).isFailure)

        val missingClient = ReflectiveHomeClientInvoker(context = null, clientProvider = { null })
        val noRuntime = LiveHomeClientAdapterBridge(context = null, oauthClientId = "client-123", invoker = missingClient)
        assertFalse(noRuntime.isAvailable)
        assertTrue(noRuntime.fetchSnapshot().exceptionOrNull()?.message?.contains("not available") == true)
        assertFalse(noRuntime.dispatchCommand(GoogleHomeCommand("d1", "on_off", "turn_on")).success)
        assertTrue(noRuntime.createAutomation(validDraft()).isFailure)
    }

    @Test
    fun bridgeValidatesDraftAndPropagatesCancellation() = runTest {
        val cancellingInvoker = object : HomeClientInvoker {
            override val isClientPresent = true
            override suspend fun fetchStructures(): List<GoogleHomeStructure> = throw CancellationException("cancelled")
            override suspend fun dispatchTraitCommand(command: GoogleHomeCommand): GoogleHomeCommandResult = throw CancellationException("cancelled")
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> = throw CancellationException("cancelled")
        }
        val bridge = LiveHomeClientAdapterBridge(context = null, oauthClientId = "client-123", invoker = cancellingInvoker)
        assertTrue(bridge.isAvailable)
        assertTrue(bridge.createAutomation(GoogleHomeAutomationDraft("Empty", "p", "en", GoogleHomeTrigger("time", "t"), emptyList())).exceptionOrNull() is IllegalArgumentException)

        assertThrowsCancellation { bridge.fetchSnapshot() }
        assertThrowsCancellation { bridge.dispatchCommand(GoogleHomeCommand("d1", "on_off", "turn_on")) }
        assertThrowsCancellation { bridge.createAutomation(validDraft()) }
    }

    @Test
    fun reflectiveInvokerMapsFlowsTraitsAndInvokesSuspendCommands() = runTest {
        val onOff = FakeOnOffTrait(onOff = true)
        val level = FakeLevelControlTrait(currentLevel = 127)
        val lock = FakeDoorLockTrait(lockState = "UNLOCKED")
        val thermostat = FakeThermostatTrait(localTemperature = 2150, occupiedHeatingSetpoint = 2200, systemMode = "HEAT")

        val lamp = FakeDevice(FakeEntityId("dev-lamp"), "Desk Lamp", "ColorTemperatureLight", setOf(onOff, level))
        val door = FakeDevice(FakeEntityId("dev-door"), "Front Door", "DoorLock", setOf(lock))
        val heat = FakeDevice(FakeEntityId("dev-heat"), "Living Thermostat", "Thermostat", setOf(thermostat))
        val room = FakeRoom(FakeEntityId("room-1"), "Living", setOf(lamp, door, heat))
        val structure = FakeStructure(FakeEntityId("home-1"), "Main Home", setOf(room))
        val client = FakeHomeClient(setOf(structure), setOf(lamp, door, heat))

        val invoker = ReflectiveHomeClientInvoker(context = null, clientProvider = { client })
        val bridge = LiveHomeClientAdapterBridge(context = null, oauthClientId = "oauth-id", invoker = invoker)

        val snapshot = bridge.fetchSnapshot().getOrThrow()
        assertEquals("gms-home-sdk", snapshot.sourceDeviceId)
        val devices = snapshot.structures.single().rooms.single().devices.associateBy { it.id }
        assertEquals(3, devices.size)

        val mappedLamp = devices.getValue("dev-lamp")
        assertEquals(GoogleHomeDeviceType.LIGHT, mappedLamp.type)
        assertTrue(mappedLamp.isOn)
        assertEquals(50, mappedLamp.trait<GoogleHomeTrait.Brightness>()?.percent)

        val mappedDoor = devices.getValue("dev-door")
        assertEquals(false, mappedDoor.isLocked)

        val mappedHeat = devices.getValue("dev-heat").trait<GoogleHomeTrait.Thermostat>()!!
        assertEquals(21.5, mappedHeat.currentCelsius, 0.01)
        assertEquals(22.0, mappedHeat.targetCelsius, 0.01)
        assertEquals("heat", mappedHeat.mode)

        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-lamp", "on_off", "turn_off")).success)
        assertEquals("off", onOff.lastAction)

        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-lamp", "brightness", "set_brightness", mapOf("percent" to "100"))).success)
        assertEquals(254, level.lastLevel)

        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-door", "lock", "lock", mapOf("pin" to "1234"))).success)
        assertEquals("lockDoor", lock.lastAction)
        assertEquals("1234", lock.lastPin)

        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-heat", "thermostat", "set_temperature", mapOf("celsius" to "23.5"))).success)
        assertEquals(FakeSetpointMode.BOTH, thermostat.lastMode)
        assertEquals(15.toByte(), thermostat.lastDeltaTenths)

        assertFalse(bridge.dispatchCommand(GoogleHomeCommand("missing", "on_off", "turn_on")).success)
        assertTrue(bridge.createAutomation(validDraft()).exceptionOrNull() is UnsupportedOperationException)

        val invokerWithCreate = ReflectiveHomeClientInvoker(context = null, clientProvider = { FakeHomeClientWithCreate() })
        assertTrue(invokerWithCreate.createAutomation(validDraft()).exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun homeConfigUsesCoroutineContextAndFactoryRegistryAndSupportsFourArgLevelControl() = runTest {
        val invokerForConfig = ReflectiveHomeClientInvoker(context = null, clientProvider = { null })
        val builtConfig = invokerForConfig.instantiateHomeConfig(FakeHomeConfig::class.java) as? FakeHomeConfig
        assertTrue("Expected FakeHomeConfig to be instantiated", builtConfig != null)

        val level = FakeFourArgLevelControlTrait(currentLevel = 64)
        val dimLamp = FakeDeviceWithTypesFlow(
            id = FakeEntityId("dev-dim"),
            name = "Bedside Lamp",
            typeSet = setOf(FakeTypeEntry("DimmableLightDevice")),
            traitList = setOf(level),
        )
        val structure = object {
            val id = FakeEntityId("home-2")
            val name = "Second Home"
            fun rooms() = flowOf(
                setOf(
                    object {
                        val id = FakeEntityId("room-bed")
                        val name = "Bedroom"
                        fun devices() = flowOf(setOf(dimLamp))
                    },
                ),
            )
        }
        val client = object {
            fun structures() = flowOf(setOf(structure))
            fun devices() = flowOf(setOf(dimLamp))
        }
        val invoker = ReflectiveHomeClientInvoker(context = null, clientProvider = { client })
        val bridge = LiveHomeClientAdapterBridge(context = null, oauthClientId = "oauth-id", invoker = invoker)

        val snapshot = bridge.fetchSnapshot().getOrThrow()
        val mapped = snapshot.structures.single().rooms.single().devices.single()
        assertEquals(GoogleHomeDeviceType.LIGHT, mapped.type)
        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-dim", "brightness", "set_brightness", mapOf("percent" to "50"))).success)
        assertTrue(level.usedWithOnOff)
        assertEquals(127, level.lastLevel)
    }

    @Test
    fun sdkDriverDoesNotMutateLocalStateWhenAdapterRejectsCommand() = runTest {
        val failingAdapter = object : GoogleHomeSdkAdapter {
            override val isAvailable = true
            override suspend fun fetchSnapshot() = Result.success(GoogleHomeSnapshot(emptyList()))
            override suspend fun dispatchCommand(command: GoogleHomeCommand) =
                GoogleHomeCommandResult(false, "Rejected by GMS", command.deviceId, command.requestId)
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft) =
                Result.failure<GoogleHomeAutomation>(UnsupportedOperationException())
        }
        val driver = AndroidGoogleHomeSdkDriver(context = null, oauthClientId = "oauth-id", sdkAdapter = failingAdapter)
        driver.applySnapshot(
            GoogleHomeSnapshot(
                structures = listOf(
                    GoogleHomeStructure(
                        id = "s1",
                        name = "Home",
                        rooms = listOf(
                            GoogleHomeRoom(
                                id = "r1",
                                name = "Living",
                                structureId = "s1",
                                devices = listOf(
                                    GoogleHomeDevice("d1", "Lamp", "r1", "s1", GoogleHomeDeviceType.LIGHT, listOf(GoogleHomeTrait.OnOff(false))),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val res = driver.executeCommand(GoogleHomeCommand("d1", "on_off", "turn_on"))
        assertFalse(res.success)
        assertFalse(driver.structuresFlow.value.single().rooms.single().devices.single().isOn)
    }

    @Test
    fun reflectiveInvokerResolvesGmsFactoryRegistryOrderDeviceTypeTraitsConnectivityAndUnassignedDevices() = runTest {
        val invokerHelper = ReflectiveHomeClientInvoker(context = null, clientProvider = { null })
        val traitList = listOf(FakeTraitFactory("OnOff"))
        val typeList = listOf(FakeDeviceTypeFactory("OnOffLightDevice"))
        val registry = invokerHelper.instantiateFactoryRegistry(
            FakeGmsFactoryRegistry::class.java,
            customTraits = traitList,
            customTypes = typeList,
        ) as FakeGmsFactoryRegistry
        assertEquals(traitList, registry.traits)
        assertEquals(typeList, registry.types)

        val onOff = FakeOnOffTrait(onOff = false)
        val level = FakeLevelControlTrait(currentLevel = 254)
        val lightType = FakeSdkDeviceType("DimmableLightDevice", standardTraits = FakeStandardTraits(onOff = onOff, levelControl = level))
        val hallLight = FakeRealSdkDevice(FakeEntityId("dev-hall"), "Hall Light", setOf(lightType), FakeConnectivity("OFFLINE"))

        val doorLock = FakeDoorLockTrait(lockState = "LOCKED")
        val lockType = FakeSdkDeviceType("DoorLockDevice", traitSet = setOf(doorLock))
        val sideDoor = FakeRealSdkDevice(FakeEntityId("dev-side"), "Side Door", setOf(lockType), FakeConnectivity("ONLINE"))

        val structure = object {
            val id = FakeEntityId("home-sdk")
            val name = "Smart Home"
            fun rooms() = FakeHomeObjectsList(
                setOf(
                    object {
                        val id = FakeEntityId("room-hall")
                        val name = "Hallway"
                        fun devices() = FakeHomeObjectsList(setOf(hallLight))
                    },
                ),
            )
            fun devices() = FakeHomeObjectsList(setOf(hallLight, sideDoor))
        }
        val client = object {
            fun structures() = FakeHomeObjectsList(setOf(structure))
            fun devices() = FakeHomeObjectsList(setOf(hallLight, sideDoor))
        }
        val bridge = LiveHomeClientAdapterBridge(
            context = null,
            oauthClientId = "oauth-id",
            invoker = ReflectiveHomeClientInvoker(context = null, clientProvider = { client }),
        )
        val snapshot = bridge.fetchSnapshot().getOrThrow()
        val rooms = snapshot.structures.single().rooms.associateBy { it.name }
        assertEquals(setOf("Hallway", "General"), rooms.keys)

        val mappedHall = rooms.getValue("Hallway").devices.single()
        assertEquals(GoogleHomeDeviceType.LIGHT, mappedHall.type)
        assertFalse(mappedHall.isOnline)
        assertFalse(mappedHall.isOn)
        assertEquals(100, mappedHall.trait<GoogleHomeTrait.Brightness>()?.percent)

        val mappedDoor = rooms.getValue("General").devices.single()
        assertEquals(GoogleHomeDeviceType.LOCK, mappedDoor.type)
        assertTrue(mappedDoor.isOnline)
        assertEquals(true, mappedDoor.isLocked)

        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-hall", "on_off", "turn_on")).success)
        assertEquals("on", onOff.lastAction)
        assertTrue(bridge.dispatchCommand(GoogleHomeCommand("dev-side", "lock", "unlock", mapOf("pin" to "9999"))).success)
        assertEquals("unlockDoor", doorLock.lastAction)
        assertEquals("9999", doorLock.lastPin)
    }

    private suspend fun assertThrowsCancellation(block: suspend () -> Unit) {
        var caught = false
        try {
            block()
        } catch (_: CancellationException) {
            caught = true
        }
        assertTrue("Expected CancellationException to propagate", caught)
    }

    private fun validDraft() = GoogleHomeAutomationDraft(
        name = "Bedtime",
        originalPrompt = "Turn off lights",
        locale = "en",
        trigger = GoogleHomeTrigger("time", "At 23:00", "23:00"),
        actions = listOf(GoogleHomeActionSpec("dev-lamp", "Desk Lamp", "on_off", "turn_off")),
    )
}
