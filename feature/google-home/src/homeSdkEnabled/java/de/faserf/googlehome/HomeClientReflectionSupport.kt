// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Low-level reflection helpers for mapping `com.google.home.HomeDevice` structures,
 * resolving traits from either `device.traits()` or `device.types()` (`DeviceType.traits()` /
 * `standardTraits`), and invoking suspend trait commands.
 */
internal object HomeClientReflectionSupport {
    fun loadClass(name: String): Class<*>? = runCatching { Class.forName(name) }.getOrNull()

    suspend fun mapHomeDevice(
        devObj: Any?,
        roomId: String,
        structureId: String,
        timeoutMs: Long,
    ): GoogleHomeDevice? {
        devObj ?: return null
        val id = extractId(devObj) ?: return null
        val name = extractString(devObj, "getName", "name").orEmpty().ifBlank { id }
        val rawType = extractString(devObj, "getType", "type").orEmpty().ifBlank {
            extractDeviceTypesString(devObj, timeoutMs)
        }
        val type = when {
            rawType.contains("light", true) -> GoogleHomeDeviceType.LIGHT
            rawType.contains("thermostat", true) -> GoogleHomeDeviceType.THERMOSTAT
            rawType.contains("lock", true) -> GoogleHomeDeviceType.LOCK
            rawType.contains("camera", true) -> GoogleHomeDeviceType.CAMERA
            rawType.contains("doorbell", true) -> GoogleHomeDeviceType.DOORBELL
            rawType.contains("plug", true) -> GoogleHomeDeviceType.PLUG
            rawType.contains("switch", true) -> GoogleHomeDeviceType.SWITCH
            rawType.contains("speaker", true) -> GoogleHomeDeviceType.SPEAKER
            rawType.contains("tv", true) -> GoogleHomeDeviceType.TV
            rawType.contains("sensor", true) -> GoogleHomeDeviceType.SENSOR
            else -> GoogleHomeDeviceType.OTHER
        }
        val traits = buildList {
            findTrait(devObj, "OnOff", timeoutMs)?.let { t ->
                val isOn = (extractValue(t, "getOnOff", "onOff") as? Boolean) ?: false
                add(GoogleHomeTrait.OnOff(isOn))
            }
            findTrait(devObj, "LevelControl", timeoutMs)?.let { t ->
                val level = (extractValue(t, "getCurrentLevel", "currentLevel") as? Number)?.toInt() ?: 0
                val pct = ((level.coerceIn(0, 254) / 254.0) * 100.0).toInt()
                add(GoogleHomeTrait.Brightness(pct))
            }
            findTrait(devObj, "DoorLock", timeoutMs)?.let { t ->
                val lockState = extractValue(t, "getLockState", "lockState")?.toString().orEmpty()
                add(GoogleHomeTrait.Lock(isLocked = lockState.contains("Locked", true) && !lockState.contains("Unlocked", true)))
            }
            findTrait(devObj, "Thermostat", timeoutMs)?.let { t ->
                val current = toCelsius(extractValue(t, "getLocalTemperature", "localTemperature", "getAmbientTemperature", "ambientTemperature"))
                val target = toCelsius(
                    extractValue(
                        t,
                        "getOccupiedHeatingSetpoint",
                        "occupiedHeatingSetpoint",
                        "getOccupiedCoolingSetpoint",
                        "occupiedCoolingSetpoint",
                    ),
                )
                val mode = extractValue(t, "getSystemMode", "systemMode")?.toString().orEmpty().lowercase().ifBlank { "heat" }
                if (current != null || target != null) {
                    add(GoogleHomeTrait.Thermostat(currentCelsius = current ?: target ?: 20.0, targetCelsius = target ?: current ?: 20.0, mode = mode))
                }
            }
        }
        val directConnectivity = extractValue(devObj, "getConnectivityState", "connectivityState")?.toString().orEmpty()
        val nestedConnectivity = if (directConnectivity.isBlank()) {
            extractValue(devObj, "getConnectivity", "connectivity")
                ?.let { extractValue(it, "getConnectivityState", "connectivityState")?.toString().orEmpty() }
                .orEmpty()
        } else {
            directConnectivity
        }
        val isOnline = nestedConnectivity.isBlank() || nestedConnectivity.contains("ONLINE", true)
        return GoogleHomeDevice(
            id = id,
            name = name,
            roomId = roomId,
            structureId = structureId,
            type = type,
            traits = traits,
            isOnline = isOnline,
            source = "sdk",
        )
    }

