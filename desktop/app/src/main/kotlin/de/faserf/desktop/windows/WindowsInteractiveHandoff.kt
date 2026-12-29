// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import java.io.Closeable
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Coordinates port handoff between the pre-login `CevlonService` headless daemon
 * and an interactive GUI session.
 *
 * Interactive startup writes `<dataDir>\interactive.lock` with the current PID,
 * signals the best-effort Win32 named event `Global\CevlonInteractiveActive`, and
 * waits briefly for the headless instance to release companion port `:8765`.
 */
class WindowsInteractiveHandoff(
    private val dataDir: Path,
    private val eventName: String = DEFAULT_EVENT_NAME,
    private val companionPort: Int = 8765,
) : Closeable {
    private val lockFile: Path = dataDir.resolve(LOCK_FILE_NAME)
    private var eventHandle: Long = 0L

    fun acquireAndWaitForPorts(maxWaitMs: Long = 3500L) {
        runCatching {
            Files.createDirectories(dataDir)
            val pid = ProcessHandle.current().pid()
            Files.writeString(lockFile, "$pid\n", StandardCharsets.UTF_8)
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed writing interactive lock $lockFile" }
        }
        if (isWindows()) {
            eventHandle = runCatching { Win32NamedEvent.createAndSignal(eventName) }.getOrDefault(0L)
            waitForPortAvailable(companionPort, maxWaitMs)
        }
    }

    override fun close() {
        runCatching {
            if (Files.isRegularFile(lockFile)) {
                val content = Files.readString(lockFile, StandardCharsets.UTF_8).trim()
                if (content == ProcessHandle.current().pid().toString()) {
                    Files.deleteIfExists(lockFile)
                }
            }
        }
        val handle = eventHandle
        eventHandle = 0L
        if (handle != 0L) {
            runCatching { Win32NamedEvent.resetAndClose(handle) }
        }
    }

    companion object {
        private const val TAG = "InteractiveHandoff"
        const val LOCK_FILE_NAME = "interactive.lock"
        const val DEFAULT_EVENT_NAME = """Global\CevlonInteractiveActive"""

        fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

        /** Best-effort detection of Windows Session 0 (non-interactive service session). */
        fun isWindowsSessionZero(): Boolean {
            if (!isWindows()) return false
            val sessionName = System.getenv("SESSIONNAME").orEmpty()
            if (sessionName.equals("Services", ignoreCase = true)) return true
            val user = System.getProperty("user.name").orEmpty()
            return user.equals("SYSTEM", ignoreCase = true) || user.endsWith("$")
        }

        internal fun waitForPortAvailable(port: Int, maxWaitMs: Long) {
            val deadline = System.currentTimeMillis() + maxWaitMs
            while (System.currentTimeMillis() < deadline) {
                val free = runCatching {
                    ServerSocket().use { sock ->
                        sock.reuseAddress = true
                        sock.bind(InetSocketAddress("0.0.0.0", port))
                        true
                    }
                }.getOrDefault(false)
                if (free) return
                try {
                    Thread.sleep(200L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }
}

private object Win32NamedEvent {
    private val linker = Linker.nativeLinker()
    private val kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global())
    private val createEventW = linker.downcallHandle(
        kernel32.find("CreateEventW").orElseThrow(),
        FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS),
    )
    private val setEvent = linker.downcallHandle(
        kernel32.find("SetEvent").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, ADDRESS),
    )
    private val resetEvent = linker.downcallHandle(
        kernel32.find("ResetEvent").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, ADDRESS),
    )
    private val closeHandle = linker.downcallHandle(
        kernel32.find("CloseHandle").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, ADDRESS),
    )

    fun createAndSignal(name: String): Long = Arena.ofConfined().use { arena ->
        val nameBytes = (name + "\u0000").toByteArray(StandardCharsets.UTF_16LE)
        val nameSeg = arena.allocate(nameBytes.size.toLong(), 2L)
        nameSeg.asByteBuffer().put(nameBytes)
        val handle = createEventW.invokeExact(MemorySegment.NULL, 1, 1, nameSeg) as MemorySegment
        val addr = handle.address()
        if (addr == 0L) return 0L
        setEvent.invokeExact(handle) as Int
        addr
    }

    fun resetAndClose(handleAddr: Long) {
        val handle = MemorySegment.ofAddress(handleAddr)
        resetEvent.invokeExact(handle) as Int
        closeHandle.invokeExact(handle) as Int
    }
}
