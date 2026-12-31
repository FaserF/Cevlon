// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Gateway isolating live Google Play Services `com.google.home.HomeClient` invocations
 * so `homeSdkEnabled` builds compile cleanly and remain fully unit-testable.
 */
interface GmsHomeClientGateway {
    val isAvailable: Boolean
    suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot>
    suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult
    suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation>
}

/**
 * Reflective bridge to Google Home APIs (`com.google.home.Home` / `com.google.home.HomeClient`).
 * Invokes real `Home.getClient(context, HomeConfig)` structures, rooms, devices, trait commands,
 * and automations whenever the GMS Home SDK artifacts are present on the runtime classpath.
 */
internal class ReflectiveGmsHomeClientGateway(
    private val context: Context,
    private val classLoader: ClassLoader = context.classLoader ?: ReflectiveGmsHomeClientGateway::class.java.classLoader!!,
) : GmsHomeClientGateway {
    private val structureCache = ConcurrentHashMap<String, Any>()
    private val deviceCache = ConcurrentHashMap<String, Any>()

    @Volatile
    private var cachedClient: Any? = null

    override val isAvailable: Boolean
        get() = loadClassOrNull(CLS_HOME) != null || loadClassOrNull(CLS_HOME_CLIENT) != null

    override suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val client = getOrCreateHomeClient()
                ?: error("GMS HomeClient SDK classes are not available on the runtime classpath")
            val rawStructures = readCollection(client, "structures")
            structureCache.clear()
            deviceCache.clear()
            val mappedStructures = mutableListOf<GoogleHomeStructure>()
            val mappedAutomations = mutableListOf<GoogleHomeAutomation>()

            for (rawStructure in rawStructures) {
                val structureId = extractId(rawStructure)
                val structureName = extractString(rawStructure, "getName", "name").ifBlank { "Home" }
                structureCache[structureId] = rawStructure

                val rawRooms = readCollection(rawStructure, "rooms")
                val roomNames = LinkedHashMap<String, String>()
                for (rawRoom in rawRooms) {
                    val rid = extractId(rawRoom)
                    roomNames[rid] = extractString(rawRoom, "getName", "name").ifBlank { "Room" }
                }

                val rawDevices = readCollection(rawStructure, "devices")
                val devicesByRoom = LinkedHashMap<String, MutableList<GoogleHomeDevice>>()
                roomNames.keys.forEach { rid -> devicesByRoom[rid] = mutableListOf() }

                for (rawDevice in rawDevices) {
                    val device = mapDevice(rawDevice, structureId)
                    deviceCache[device.id] = rawDevice
                    val bucketId = device.roomId.ifBlank { "unassigned" }
                    roomNames.putIfAbsent(bucketId, if (bucketId == "unassigned") "General" else bucketId)
                    devicesByRoom.getOrPut(bucketId) { mutableListOf() }.add(device)
                }

                val rooms = devicesByRoom.entries.map { (rid, devs) ->
                    GoogleHomeRoom(id = rid, name = roomNames[rid].orEmpty().ifBlank { "General" }, structureId = structureId, devices = devs)
                }
                mappedStructures += GoogleHomeStructure(id = structureId, name = structureName, rooms = rooms)

                val rawAutos = runCatching { readCollection(rawStructure, "automations") }.getOrDefault(emptyList())
                for (rawAuto in rawAutos) {
                    mappedAutomations += mapAutomation(rawAuto, structureId)
                }
            }

            GoogleHomeSnapshot(
                structures = mappedStructures,
                automations = mappedAutomations,
                updatedAtMs = System.currentTimeMillis(),
                sourceDeviceId = "gms-home-sdk",
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "GMS HomeClient fetchSnapshot failed: ${err.message}", err)
        }
    }

    override suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext GoogleHomeCommandResult(false, "GMS HomeClient SDK unavailable", command.deviceId, command.requestId)
        }
        val rawDevice = deviceCache[command.deviceId] ?: run {
            fetchSnapshot()
            deviceCache[command.deviceId]
        } ?: return@withContext GoogleHomeCommandResult(
            false,
            "Device not found in GMS HomeClient: ${command.deviceId}",
            command.deviceId,
            command.requestId,
        )

        runCatching {
            val executed = executeTraitCommand(rawDevice, command)
            if (executed) {
                GoogleHomeCommandResult(true, "Executed via GMS HomeClient", command.deviceId, command.requestId)
            } else {
                GoogleHomeCommandResult(false, "Unsupported trait/command: ${command.traitName}.${command.command}", command.deviceId, command.requestId)
            }
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "GMS HomeClient command ${command.traitName}.${command.command} failed", err)
            GoogleHomeCommandResult(false, err.message ?: "HomeClient command failed", command.deviceId, command.requestId)
        }
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> = withContext(Dispatchers.IO) {
        runCatching {
            val structure = structureCache.values.firstOrNull() ?: run {
                fetchSnapshot()
                structureCache.values.firstOrNull()
            } ?: error("No GMS HomeClient structure available for automation creation")

            val createMethod = structure.javaClass.methods.firstOrNull { it.name == "createAutomation" }
                ?: throw UnsupportedOperationException("Structure.createAutomation unavailable on active HomeClient SDK")
            val draftFactory = loadClassOrNull(CLS_DRAFT_AUTOMATION)
                ?: throw UnsupportedOperationException("DraftAutomation SDK class unavailable")

            val sdkDraft = buildSdkDraftAutomation(draftFactory, draft)
                ?: throw UnsupportedOperationException("Unable to construct GMS DraftAutomation for '${draft.name}'")
            val created = invokeSmart(structure, createMethod, sdkDraft)
                ?: error("HomeClient.createAutomation returned null")
            mapAutomation(created, extractId(structure))
        }
    }

    private fun getOrCreateHomeClient(): Any? {
        cachedClient?.let { return it }
        synchronized(this) {
            cachedClient?.let { return it }
            val homeConfig = buildHomeConfig() ?: return null
            val homeCls = loadClassOrNull(CLS_HOME)
            val client = homeCls?.let { invokeStaticGetClient(it, homeConfig) }
                ?: loadClassOrNull(CLS_HOME_CLIENT)?.let { invokeStaticGetClient(it, homeConfig) }
            cachedClient = client
            return client
        }
    }

    private fun invokeStaticGetClient(holder: Class<*>, homeConfig: Any): Any? {
        val target = resolveSingletonInstance(holder)
        val ownerClass = target?.javaClass ?: holder
        val appCtx = context.applicationContext ?: context
        val method = ownerClass.methods.firstOrNull { m ->
            m.name == "getClient" && m.parameterCount == 2 &&
                (m.parameterTypes[0].isAssignableFrom(appCtx.javaClass) || m.parameterTypes[0].isAssignableFrom(context.javaClass))
        } ?: return null
        val ctxArg = if (method.parameterTypes[0].isAssignableFrom(appCtx.javaClass)) appCtx else context
        return method.invoke(target, ctxArg, homeConfig)
    }

    private fun buildHomeConfig(): Any? {
        val registryCls = loadClassOrNull(CLS_FACTORY_REGISTRY) ?: return null
        val configCls = loadClassOrNull(CLS_HOME_CONFIG) ?: return null
        val types = STANDARD_DEVICE_TYPES.mapNotNull { resolveCompanionOrInstance(it) }
        val traits = STANDARD_TRAITS.mapNotNull { resolveCompanionOrInstance(it) }
        val registry = registryCls.constructors.firstOrNull { it.parameterCount == 2 }?.newInstance(types, traits)
            ?: return null
        val configCtor = configCls.constructors.firstOrNull { it.parameterCount == 2 } ?: return null
        val firstParam = configCtor.parameterTypes[0]
        return if (CoroutineContext::class.java.isAssignableFrom(firstParam)) {
            configCtor.newInstance(Dispatchers.IO, registry)
        } else {
            configCtor.newInstance(registry, Dispatchers.IO)
        }
    }

    private suspend fun executeTraitCommand(rawDevice: Any, command: GoogleHomeCommand): Boolean {
        val traits = collectTraits(rawDevice)
        return when (command.traitName.lowercase()) {
            "on_off" -> {
                val trait = findTraitBySimpleName(traits, "OnOff") ?: return false
                val methodName = when (command.command.lowercase()) {
                    "turn_on", "on" -> "on"
                    "turn_off", "off" -> "off"
                    else -> "toggle"
                }
                invokeTraitMethod(trait, methodName)
            }
            "brightness" -> {
                val trait = findTraitBySimpleName(traits, "LevelControl") ?: return false
                val pct = command.params["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: 50
                val level = ((pct * 254) / 100).coerceIn(0, 254).toByte()
                invokeTraitMethod(trait, "moveToLevelWithOnOff", level) || invokeTraitMethod(trait, "moveToLevel", level)
            }
            "lock" -> {
                val trait = findTraitBySimpleName(traits, "DoorLock") ?: return false
                val methodName = if (command.command.equals("lock", ignoreCase = true)) "lockDoor" else "unlockDoor"
                invokeTraitMethod(trait, methodName)
            }
            "thermostat" -> {
                val trait = findTraitBySimpleName(traits, "Thermostat") ?: return false
                val targetC = command.params["celsius"]?.toDoubleOrNull() ?: return false
                val deltaTenths = ((targetC - readDouble(trait, "getOccupiedHeatingSetpoint", 2100.0) / 100.0) * 10)
                    .toInt()
                    .coerceIn(Byte.MIN_VALUE.toInt(), Byte.MAX_VALUE.toInt())
                    .toByte()
                invokeTraitMethod(trait, "setpointRaiseLower", deltaTenths)
            }
            else -> false
        }
    }

    private suspend fun invokeTraitMethod(trait: Any, methodName: String, vararg args: Any?): Boolean {
        val candidates = trait.javaClass.methods.filter { it.name == methodName }
        val match = candidates.firstOrNull { isCompatibleArgCount(it, args.size) } ?: return false
        val callArgs = adaptArgs(match, args)
        invokeSmart(trait, match, *callArgs)
        return true
    }

    private suspend fun mapDevice(rawDevice: Any, structureId: String): GoogleHomeDevice {
        val id = extractId(rawDevice)
        val name = extractString(rawDevice, "getName", "name").ifBlank { id }
        val roomId = runCatching {
            val roomRef = invokeNoArg(rawDevice, "getRoomId", "roomId")
            if (roomRef != null) extractId(roomRef) else ""
        }.getOrDefault("")
        val traits = collectTraits(rawDevice)
        val mappedTraits = buildList {
            findTraitBySimpleName(traits, "OnOff")?.let { t ->
                val on = invokeNoArg(t, "getOnOff", "isOn", "onOff") as? Boolean ?: false
                add(GoogleHomeTrait.OnOff(on))
            }
            findTraitBySimpleName(traits, "LevelControl")?.let { t ->
                val rawLevel = (invokeNoArg(t, "getCurrentLevel", "currentLevel") as? Number)?.toInt() ?: 0
                val pct = ((rawLevel and 0xFF) * 100 / 254).coerceIn(0, 100)
                add(GoogleHomeTrait.Brightness(pct))
            }
            findTraitBySimpleName(traits, "Thermostat")?.let { t ->
                val current = readDouble(t, "getLocalTemperature", 2100.0) / 100.0
                val target = readDouble(t, "getOccupiedHeatingSetpoint", 2100.0) / 100.0
                add(GoogleHomeTrait.Thermostat(currentCelsius = current, targetCelsius = target))
            }
            findTraitBySimpleName(traits, "DoorLock")?.let { t ->
                val lockState = invokeNoArg(t, "getLockState", "lockState")?.toString().orEmpty()
                add(GoogleHomeTrait.Lock(isLocked = lockState.contains("Locked", ignoreCase = true) || lockState == "1"))
            }
            findTraitBySimpleName(traits, "OccupancySensing")?.let { t ->
                val occ = (invokeNoArg(t, "getOccupancy", "occupancy") as? Number)?.toInt() ?: 0
                add(GoogleHomeTrait.Occupancy(occupied = occ > 0))
            }
        }
        val deviceType = inferDeviceType(rawDevice, mappedTraits)
        return GoogleHomeDevice(
            id = id,
            name = name,
            roomId = roomId,
            structureId = structureId,
            type = deviceType,
            traits = mappedTraits,
            source = "gms_home_sdk",
        )
    }

    private fun mapAutomation(rawAuto: Any, structureId: String): GoogleHomeAutomation {
        val id = extractId(rawAuto)
        val name = extractString(rawAuto, "getName", "name").ifBlank { "Automation" }
        val desc = extractString(rawAuto, "getDescription", "description").ifBlank { "Google Home automation" }
        val enabled = invokeNoArg(rawAuto, "getIsActive", "isActive", "getEnabled") as? Boolean ?: true
        return GoogleHomeAutomation(
            id = id,
            name = name,
            structureId = structureId,
            enabled = enabled,
            trigger = GoogleHomeTrigger(type = "gms_automation", description = desc),
        )
    }

    private suspend fun collectTraits(rawDevice: Any): List<Any> {
        val result = mutableListOf<Any>()
        val types = runCatching { readCollection(rawDevice, "types") }.getOrDefault(emptyList())
        for (deviceType in types) {
            val stdTraits = invokeNoArg(deviceType, "getStandardTraits", "standardTraits")
            if (stdTraits != null) {
                stdTraits.javaClass.methods
                    .filter { it.parameterCount == 0 && it.name.startsWith("get") && it.name != "getClass" }
                    .forEach { m -> runCatching { m.invoke(stdTraits) }.getOrNull()?.let { result.add(it) } }
            }
        }
        return result
    }

    private suspend fun readCollection(target: Any, methodName: String): List<Any> {
        val method = target.javaClass.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 } ?: return emptyList()
        val raw = method.invoke(target) ?: return emptyList()
        return unwrapCollection(raw)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun unwrapCollection(raw: Any): List<Any> {
        if (raw is Iterable<*>) return raw.filterNotNull()
        val listMethod = raw.javaClass.methods.firstOrNull { it.name == "list" && isCompatibleArgCount(it, 0) }
        if (listMethod != null) {
            val listed = invokeSmart(raw, listMethod)
            if (listed is Iterable<*>) return listed.filterNotNull()
        }
        if (raw is Flow<*>) {
            val first = (raw as Flow<Any?>).first()
            if (first is Iterable<*>) return first.filterNotNull()
            return listOfNotNull(first)
        }
        return emptyList()
    }

    private suspend fun invokeSmart(target: Any, method: Method, vararg args: Any?): Any? {
        val isSuspend = method.parameterTypes.lastOrNull()?.let { Continuation::class.java.isAssignableFrom(it) } == true
        if (!isSuspend) {
            return invokeUnwrapping(target, method, args)
        }
        return suspendCancellableCoroutine { cont ->
            val fullArgs = arrayOfNulls<Any>(args.size + 1)
            args.copyInto(fullArgs)
            fullArgs[args.size] = cont
            try {
                val res = method.invoke(target, *fullArgs)
                if (res !== COROUTINE_SUSPENDED) cont.resume(res)
            } catch (e: InvocationTargetException) {
                cont.resumeWithException(e.targetException ?: e)
            } catch (e: Throwable) {
                cont.resumeWithException(e)
            }
        }
    }

    private fun invokeUnwrapping(target: Any, method: Method, args: Array<out Any?>): Any? =
        try {
            method.invoke(target, *args)
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        }

    private fun buildSdkDraftAutomation(draftCls: Class<*>, draft: GoogleHomeAutomationDraft): Any? =
        runCatching {
            val ctor = draftCls.constructors.firstOrNull { it.parameterCount == 2 && it.parameterTypes[0] == String::class.java }
            ctor?.newInstance(draft.name, draft.originalPrompt)
        }.getOrNull()

    private fun inferDeviceType(rawDevice: Any, traits: List<GoogleHomeTrait>): GoogleHomeDeviceType {
        val typeText = rawDevice.toString().lowercase()
        return when {
            traits.any { it is GoogleHomeTrait.Thermostat } || typeText.contains("thermostat") -> GoogleHomeDeviceType.THERMOSTAT
            traits.any { it is GoogleHomeTrait.Lock } || typeText.contains("lock") -> GoogleHomeDeviceType.LOCK
            traits.any { it is GoogleHomeTrait.Brightness } || typeText.contains("light") -> GoogleHomeDeviceType.LIGHT
            typeText.contains("plug") -> GoogleHomeDeviceType.PLUG
            typeText.contains("camera") -> GoogleHomeDeviceType.CAMERA
            typeText.contains("speaker") -> GoogleHomeDeviceType.SPEAKER
            traits.any { it is GoogleHomeTrait.OnOff } -> GoogleHomeDeviceType.SWITCH
            else -> GoogleHomeDeviceType.OTHER
        }
    }

    private fun findTraitBySimpleName(traits: List<Any>, simpleName: String): Any? =
        traits.firstOrNull { it.javaClass.simpleName.equals(simpleName, ignoreCase = true) ||
            it.javaClass.interfaces.any { i -> i.simpleName.equals(simpleName, ignoreCase = true) } }

    private fun isCompatibleArgCount(method: Method, argCount: Int): Boolean {
        val isSuspend = method.parameterTypes.lastOrNull()?.let { Continuation::class.java.isAssignableFrom(it) } == true
        val logicalCount = if (isSuspend) method.parameterCount - 1 else method.parameterCount
        return logicalCount == argCount || (argCount == 0 && logicalCount == 1 && !method.parameterTypes[0].isPrimitive)
    }

    private fun adaptArgs(method: Method, args: Array<out Any?>): Array<Any?> {
        val isSuspend = method.parameterTypes.lastOrNull()?.let { Continuation::class.java.isAssignableFrom(it) } == true
        val logicalCount = if (isSuspend) method.parameterCount - 1 else method.parameterCount
        return Array(logicalCount) { idx -> args.getOrNull(idx) }
    }

    private fun extractId(obj: Any): String {
        val raw = invokeNoArg(obj, "getId", "id") ?: return obj.hashCode().toString()
        val inner = invokeNoArg(raw, "getId", "id")
        return (inner ?: raw).toString()
    }

    private fun extractString(obj: Any, vararg names: String): String =
        invokeNoArg(obj, *names)?.toString().orEmpty()

    private fun readDouble(obj: Any, getter: String, fallback: Double): Double =
        (invokeNoArg(obj, getter) as? Number)?.toDouble() ?: fallback

    private fun invokeNoArg(obj: Any, vararg names: String): Any? {
        for (name in names) {
            val m = obj.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 } ?: continue
            return runCatching { m.invoke(obj) }.getOrNull()
        }
        return null
    }

    private fun resolveCompanionOrInstance(className: String): Any? {
        val cls = loadClassOrNull(className) ?: return null
        return resolveSingletonInstance(cls)
    }

    private fun resolveSingletonInstance(cls: Class<*>): Any? =
        runCatching { cls.getField("INSTANCE").get(null) }.getOrNull()
            ?: runCatching { cls.getField("Companion").get(null) }.getOrNull()

    private fun loadClassOrNull(name: String): Class<*>? =
        runCatching { Class.forName(name, false, classLoader) }.getOrNull()

    private companion object {
        const val TAG = "GmsHomeClient"
        const val CLS_HOME = "com.google.home.Home"
        const val CLS_HOME_CLIENT = "com.google.home.HomeClient"
        const val CLS_HOME_CONFIG = "com.google.home.HomeConfig"
        const val CLS_FACTORY_REGISTRY = "com.google.home.FactoryRegistry"
        const val CLS_DRAFT_AUTOMATION = "com.google.home.automation.DraftAutomation"

        val STANDARD_DEVICE_TYPES = listOf(
            "com.google.home.matter.standard.OnOffLightDevice",
            "com.google.home.matter.standard.DimmableLightDevice",
            "com.google.home.matter.standard.ColorTemperatureLightDevice",
            "com.google.home.matter.standard.ExtendedColorLightDevice",
            "com.google.home.matter.standard.OnOffPluginUnitDevice",
            "com.google.home.matter.standard.ThermostatDevice",
            "com.google.home.matter.standard.DoorLockDevice",
            "com.google.home.matter.standard.GenericSwitchDevice",
            "com.google.home.matter.standard.SpeakerDevice",
        )

        val STANDARD_TRAITS = listOf(
            "com.google.home.matter.standard.OnOff",
            "com.google.home.matter.standard.LevelControl",
            "com.google.home.matter.standard.ColorControl",
            "com.google.home.matter.standard.Thermostat",
            "com.google.home.matter.standard.DoorLock",
            "com.google.home.matter.standard.OccupancySensing",
            "com.google.home.matter.standard.TemperatureMeasurement",
        )
    }
}