    suspend fun findTrait(device: Any, simpleName: String, timeoutMs: Long): Any? {
        val directRaw = invokeZeroArg(device, "traits")
        if (directRaw != null) {
            val resolved = if (directRaw is Flow<*>) collectFirstEmission(directRaw, timeoutMs) else directRaw
            iterableOf(resolved).firstOrNull { traitMatches(it, simpleName) }?.let { return it }
        }
        val typesRaw = invokeZeroArg(device, "types") ?: return null
        val resolvedTypes = collectFirstEmission(typesRaw, timeoutMs) ?: return null
        val getterName = "get${simpleName.replaceFirstChar { it.uppercase() }}"
        val lowerProp = simpleName.replaceFirstChar { it.lowercase() }
        for (deviceType in iterableOf(resolvedTypes)) {
            deviceType ?: continue
            val typeTraitsRaw = invokeZeroArg(deviceType, "traits")
            if (typeTraitsRaw != null) {
                val resolved = if (typeTraitsRaw is Flow<*>) collectFirstEmission(typeTraitsRaw, timeoutMs) else typeTraitsRaw
                iterableOf(resolved).firstOrNull { traitMatches(it, simpleName) }?.let { return it }
            }
            for (containerName in listOf("getStandardTraits", "standardTraits", "getGoogleTraits", "googleTraits")) {
                val container = extractValue(deviceType, containerName) ?: continue
                extractValue(container, getterName, lowerProp)?.let { return it }
            }
            extractValue(deviceType, getterName, lowerProp)?.let { return it }
        }
        return null
    }

    private fun traitMatches(trait: Any?, simpleName: String): Boolean {
        trait ?: return false
        val cls = trait.javaClass
        if (cls.simpleName.contains(simpleName, ignoreCase = true)) return true
        return cls.interfaces.any { it.simpleName.contains(simpleName, ignoreCase = true) }
    }

    suspend fun invokeTraitCommand(traitObj: Any, methodName: String, command: GoogleHomeCommand): Boolean {
        val candidates = traitObj.javaClass.methods.filter { m ->
            m.name == methodName || m.name.startsWith("$methodName-")
        }.sortedBy { it.parameterCount }
        for (method in candidates) {
            val isSuspend = method.parameterTypes.lastOrNull() == Continuation::class.java
            val logicalParams = if (isSuspend) method.parameterTypes.dropLast(1) else method.parameterTypes.toList()
            val args = buildLogicalArgs(traitObj, logicalParams, command) ?: continue
            return try {
                invokeMethod(traitObj, method, args, isSuspend)
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val cause = (err as? InvocationTargetException)?.targetException ?: err
                if (cause is CancellationException) throw cause
                FaserfLogger.w("GoogleHomeSdk", "Trait method ${method.name} invocation failed", cause)
                false
            }
        }
        return false
    }

