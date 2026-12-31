// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import kotlin.coroutines.CoroutineContext

/**
 * Reflection-backed invoker for `com.google.home.Home` / `com.google.home.HomeClient`.
 * Binds at runtime when Google's private Home APIs AARs (`play-services-home-types` / `home-sdk`)
 * are present on the classpath, without breaking open-source builds that only ship public
 * `play-services-home:16.0.0` (Matter commissioning).
 */
internal class ReflectiveHomeClientInvoker(
    private val context: Context?,
    private val clientProvider: (() -> Any?)? = null,
) : HomeClientInvoker {
    private val homeClass: Class<*>? by lazy { HomeClientReflectionSupport.loadClass("com.google.home.Home") }
    private val clientInstance: Any? by lazy { clientProvider?.invoke() ?: acquireHomeClient() }

    override val isClientPresent: Boolean
        get() = clientInstance != null

    private fun acquireHomeClient(): Any? {
        val ctx = context ?: return null
        val cls = homeClass ?: return null
        return runCatching {
            val receiverCandidates: List<Any?> = buildList {
                add(null)
                runCatching { cls.getField("INSTANCE").get(null) }.getOrNull()?.let { add(it) }
                runCatching { cls.getField("Companion").get(null) }.getOrNull()?.let { add(it) }
            }
            for (receiver in receiverCandidates) {
                val targetClass = receiver?.javaClass ?: cls
                val getClient = targetClass.methods.firstOrNull { m ->
                    m.name == "getClient" &&
                        (receiver != null || Modifier.isStatic(m.modifiers)) &&
                        m.parameterCount in 1..2 &&
                        m.parameterTypes[0].isAssignableFrom(ctx.javaClass)
                } ?: continue
                return@runCatching if (getClient.parameterCount == 1) {
                    getClient.invoke(receiver, ctx)
                } else {
                    val secondParam = getClient.parameterTypes[1]
                    val arg = instantiateHomeConfig(secondParam)
                        ?: instantiateFactoryRegistry(secondParam)
                        ?: continue
                    getClient.invoke(receiver, ctx, arg)
                }
            }
            null
        }.onFailure { err ->
            val cause = (err as? InvocationTargetException)?.targetException ?: err
            FaserfLogger.d("GoogleHomeSdk", "Unable to initialize GMS HomeClient: ${cause.message}")
        }.getOrNull()
    }

    internal fun instantiateHomeConfig(configCls: Class<*>): Any? {
        // Real Google Home APIs SDK: HomeConfig(coroutineContext: CoroutineContext, factoryRegistry: FactoryRegistry)
        for (ctor in configCls.constructors.sortedBy { it.parameterCount }) {
            val params = ctor.parameterTypes
            if (params.size == 2 && params[0].isAssignableFrom(CoroutineContext::class.java)) {
                val registry = instantiateFactoryRegistry(params[1]) ?: continue
                runCatching { return ctor.newInstance(Dispatchers.IO, registry) }
            }
        }
        runCatching {
            val builderCls = HomeClientReflectionSupport.loadClass("${configCls.name}\$Builder")
            val builder = builderCls?.getDeclaredConstructor()?.newInstance()
            val built = builder?.javaClass?.methods?.firstOrNull { it.name == "build" && it.parameterCount == 0 }?.invoke(builder)
            if (built != null) return built
        }
        return runCatching { configCls.getDeclaredConstructor().newInstance() }.getOrNull()
    }

    internal fun instantiateFactoryRegistry(
        registryCls: Class<*>,
        customTraits: List<Any>? = null,
        customTypes: List<Any>? = null,
    ): Any? {
        val types = customTypes ?: STANDARD_TYPE_CLASSES.mapNotNull { loadFactoryObject(it) }
        val traits = customTraits ?: STANDARD_TRAIT_CLASSES.mapNotNull { loadFactoryObject(it) }
        for (ctor in registryCls.constructors) {
            val params = ctor.parameterTypes
            if (params.size == 2 &&
                params[0].isAssignableFrom(List::class.java) &&
                params[1].isAssignableFrom(List::class.java)
            ) {
                val firstGen = ctor.genericParameterTypes.getOrNull(0)?.toString().orEmpty()
                val secondGen = ctor.genericParameterTypes.getOrNull(1)?.toString().orEmpty()
                val traitsFirst = when {
                    firstGen.contains("Trait", ignoreCase = true) -> true
                    firstGen.contains("Type", ignoreCase = true) -> false
                    secondGen.contains("Type", ignoreCase = true) -> true
                    secondGen.contains("Trait", ignoreCase = true) -> false
                    else -> true // Official com.google.home.FactoryRegistry(traits, types)
                }
                val primary = if (traitsFirst) arrayOf<Any>(traits, types) else arrayOf<Any>(types, traits)
                val secondary = if (traitsFirst) arrayOf<Any>(types, traits) else arrayOf<Any>(traits, types)
                runCatching { return ctor.newInstance(*primary) }
                runCatching { return ctor.newInstance(*secondary) }
            }
            if (params.size == 1 && params[0].isAssignableFrom(List::class.java)) {
                val firstGen = ctor.genericParameterTypes.getOrNull(0)?.toString().orEmpty()
                val listArg = if (firstGen.contains("Type", ignoreCase = true) && !firstGen.contains("Trait", ignoreCase = true)) types else traits
                runCatching { return ctor.newInstance(listArg) }
            }
        }
        return runCatching { registryCls.getDeclaredConstructor().newInstance() }.getOrNull()
    }

    private fun loadFactoryObject(className: String): Any? {
        val cls = HomeClientReflectionSupport.loadClass(className) ?: return null
        return runCatching { cls.getField("INSTANCE").get(null) }.getOrNull()
            ?: runCatching { cls.getField("Companion").get(null) }.getOrNull()
    }

    override suspend fun fetchStructures(): List<GoogleHomeStructure> {
        val client = clientInstance ?: return emptyList()
        val structuresFlow = HomeClientReflectionSupport.invokeZeroArg(client, "structures") ?: return emptyList()
        val rawStructures = HomeClientReflectionSupport.collectFirstEmission(structuresFlow, FLOW_TIMEOUT_MS) ?: return emptyList()
        return HomeClientReflectionSupport.iterableOf(rawStructures).mapNotNull { structureObj ->
            val structureId = HomeClientReflectionSupport.extractId(structureObj) ?: return@mapNotNull null
            val structureName = HomeClientReflectionSupport.extractString(structureObj, "getName", "name").orEmpty().ifBlank { "Home" }
            val seenDeviceIds = mutableSetOf<String>()
            val roomsFlow = structureObj?.let { HomeClientReflectionSupport.invokeZeroArg(it, "rooms") }
            val rawRooms = roomsFlow?.let { HomeClientReflectionSupport.collectFirstEmission(it, FLOW_TIMEOUT_MS) }
            val rooms = HomeClientReflectionSupport.iterableOf(rawRooms).mapNotNull { roomObj ->
                val roomId = HomeClientReflectionSupport.extractId(roomObj) ?: return@mapNotNull null
                val roomName = HomeClientReflectionSupport.extractString(roomObj, "getName", "name").orEmpty().ifBlank { "Room" }
                val devicesFlow = roomObj?.let { HomeClientReflectionSupport.invokeZeroArg(it, "devices") }
                val rawDevices = devicesFlow?.let { HomeClientReflectionSupport.collectFirstEmission(it, FLOW_TIMEOUT_MS) }
                val devices = HomeClientReflectionSupport.iterableOf(rawDevices).mapNotNull { devObj ->
                    HomeClientReflectionSupport.mapHomeDevice(devObj, roomId, structureId, FLOW_TIMEOUT_MS)?.also {
                        seenDeviceIds += it.id
                    }
                }
                GoogleHomeRoom(id = roomId, name = roomName, structureId = structureId, devices = devices)
            }.toMutableList()

            val unassignedFlow = structureObj?.let { HomeClientReflectionSupport.invokeZeroArg(it, "devices") }
            val rawUnassigned = unassignedFlow?.let { HomeClientReflectionSupport.collectFirstEmission(it, FLOW_TIMEOUT_MS) }
            val unassignedRoomId = "$structureId:unassigned"
            val unassignedDevices = HomeClientReflectionSupport.iterableOf(rawUnassigned).mapNotNull { devObj ->
                val id = HomeClientReflectionSupport.extractId(devObj) ?: return@mapNotNull null
                if (!seenDeviceIds.add(id)) return@mapNotNull null
                HomeClientReflectionSupport.mapHomeDevice(devObj, unassignedRoomId, structureId, FLOW_TIMEOUT_MS)
            }
            if (unassignedDevices.isNotEmpty()) {
                rooms += GoogleHomeRoom(
                    id = unassignedRoomId,
                    name = "General",
                    structureId = structureId,
                    devices = unassignedDevices,
                )
            }
            GoogleHomeStructure(id = structureId, name = structureName, rooms = rooms)
        }
    }

    override suspend fun dispatchTraitCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        val client = clientInstance ?: return GoogleHomeCommandResult(
            false,
            "GMS HomeClient unavailable",
            command.deviceId,
            command.requestId,
        )
        val devicesFlow = HomeClientReflectionSupport.invokeZeroArg(client, "devices")
            ?: return GoogleHomeCommandResult(false, "HomeClient.devices() unavailable", command.deviceId, command.requestId)
        val rawDevices = HomeClientReflectionSupport.collectFirstEmission(devicesFlow, FLOW_TIMEOUT_MS)
        val targetDevice = HomeClientReflectionSupport.iterableOf(rawDevices)
            .firstOrNull { HomeClientReflectionSupport.extractId(it) == command.deviceId }
            ?: return GoogleHomeCommandResult(false, "Device not found in HomeClient: ${command.deviceId}", command.deviceId, command.requestId)

        val traitName = when (command.traitName.lowercase()) {
            "on_off" -> "OnOff"
            "brightness", "level" -> "LevelControl"
            "thermostat" -> "Thermostat"
            "lock" -> "DoorLock"
            else -> command.traitName
        }
        val traitObj = HomeClientReflectionSupport.findTrait(targetDevice, traitName, FLOW_TIMEOUT_MS)
            ?: return GoogleHomeCommandResult(false, "Trait ${command.traitName} not found on ${command.deviceId}", command.deviceId, command.requestId)

        val methodNames = when (command.traitName.lowercase() to command.command.lowercase()) {
            "on_off" to "turn_on" -> listOf("on")
            "on_off" to "turn_off" -> listOf("off")
            "on_off" to "toggle" -> listOf("toggle")
            "lock" to "lock" -> listOf("lockDoor")
            "lock" to "unlock" -> listOf("unlockDoor")
            "brightness" to "set_brightness" -> listOf("moveToLevelWithOnOff", "moveToLevel")
            "thermostat" to "set_temperature" -> listOf("setpointRaiseLower")
            else -> listOf(command.command)
        }
        val invoked = methodNames.any { HomeClientReflectionSupport.invokeTraitCommand(traitObj, it, command) }
        return if (invoked) {
            GoogleHomeCommandResult(true, "Executed via GMS HomeClient", command.deviceId, command.requestId)
        } else {
            GoogleHomeCommandResult(
                false,
                "Unsupported HomeClient command $traitName.${methodNames.first()}",
                command.deviceId,
                command.requestId,
            )
        }
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
        val client = clientInstance
            ?: return Result.failure(IllegalStateException("GMS HomeClient unavailable"))
        val hasCreateMethod = client.javaClass.methods.any { it.name == "createAutomation" }
        if (!hasCreateMethod) {
            return Result.failure(
                UnsupportedOperationException("HomeClient.createAutomation is not exposed by this GMS Home SDK version"),
            )
        }
        return Result.failure(
            UnsupportedOperationException("HomeClient automation DSL compilation requires compile-time play-services-home-types"),
        )
    }

    companion object {
        private const val FLOW_TIMEOUT_MS = 5_000L
        private val STANDARD_TRAIT_CLASSES = listOf(
            "com.google.home.matter.standard.OnOff",
            "com.google.home.matter.standard.LevelControl",
            "com.google.home.matter.standard.DoorLock",
            "com.google.home.matter.standard.Thermostat",
            "com.google.home.matter.standard.ColorControl",
            "com.google.home.matter.standard.TemperatureMeasurement",
            "com.google.home.matter.standard.OccupancySensing",
            "com.google.home.matter.standard.BooleanState",
            "com.google.home.matter.standard.FanControl",
            "com.google.home.matter.standard.WindowCovering",
        )
        private val STANDARD_TYPE_CLASSES = listOf(
            "com.google.home.matter.standard.OnOffLightDevice",
            "com.google.home.matter.standard.DimmableLightDevice",
            "com.google.home.matter.standard.ColorTemperatureLightDevice",
            "com.google.home.matter.standard.ExtendedColorLightDevice",
            "com.google.home.matter.standard.OnOffPlugInUnitDevice",
            "com.google.home.matter.standard.OnOffPluginUnitDevice",
            "com.google.home.matter.standard.DimmablePlugInUnitDevice",
            "com.google.home.matter.standard.GenericSwitchDevice",
            "com.google.home.matter.standard.ThermostatDevice",
            "com.google.home.matter.standard.DoorLockDevice",
            "com.google.home.matter.standard.ContactSensorDevice",
            "com.google.home.matter.standard.OccupancySensorDevice",
            "com.google.home.matter.standard.TemperatureSensorDevice",
            "com.google.home.matter.standard.SpeakerDevice",
            "com.google.home.matter.standard.FanDevice",
            "com.google.home.matter.standard.WindowCoveringDevice",
            "com.google.home.google.GoogleCameraDevice",
            "com.google.home.google.GoogleDoorbellDevice",
            "com.google.home.google.GoogleTVDevice",
        )
    }
}
