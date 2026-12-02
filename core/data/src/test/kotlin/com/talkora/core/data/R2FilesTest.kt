package com.talkora.core.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class R2FilesTest {
    /** Answers requests in order and remembers what was sent. */
    private class FakeNet(vararg answers: Pair<Int, String>) : Interceptor {
        private val queue = ArrayDeque(answers.toList())
        val sent = mutableListOf<Pair<Request, ByteArray>>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            sent += request to buffer.readByteArray()
            val (code, body) = queue.removeFirst()
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private val path = "c/s/m/f1"

    private fun files(net: FakeNet) = R2Files(
        http = OkHttpClient.Builder().addInterceptor(net).build(),
        baseUrl = "https://project.example",
        apiKey = "public-key",
        token = { "user-token" },
    )

    private fun json(bytes: ByteArray) = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    @Test
    fun `an upload sends the file's exact bytes and ends at full progress`() = runTest {
        val net = FakeNet(200 to """{"url":"https://r2.example/put?sig=1"}""", 200 to "", 200 to """{"ok":true}""")
        val file = File.createTempFile("r2test", null).apply { writeBytes(ByteArray(200_000) { (it % 251).toByte() }) }
        val progress = mutableListOf<Float>()

        files(net).upload(path, file, "application/octet-stream") { progress += it }

        val (ask, askBody) = net.sent[0]
        assertEquals("https://project.example/functions/v1/media-link", ask.url.toString())
        assertEquals("Bearer user-token", ask.header("Authorization"))
        assertEquals("public-key", ask.header("apikey"))
        assertEquals("upload", json(askBody)["action"]!!.jsonPrimitive.content)
        assertEquals(200_000, json(askBody)["size"]!!.jsonPrimitive.int)
        val (put, putBody) = net.sent[1]
        assertEquals("PUT", put.method)
        assertEquals("https://r2.example/put?sig=1", put.url.toString())
        assertArrayEquals(file.readBytes(), putBody)
        // Signed into the link: the size, and never replacing a finished file.
        assertEquals("*", put.header("If-None-Match"))
        assertEquals(200_000L, put.body!!.contentLength())
        assertEquals("done", json(net.sent[2].second)["action"]!!.jsonPrimitive.content)
        assertEquals(1f, progress.last())
    }

    @Test
    fun `an upload that already finished is not sent again`() = runTest {
        val net = FakeNet(400 to """{"error":"invalid_media"}""", 200 to """{"ok":true}""")
        val file = File.createTempFile("r2test", null).apply { writeBytes(byteArrayOf(1, 2, 3)) }

        files(net).upload(path, file, "image/jpeg") {}

        assertEquals(listOf("POST", "POST"), net.sent.map { it.first.method })
        assertEquals("done", json(net.sent[1].second)["action"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a retried upload whose file already reached R2 goes on to done`() = runTest {
        val net = FakeNet(200 to """{"url":"https://r2.example/put?sig=1"}""", 412 to "", 200 to """{"ok":true}""")
        val file = File.createTempFile("r2test", null).apply { writeBytes(byteArrayOf(1, 2, 3)) }

        files(net).upload(path, file, "image/jpeg") {}

        assertEquals("done", json(net.sent[2].second)["action"]!!.jsonPrimitive.content)
    }

    @Test(expected = IOException::class)
    fun `a refused upload fails`() = runTest {
        val net = FakeNet(400 to """{"error":"too_large"}""")
        files(net).upload(path, File.createTempFile("r2test", null).apply { writeBytes(byteArrayOf(1)) }, "image/jpeg") {}
    }

    @Test
    fun `a file the server no longer has is gone`() = runTest {
        assertEquals(R2Files.Opened.Gone, files(FakeNet(410 to """{"error":"gone"}""")).open(path))
    }

    @Test
    fun `an old file is fetched the old way`() = runTest {
        assertEquals(R2Files.Opened.Legacy, files(FakeNet(200 to """{"legacy":true}""")).open(path))
    }

    @Test
    fun `a new file comes with a link`() = runTest {
        assertEquals(R2Files.Opened.Url("https://r2.example/get"), files(FakeNet(200 to """{"url":"https://r2.example/get"}""")).open(path))
    }

    @Test
    fun `a phone says it has a file`() = runTest {
        val net = FakeNet(204 to "")
        files(net).received(path, 3)
        val (request, body) = net.sent.single()
        assertEquals("https://project.example/rest/v1/rpc/media_received", request.url.toString())
        assertEquals("Bearer user-token", request.header("Authorization"))
        assertEquals(path, json(body)["path"]!!.jsonPrimitive.content)
        assertEquals(3, json(body)["device_id"]!!.jsonPrimitive.int)
    }

    @Test
    fun `a receipt that cannot be sent does not fail the download`() = runTest {
        files(FakeNet(500 to "{}")).received(path, null)
    }

    @Test
    fun `a download writes what R2 sends`() = runTest {
        val net = FakeNet(200 to "hello")
        val target = File.createTempFile("r2test", null)
        files(net).fetch("https://r2.example/get", target)
        assertEquals("hello", target.readText())
        assertTrue(net.sent.single().first.header("Authorization") == null)
    }
}
