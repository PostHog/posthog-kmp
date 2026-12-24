package com.posthog.kmp

import com.posthog.PostHogIntegration
import com.posthog.PostHogInterface
import com.posthog.internal.PostHogMemoryPreferences
import com.posthog.internal.PostHogNetworkStatus
import com.posthog.internal.replay.PostHogSessionReplayHandler
import com.posthog.internal.replay.RREvent
import com.posthog.internal.replay.RRPluginEvent
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PostHogOkHttpInterceptorAndroidTest {

    private val createdInstances = mutableListOf<PostHogInterface>()

    @AfterTest
    fun tearDown() {
        postHogNetworkBinding = null
        postHogInstance = null
        currentConfig = null
        createdInstances.forEach { it.close() }
        createdInstances.clear()
    }

    @Test
    fun passesThroughBeforeSetup() {
        postHogInstance = null
        currentConfig = null

        val request = Request.Builder().url("https://api.example.com/health").build()
        val expectedResponse = okResponse(request, """{"ok":true}""")
        val chain = FakeChain(request, expectedResponse)

        val actualResponse = PostHogOkHttpInterceptor().intercept(chain)

        assertEquals(1, chain.proceedCount)
        assertSame(request, chain.lastRequest)
        assertSame(expectedResponse, actualResponse)
    }

    @Test
    fun recordsNetworkRequestOnKmpInstanceWhileDefaultNativeInterceptorRecordsNothing() {
        val maskedUrls = CopyOnWriteArrayList<String>()
        val kmpConfig = PostHogConfig("phc_test_kmp_interceptor") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay {
                captureNetworkTelemetry = true
                captureNetworkHeaders = true
                captureNetworkBodies = true
                maskCapturedNetworkRequest = { captured ->
                    maskedUrls.add(captured.url)
                    captured.apply { url = "https://api.example.com/masked" }
                }
            }
        }
        val (instance, recorder) = createActiveReplayInstance(kmpConfig)
        currentConfig = kmpConfig
        postHogInstance = instance

        val request = Request.Builder()
            .url("https://api.example.com/orders?token=secret")
            .header("X-Trace", "trace-1")
            .post("""{"item":"book"}""".toRequestBody("application/json".toMediaType()))
            .build()

        // Unbound core interceptor targets com.posthog.PostHog singleton, not postHogInstance.
        val unboundResponse = com.posthog.PostHogOkHttpInterceptor().intercept(
            FakeChain(request, okResponse(request, """{"status":"ok"}"""))
        )
        unboundResponse.body?.string()
        assertFalse(recorder.awaitEvent(timeoutMs = 200), "unbound core interceptor must not record into KMP instance")

        // KMP interceptor binds lazily to postHogInstance and applies KMP sessionReplay config.
        val kmpInterceptor = PostHogOkHttpInterceptor()
        val kmpResponse = kmpInterceptor.intercept(
            FakeChain(request, okResponse(request, """{"status":"ok"}"""))
        )
        assertEquals("""{"status":"ok"}""", kmpResponse.body?.string())

        assertTrue(recorder.awaitEvent(timeoutMs = 3_000), "KMP interceptor must record network event on postHogInstance")
        assertEquals(listOf("https://api.example.com/orders?token=secret"), maskedUrls.toList())
        val recordedRequest = recorder.firstRecordedRequest()
        assertEquals("https://api.example.com/masked", recordedRequest["name"])
        assertEquals("POST", recordedRequest["method"])
        assertEquals(200, recordedRequest["responseStatus"])
        @Suppress("UNCHECKED_CAST")
        val headers = assertNotNull(recordedRequest["requestHeaders"] as? Map<String, String>)
        assertEquals("trace-1", headers["x-trace"])
        assertEquals("""{"item":"book"}""", recordedRequest["requestBody"])
        assertEquals("""{"status":"ok"}""", recordedRequest["responseBody"])
    }

    @Test
    fun throwingMaskCallbackDropsOnlyFailingRecordWithoutAffectingHttpResponses() {
        val callerThread = Thread.currentThread()
        val callbackThreads = CopyOnWriteArrayList<Thread>()
        val kmpConfig = PostHogConfig("phc_test_throwing_mask") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay {
                captureNetworkTelemetry = true
                maskCapturedNetworkRequest = { captured ->
                    callbackThreads.add(Thread.currentThread())
                    if (captured.url.contains("/throw")) {
                        error("boom")
                    }
                    captured
                }
            }
        }
        val (instance, recorder) = createActiveReplayInstance(kmpConfig)
        currentConfig = kmpConfig
        postHogInstance = instance

        val interceptor = PostHogOkHttpInterceptor()
        val throwRequest = Request.Builder().url("https://api.example.com/throw").build()
        val throwResponse = interceptor.intercept(FakeChain(throwRequest, okResponse(throwRequest, """{"endpoint":"throw"}""")))
        assertEquals(200, throwResponse.code)
        assertEquals("""{"endpoint":"throw"}""", throwResponse.body?.string())

        val okRequest = Request.Builder().url("https://api.example.com/ok").build()
        val okResponse = interceptor.intercept(FakeChain(okRequest, okResponse(okRequest, """{"endpoint":"ok"}""")))
        assertEquals(200, okResponse.code)
        assertEquals("""{"endpoint":"ok"}""", okResponse.body?.string())

        assertTrue(recorder.awaitEvent(timeoutMs = 3_000), "non-throwing request must still be recorded")
        assertEquals(2, callbackThreads.size)
        assertTrue(callbackThreads.all { it !== callerThread }, "maskCapturedNetworkRequest must run off the caller thread")
        assertEquals(1, recorder.events.size)
        assertEquals("https://api.example.com/ok", recorder.firstRecordedRequest()["name"])
    }

    @Test
    fun respectsConstructorCaptureNetworkTelemetryFalse() {
        val kmpConfig = PostHogConfig("phc_test_ctor_false") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay { captureNetworkTelemetry = true }
        }
        val (instance, recorder) = createActiveReplayInstance(kmpConfig)
        currentConfig = kmpConfig
        postHogInstance = instance

        val request = Request.Builder().url("https://api.example.com/ping").build()
        val response = PostHogOkHttpInterceptor(captureNetworkTelemetry = false).intercept(
            FakeChain(request, okResponse(request, "pong"))
        )
        assertEquals("pong", response.body?.string())
        assertFalse(recorder.awaitEvent(timeoutMs = 250), "constructor captureNetworkTelemetry=false must skip recording")
    }

    @Test
    fun respectsSessionReplayConfigCaptureNetworkTelemetryFalse() {
        val kmpConfig = PostHogConfig("phc_test_config_false") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay { captureNetworkTelemetry = false }
        }
        val (instance, recorder) = createActiveReplayInstance(kmpConfig)
        currentConfig = kmpConfig
        postHogInstance = instance

        val request = Request.Builder().url("https://api.example.com/ping").build()
        val response = PostHogOkHttpInterceptor().intercept(
            FakeChain(request, okResponse(request, "pong"))
        )
        assertEquals("pong", response.body?.string())
        assertFalse(
            recorder.awaitEvent(timeoutMs = 250),
            "SessionReplayConfig.captureNetworkTelemetry=false must disable telemetry capture on KMP interceptor"
        )
    }

    @Test
    fun rebindsWhenPostHogInstanceChanges() {
        val interceptor = PostHogOkHttpInterceptor()

        val firstConfig = PostHogConfig("phc_test_rebind_1") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay { captureNetworkTelemetry = true }
        }
        val (firstInstance, firstRecorder) = createActiveReplayInstance(firstConfig)
        currentConfig = firstConfig
        postHogInstance = firstInstance

        val firstRequest = Request.Builder().url("https://api.example.com/first").build()
        interceptor.intercept(FakeChain(firstRequest, okResponse(firstRequest, "1"))).body?.string()
        assertTrue(firstRecorder.awaitEvent(timeoutMs = 3_000))
        assertEquals("https://api.example.com/first", firstRecorder.firstRecordedRequest()["name"])

        val secondConfig = PostHogConfig("phc_test_rebind_2") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay { captureNetworkTelemetry = true }
        }
        val (secondInstance, secondRecorder) = createActiveReplayInstance(secondConfig)
        firstInstance.close()
        currentConfig = secondConfig
        postHogInstance = secondInstance

        val secondRequest = Request.Builder().url("https://api.example.com/second").build()
        interceptor.intercept(FakeChain(secondRequest, okResponse(secondRequest, "2"))).body?.string()
        assertTrue(secondRecorder.awaitEvent(timeoutMs = 3_000))
        assertEquals("https://api.example.com/second", secondRecorder.firstRecordedRequest()["name"])
        assertEquals(1, firstRecorder.events.size, "closed first instance must not receive later requests")
    }

    @Test
    fun releasesCachedDelegateAndPassesThroughAfterClose() {
        val kmpConfig = PostHogConfig("phc_test_close_release") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay { captureNetworkTelemetry = true }
        }
        val (instance, recorder) = createActiveReplayInstance(kmpConfig)
        currentConfig = kmpConfig
        postHogNetworkBinding = PostHogNetworkBinding(instance, captureNetworkTelemetry = true)
        postHogInstance = instance

        val interceptor = PostHogOkHttpInterceptor()
        val firstRequest = Request.Builder().url("https://api.example.com/before-close").build()
        interceptor.intercept(FakeChain(firstRequest, okResponse(firstRequest, "ok"))).body?.string()
        assertTrue(recorder.awaitEvent(timeoutMs = 3_000))
        assertTrue(interceptor.hasCachedDelegate())

        PostHog.close()
        assertNull(postHogNetworkBinding)

        val afterCloseRequest = Request.Builder().url("https://api.example.com/after-close").build()
        val expectedResponse = okResponse(afterCloseRequest, "after")
        val chain = FakeChain(afterCloseRequest, expectedResponse)
        val actualResponse = interceptor.intercept(chain)

        assertEquals(1, chain.proceedCount)
        assertSame(afterCloseRequest, chain.lastRequest)
        assertSame(expectedResponse, actualResponse)
        assertFalse(interceptor.hasCachedDelegate(), "cachedDelegate must be cleared when postHogInstance is null")
        assertEquals(1, recorder.events.size)
    }

    @Test
    fun androidNetworkBindingTakesPrecedenceOverConcurrentCurrentConfigChange() {
        val disabledTelemetryConfig = PostHogConfig("phc_test_binding_precedence") {
            preloadFeatureFlags = false
            flushAt = 1000
            sessionReplay { captureNetworkTelemetry = false }
        }
        val (instance, recorder) = createActiveReplayInstance(disabledTelemetryConfig)
        postHogNetworkBinding = PostHogNetworkBinding(instance, captureNetworkTelemetry = false)
        postHogInstance = instance
        // Simulate a concurrent setup updating currentConfig before postHogInstance is replaced.
        currentConfig = PostHogConfig("phc_test_other") {
            sessionReplay { captureNetworkTelemetry = true }
        }

        val request = Request.Builder().url("https://api.example.com/bound-off").build()
        val response = PostHogOkHttpInterceptor().intercept(
            FakeChain(request, okResponse(request, "pong"))
        )
        assertEquals("pong", response.body?.string())
        assertFalse(
            recorder.awaitEvent(timeoutMs = 250),
            "androidNetworkBinding for the active instance must win over an unrelated currentConfig"
        )
    }

    private fun createActiveReplayInstance(kmpConfig: PostHogConfig): Pair<PostHogInterface, RecordingReplayIntegration> {
        val recorder = RecordingReplayIntegration()
        val nativeConfig = kmpConfig.toAndroidConfig().apply {
            preloadFeatureFlags = false
            networkStatus = object : PostHogNetworkStatus {
                override fun isConnected(): Boolean = false
            }
            cachePreferences = PostHogMemoryPreferences().apply {
                setValue("capturePerformance", true)
                setValue(
                    "sessionReplay",
                    mapOf(
                        "networkPayloadCapture" to mapOf(
                            "recordHeaders" to true,
                            "recordBody" to true,
                        )
                    )
                )
            }
            captureNetworkHeadersProvider = { sessionReplayConfig.captureNetworkHeaders }
            captureNetworkBodiesProvider = { sessionReplayConfig.captureNetworkBodies }
            maskCapturedNetworkRequestProvider = { sessionReplayConfig.maskCapturedNetworkRequest }
            addIntegration(recorder)
        }
        val instance = com.posthog.PostHog.with(nativeConfig)
        createdInstances.add(instance)
        return instance to recorder
    }

    private fun okResponse(request: Request, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    private class RecordingReplayIntegration : PostHogIntegration, PostHogSessionReplayHandler {
        @Volatile
        private var active = false
        val events = CopyOnWriteArrayList<RREvent>()
        private val firstEventLatch = CountDownLatch(1)

        override fun install(postHog: PostHogInterface) {
            active = true
        }

        override fun uninstall() {
            active = false
        }

        override fun start(resumeCurrent: Boolean) {
            active = true
        }

        override fun stop() {
            active = false
        }

        override fun isActive(): Boolean = active

        override fun debugProperties(): Map<String, Any> = mapOf("\$recording_status" to "active")

        override fun onEvent(event: String, properties: Map<String, Any>?) = Unit

        override fun onSessionIdChanged() = Unit

        override fun captureReplayEvents(events: List<RREvent>): Boolean {
            this.events.addAll(events)
            if (events.isNotEmpty()) {
                firstEventLatch.countDown()
            }
            return true
        }

        fun awaitEvent(timeoutMs: Long): Boolean = firstEventLatch.await(timeoutMs, TimeUnit.MILLISECONDS)

        @Suppress("UNCHECKED_CAST")
        fun firstRecordedRequest(): Map<String, Any> {
            val pluginEvent = events.first() as RRPluginEvent
            val data = assertNotNull(pluginEvent.data as? Map<String, Any>)
            val payload = assertNotNull(data["payload"] as? Map<String, Any>)
            val requests = assertNotNull(payload["requests"] as? List<Map<String, Any>>)
            return requests.single()
        }
    }

    private class FakeChain(
        private val initialRequest: Request,
        private val responseToReturn: Response,
    ) : Interceptor.Chain {
        var proceedCount = 0
        var lastRequest: Request? = null

        override fun request(): Request = initialRequest

        override fun proceed(request: Request): Response {
            proceedCount++
            lastRequest = request
            request.body?.let { body ->
                val sink = okio.Buffer()
                body.writeTo(sink)
            }
            return if (request === responseToReturn.request) {
                responseToReturn
            } else {
                responseToReturn.newBuilder().request(request).build()
            }
        }

        override fun call(): Call = error("unused in unit test")
        override fun connection(): Connection? = null
        override fun connectTimeoutMillis(): Int = 10_000
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun readTimeoutMillis(): Int = 10_000
        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun writeTimeoutMillis(): Int = 10_000
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    }
}
