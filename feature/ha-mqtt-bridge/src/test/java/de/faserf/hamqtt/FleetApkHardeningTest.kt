// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FleetApkHardeningTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun buildCentralDir(names: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        for (name in names) {
            val nb = name.toByteArray(Charsets.UTF_8)
            val buf = ByteBuffer.allocate(46 + nb.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(0x02014B50)
            buf.position(28)
            buf.putShort(nb.size.toShort())
            buf.putShort(0)
            buf.putShort(0)
            buf.position(46)
            buf.put(nb)
            out.write(buf.array())
        }
        return out.toByteArray()
    }

    @Test
    fun parseAbis_detectsOrderedNativeLibs() {
        val cd = buildCentralDir(
            listOf(
                "AndroidManifest.xml",
                "lib/x86_64/libfoo.so",
                "lib/armeabi-v7a/libfoo.so",
                "lib/arm64-v8a/libfoo.so",
                "lib/arm64-v8a/libbar.so",
            ),
        )
        val info = RemoteApkAbiInspector.parseAbisFromCentralDirectory(cd)
        assertEquals(listOf("arm64-v8a", "armeabi-v7a", "x86_64"), info.abis)
        assertTrue(info.isUniversal)
    }

    @Test
    fun parseAbis_universalWhenNoNativeLibs() {
        val cd = buildCentralDir(listOf("AndroidManifest.xml", "classes.dex"))
        val info = RemoteApkAbiInspector.parseAbisFromCentralDirectory(cd)
        assertTrue(info.abis.isEmpty())
        assertTrue(info.isUniversal)
    }

    @Test
    fun parseAbis_singleAbiNotUniversal() {
        val cd = buildCentralDir(listOf("lib/arm64-v8a/libcore.so"))
        val info = RemoteApkAbiInspector.parseAbisFromCentralDirectory(cd)
        assertEquals(listOf("arm64-v8a"), info.abis)
        assertFalse(info.isUniversal)
    }

    @Test
    fun parseAbis_truncatedInputReturnsEmptySafely() {
        val info = RemoteApkAbiInspector.parseAbisFromCentralDirectory(byteArrayOf(1, 2, 3))
        assertTrue(info.abis.isEmpty())
    }

    @Test
    fun findEocd_locatesValidRecord() {
        val tail = ByteBuffer.allocate(22 + 5).order(ByteOrder.LITTLE_ENDIAN)
        tail.put(ByteArray(5))
        tail.putInt(0x06054B50)
        tail.position(5 + 20)
        tail.putShort(0)
        assertEquals(5, RemoteApkAbiInspector.findEocd(tail.array()))
    }

    @Test
    fun acceptsSigners_supportsExactAndRotationHistory() {
        assertTrue(FleetApkSignatureVerifier.acceptsSigners(setOf("aaa"), setOf("aaa"), emptySet()))
        assertFalse(FleetApkSignatureVerifier.acceptsSigners(setOf("aaa"), setOf("bbb"), emptySet()))
        assertTrue(FleetApkSignatureVerifier.acceptsSigners(setOf("aaa"), setOf("bbb"), setOf("aaa", "bbb")))
        assertTrue(
            FleetApkSignatureVerifier.acceptsSigners(
                installed = setOf("bbb"),
                candidate = setOf("aaa"),
                history = emptySet(),
                installedHistory = setOf("aaa", "bbb"),
            ),
        )
        assertFalse(
            FleetApkSignatureVerifier.acceptsSigners(
                installed = setOf("aaa"),
                candidate = setOf("aaa"),
                history = emptySet(),
                installedMultiple = true,
                candidateMultiple = false,
            ),
        )
    }

    @Test
    fun downloadWithResume_appendsOn206() {
        val part = tmp.newFile("app.apk.part")
        part.writeBytes("HELLO_".toByteArray())
        var sawRange: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    sawRange = chain.request().header("Range")
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .body("WORLD".toByteArray().toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                },
            )
            .build()
        FleetApkInstaller.downloadWithResume(client, "https://example.com/app.apk", part) { _, _ -> }
        assertEquals("bytes=6-", sawRange)
        assertEquals("HELLO_WORLD", part.readText())
    }

    @Test
    fun downloadWithResume_overwritesOn200() {
        val part = tmp.newFile("app2.apk.part")
        part.writeBytes("STALE_DATA".toByteArray())
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("FRESH".toByteArray().toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                },
            )
            .build()
        FleetApkInstaller.downloadWithResume(client, "https://example.com/app.apk", part) { _, _ -> }
        assertEquals("FRESH", part.readText())
    }

    @Test
    fun downloadWithResume_retriesFromZeroOn416() {
        val part = tmp.newFile("app3.apk.part")
        part.writeBytes("OVERSIZED_PART".toByteArray())
        var calls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    calls++
                    if (calls == 1) {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(416)
                            .message("Range Not Satisfiable")
                            .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    } else {
                        assertEquals(null, chain.request().header("Range"))
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("NEW_APK".toByteArray().toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                },
            )
            .build()
        FleetApkInstaller.downloadWithResume(client, "https://example.com/app.apk", part) { _, _ -> }
        assertEquals(2, calls)
        assertEquals("NEW_APK", part.readText())
    }
}
