package com.ohyooo.my16ada.preview

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal class PreviewLogTransferTest {
    @get:Rule val cache = TemporaryFolder()

    @Test fun uploadsOnlyTheSealedFileWithExpectedMultipartFields() {
        val root = cache.newFolder("20261223-081530-437")
        val file = File(root, "one_key_tests_20261223-081531-268.log").apply { writeText("isolated test line") }
        var received = ""
        var type = ""
        var method = ""
        server { http ->
            http.createContext("/log") { request ->
                method = request.requestMethod
                type = request.requestHeaders.getFirst("Content-Type")
                received = request.requestBody.bufferedReader().use { it.readText() }
                request.sendResponseHeaders(200, -1L)
                request.close()
            }
            val result = PreviewLogTransfer { listOf(http.endpoint()) }.upload(root, file.name, file.length())
            assertTrue(result.diagnostics, result.accepted)
        }
        assertEquals("POST", method)
        assertTrue(type.startsWith("multipart/form-data; boundary="))
        assertTrue(received.contains("name=\"start\"\r\n\r\n${root.name}\r\n"))
        assertTrue(received.contains("name=\"file\"; filename=\"${file.name}\""))
        assertTrue(received.contains("isolated test line"))
        assertTrue(file.isFile)
    }

    @Test fun redirectNeitherFollowsNorPostsTheBodyToTheBackup() {
        val root = cache.newFolder("20261223-081535-947")
        val file = File(root, "20261223-0815-1.log").apply { writeText("isolated test line") }
        val backupCalls = AtomicInteger()
        val hiddenCalls = AtomicInteger()
        server { backup ->
            backup.createContext("/log") { request ->
                backupCalls.incrementAndGet()
                request.sendResponseHeaders(200, -1L)
                request.close()
            }
            server { primary ->
                primary.createContext("/hidden") { request ->
                    hiddenCalls.incrementAndGet()
                    request.sendResponseHeaders(200, -1L)
                    request.close()
                }
                primary.createContext("/log") { request ->
                    assertTrue(request.requestBody.use { it.readBytes().isNotEmpty() })
                    request.responseHeaders.add("Location", "http://127.0.0.1:${primary.address.port}/hidden")
                    request.sendResponseHeaders(307, -1L)
                    request.close()
                }
                val transfer = PreviewLogTransfer { listOf(primary.endpoint(), backup.endpoint()) }
                val result = transfer.upload(root, file.name, file.length())
                assertFalse(result.accepted)
                assertTrue(result.diagnostics, "status=307" in result.diagnostics)
                assertFalse(transfer.upload(root, file.name, file.length() + 1).accepted)
                val cancellation = PreviewTransferCancellation().apply { cancel() }
                assertFalse(transfer.upload(root, file.name, file.length(), cancellation).accepted)
            }
        }
        assertEquals(0, backupCalls.get())
        assertEquals(0, hiddenCalls.get())
        assertTrue(file.isFile)
    }

    @Test fun masksIdentifiersWithoutDroppingOrdinaryStatus() {
        assertEquals("VIN=1HGBH41J*********", redactPreviewLog("VIN=1HGBH41JXMN109186"))
        assertEquals("[受保护字段]", redactPreviewLog("request=read credential=test-only"))
        assertEquals("rpm=1470 state=OK", redactPreviewLog("rpm=1470 state=OK"))
    }

    private fun server(body: (HttpServer) -> Unit) {
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.start()
        try { body(http) } finally { http.stop(0) }
    }

    private fun HttpServer.endpoint() = URL("http", "127.0.0.1", address.port, "/log")
}