    private fun buildLogicalArgs(traitObj: Any, logicalParams: List<Class<*>>, command: GoogleHomeCommand): Array<Any?>? = when (logicalParams.size) {
        0 -> emptyArray()
        1 -> {
            val p = logicalParams[0]
            when {
                command.traitName.equals("brightness", true) && (p == Byte::class.javaPrimitiveType || p == Byte::class.javaObjectType) -> {
                    val pct = command.params["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: 50
                    arrayOf(((pct / 100.0) * 254.0).toInt().toUByte().toByte())
                }
                command.traitName.equals("brightness", true) && (p == Int::class.javaPrimitiveType || p == Int::class.javaObjectType) -> {
                    val pct = command.params["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: 50
                    arrayOf(((pct / 100.0) * 254.0).toInt())
                }
                command.traitName.equals("thermostat", true) && (p == Double::class.javaPrimitiveType || p == Double::class.javaObjectType) -> {
                    val target = command.params["celsius"]?.toDoubleOrNull() ?: return null
                    arrayOf(target)
                }
                command.traitName.equals("thermostat", true) && (p == Short::class.javaPrimitiveType || p == Short::class.javaObjectType) -> {
                    val target = command.params["celsius"]?.toDoubleOrNull() ?: return null
                    arrayOf((target * 100.0).roundToInt().toShort())
                }
                p == String::class.java -> {
                    val value = command.params["pin"] ?: command.params["code"] ?: command.params.values.firstOrNull()
                    arrayOf(value)
                }
                else -> null
            }
        }
        2 -> {
            if (command.traitName.equals("thermostat", true)) {
                val target = command.params["celsius"]?.toDoubleOrNull() ?: return null
                val modeClass = logicalParams[0]
                val amountClass = logicalParams[1]
                val modeEnum = modeClass.enumConstants?.firstOrNull {
                    it.toString().equals("BOTH", true)
                } ?: modeClass.enumConstants?.firstOrNull {
                    it.toString().equals("HEAT", true)
                } ?: modeClass.enumConstants?.firstOrNull() ?: return null
                val currentSetpoint = toCelsius(
                    extractValue(traitObj, "getOccupiedHeatingSetpoint", "occupiedHeatingSetpoint", "getLocalTemperature", "localTemperature"),
                ) ?: target
                val deltaTenths = ((target - currentSetpoint) * 10.0).roundToInt().coerceIn(-128, 127)
                when (amountClass) {
                    Byte::class.javaPrimitiveType, Byte::class.javaObjectType -> arrayOf(modeEnum, deltaTenths.toByte())
                    Int::class.javaPrimitiveType, Int::class.javaObjectType -> arrayOf(modeEnum, deltaTenths)
                    else -> null
                }
            } else {
                null
            }
        }
        4 -> {
            // Real GMS LevelControl.moveToLevel(level: UByte, transitionTime: UShort?, optionsMask: OptionsBitmap, optionsOverride: OptionsBitmap)
            if (command.traitName.equals("brightness", true)) {
                val pct = command.params["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: 50
                val rawLevel = ((pct / 100.0) * 254.0).toInt()
                val levelArg: Any = when (logicalParams[0]) {
                    Byte::class.javaPrimitiveType, Byte::class.javaObjectType -> rawLevel.toUByte().toByte()
                    Int::class.javaPrimitiveType, Int::class.javaObjectType -> rawLevel
                    else -> return null
                }
                val transitionArg: Any? = when (logicalParams[1]) {
                    Short::class.javaPrimitiveType -> 0.toShort()
                    Int::class.javaPrimitiveType -> 0
                    else -> null
                }
                val mask = runCatching { logicalParams[2].getDeclaredConstructor().newInstance() }.getOrNull() ?: return null
                val override = runCatching { logicalParams[3].getDeclaredConstructor().newInstance() }.getOrNull() ?: return null
                arrayOf(levelArg, transitionArg, mask, override)
            } else {
                null
            }
        }
        else -> null
    }

    suspend fun invokeMethod(target: Any, method: Method, logicalArgs: Array<Any?>, isSuspend: Boolean): Any? =
        if (isSuspend) {
            suspendCoroutineUninterceptedOrReturn { cont ->
                try {
                    method.invoke(target, *logicalArgs, cont)
                } catch (ite: InvocationTargetException) {
                    throw ite.targetException ?: ite
                }
            }
        } else {
            try {
                method.invoke(target, *logicalArgs)
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }

    private suspend fun extractDeviceTypesString(devObj: Any, timeoutMs: Long): String {
        val raw = invokeZeroArg(devObj, "types") ?: return ""
        val resolved = collectFirstEmission(raw, timeoutMs)
        return iterableOf(resolved).mapNotNull { t ->
            t ?: return@mapNotNull null
            extractString(t, "getType", "type", "getFactory")?.takeIf { it.isNotBlank() }
                ?: t.javaClass.simpleName
        }.joinToString(",")
    }

    fun toCelsius(raw: Any?): Double? {
        val num = (raw as? Number)?.toDouble() ?: return null
        return if (abs(num) > 100.0) num / 100.0 else num
    }

    fun extractId(target: Any?): String? {
        val raw = extractValue(target, "getId", "id") ?: return null
        val nested = extractValue(raw, "getId", "id")
        return (nested ?: raw).toString().takeIf { it.isNotBlank() }
    }

    fun extractString(target: Any?, vararg names: String): String? =
        extractValue(target, *names)?.toString()

    fun extractValue(target: Any?, vararg names: String): Any? {
        target ?: return null
        for (name in names) {
            val method = target.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 }
            if (method != null) return runCatching { method.invoke(target) }.getOrNull()
        }
        return null
    }

    fun invokeZeroArg(target: Any, name: String): Any? =
        target.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 }
            ?.let { runCatching { it.invoke(target) }.getOrNull() }

    fun iterableOf(raw: Any?): List<Any?> = when (raw) {
        null -> emptyList()
        is Iterable<*> -> raw.toList()
        is Array<*> -> raw.toList()
        else -> {
            val items = invokeZeroArg(raw, "entities") ?: invokeZeroArg(raw, "getEntities")
            if (items is Iterable<*>) items.toList() else listOf(raw)
        }
    }

    suspend fun collectFirstEmission(source: Any, timeoutMs: Long): Any? {
        if (source is Iterable<*> || source is Array<*>) return source
        if (source is Flow<*>) {
            return withTimeoutOrNull(timeoutMs) { source.firstOrNull() }
        }
        val listMethod = source.javaClass.methods.firstOrNull { m ->
            m.name == "list" && (m.parameterCount == 0 || (m.parameterCount == 1 && m.parameterTypes[0] == Continuation::class.java))
        }
        if (listMethod != null) {
            val isSuspend = listMethod.parameterCount == 1
            return runCatching { withTimeoutOrNull(timeoutMs) { invokeMethod(source, listMethod, emptyArray(), isSuspend) } }.getOrNull()
        }
        val getMethod = source.javaClass.methods.firstOrNull { it.name == "get" && it.parameterCount == 0 }
        if (getMethod != null) return runCatching { getMethod.invoke(source) }.getOrNull()
        return null
    }
}
