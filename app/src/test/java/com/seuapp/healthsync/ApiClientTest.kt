package com.seuapp.healthsync

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = ApiClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parseAuthHeader supports bearer token and custom header syntax`() {
        assertNull(ApiClient.parseAuthHeader("   "))
        assertEquals("Authorization" to "Bearer abc", ApiClient.parseAuthHeader("Bearer abc"))
        assertEquals("X-API-Key" to "secret:123", ApiClient.parseAuthHeader("X-API-Key: secret:123"))
    }

    @Test
    fun `postSyncBatch sends POST JSON with Authorization header and returns success on 2xx`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

        val payload = SyncBatchPayload(
            syncedAt = "2026-11-27T11:00:00Z",
            sleeps = emptyList(),
            exercises = emptyList()
        )
        val result = client.postSyncBatch(
            endpointUrl = server.url("/sync").toString(),
            authHeader = "Bearer my-token",
            payload = payload
        )

        assertTrue(result.isSuccess)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.getHeader("Content-Type")?.startsWith("application/json") == true)
        assertEquals("Bearer my-token", recorded.getHeader("Authorization"))
        assertTrue(recorded.body.readUtf8().contains("android-samsung-health"))
    }

    @Test
    fun `postSyncBatch returns HttpApiException on 4xx and 5xx`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))

        val payload = SyncBatchPayload(
            syncedAt = "2026-11-27T11:00:00Z",
            sleeps = emptyList(),
            exercises = emptyList()
        )
        val result401 = client.postSyncBatch(
            endpointUrl = server.url("/sync").toString(),
            authHeader = null,
            payload = payload
        )
        assertTrue(result401.isFailure)
        val err401 = result401.exceptionOrNull() as HttpApiException
        assertEquals(401, err401.statusCode)

        server.enqueue(MockResponse().setResponseCode(503).setBody("Unavailable"))
        val result503 = client.postSyncBatch(
            endpointUrl = server.url("/sync").toString(),
            authHeader = null,
            payload = payload
        )
        assertTrue(result503.isFailure)
        val err503 = result503.exceptionOrNull() as HttpApiException
        assertEquals(503, err503.statusCode)
    }

    @Test
    fun `postSyncBatch returns InvalidEndpointException when URL is malformed`() = runTest {
        val payload = SyncBatchPayload(
            syncedAt = "2026-11-27T11:00:00Z",
            sleeps = emptyList(),
            exercises = emptyList()
        )
        val result = client.postSyncBatch("not-a-url", null, payload)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is InvalidEndpointException)
    }
}
