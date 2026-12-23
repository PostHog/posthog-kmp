package com.posthog.kmp

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostHogJsSessionReplayTest {

    @AfterTest
    fun tearDown() {
        mockPostHogJs = null
        currentConfig = null
    }

    private fun setupAndCaptureOptions(configure: SessionReplayConfig.Builder.() -> Unit): dynamic {
        var options: dynamic = null
        val fakeJs: dynamic = js("{}")
        fakeJs.init = { _: String, initOptions: dynamic -> options = initOptions }
        mockPostHogJs = fakeJs
        currentConfig = null

        PostHog.setup(
            PostHogConfig("key") {
                sessionReplay(configure)
            },
            PostHogContext()
        )
        return options
    }

    @Test
    fun setupMapsMaskFlagsToSessionRecordingIndependently() {
        for (text in listOf(false, true)) {
            for (images in listOf(false, true)) {
                val options = setupAndCaptureOptions {
                    maskAllTextInputs = text
                    maskAllImages = images
                }

                val recording = options["session_recording"]
                assertEquals(text, recording["maskAllInputs"] as Boolean, "text=$text images=$images")
                assertEquals(images, recording["maskAllImages"] as Boolean, "text=$text images=$images")
            }
        }
    }

    @Test
    fun setupOmitsUnsetNetworkCaptureOptionsSoProjectSettingsControlThem() {
        val options = setupAndCaptureOptions {}
        val recording = options["session_recording"]

        assertFalse(hasOwnProperty(options, "capture_performance"))
        assertFalse(hasOwnProperty(recording, "recordHeaders"))
        assertFalse(hasOwnProperty(recording, "recordBody"))
        assertFalse(hasOwnProperty(recording, "networkCaptureConfig"))
        assertFalse(hasOwnProperty(recording, "maskCapturedNetworkRequestFn"))
    }

    @Test
    fun setupMapsNetworkCaptureOptionsWithoutLegacyNetworkCaptureConfig() {
        for (telemetry in listOf(false, true)) {
            for (headers in listOf(false, true)) {
                for (bodies in listOf(false, true)) {
                    val options = setupAndCaptureOptions {
                        captureNetworkTelemetry = telemetry
                        captureNetworkHeaders = headers
                        captureNetworkBodies = bodies
                    }

                    val recording = options["session_recording"]
                    assertEquals(
                        telemetry,
                        options["capture_performance"]["network_timing"] as Boolean,
                        "telemetry=$telemetry headers=$headers bodies=$bodies"
                    )
                    assertEquals(
                        headers,
                        recording["recordHeaders"] as Boolean,
                        "telemetry=$telemetry headers=$headers bodies=$bodies"
                    )
                    assertEquals(
                        bodies,
                        recording["recordBody"] as Boolean,
                        "telemetry=$telemetry headers=$headers bodies=$bodies"
                    )
                    assertFalse(
                        hasOwnProperty(recording, "networkCaptureConfig"),
                        "networkCaptureConfig is not a valid posthog-js option"
                    )
                    assertFalse(
                        hasOwnProperty(recording, "maskCapturedNetworkRequestFn"),
                        "maskCapturedNetworkRequestFn must stay unset so default body scrubbing stays active"
                    )
                }
            }
        }
    }

    @Test
    fun setupBridgesMaskCapturedNetworkRequestFn() {
        var observed: CapturedNetworkRequest? = null
        val options = setupAndCaptureOptions {
            captureNetworkHeaders = true
            captureNetworkBodies = true
            maskCapturedNetworkRequest = { request ->
                observed = CapturedNetworkRequest(
                    url = request.url,
                    method = request.method,
                    statusCode = request.statusCode,
                    requestHeaders = request.requestHeaders?.toMutableMap(),
                    responseHeaders = request.responseHeaders?.toMutableMap(),
                    requestBody = request.requestBody,
                    responseBody = request.responseBody,
                    timestamp = request.timestamp,
                    duration = request.duration,
                    transferSize = request.transferSize
                )
                request.apply {
                    url = "https://api.example.com/redacted"
                    requestHeaders?.set("x-masked", "yes")
                    responseHeaders = null
                    requestBody = """{"safe":true}"""
                    responseBody = null
                }
            }
        }

        val maskFn = options["session_recording"]["maskCapturedNetworkRequestFn"]
        assertNotNull(maskFn)

        val jsEntry = js(
            "({ name: 'https://api.example.com/users?token=1', method: 'POST', status: 201, " +
                "entryType: 'resource', startTime: 12.5, timestamp: 1760000000000, duration: 40.75, " +
                "transferSize: 512, isInitial: false, " +
                "requestHeaders: { 'content-type': 'application/json', authorization: 'redacted' }, " +
                "responseHeaders: { 'x-trace': 'abc' }, " +
                "requestBody: '{\"secret\":1}', responseBody: '{\"ok\":true}' })"
        )
        val result = maskFn(jsEntry)

        val seen = assertNotNull(observed)
        assertEquals("https://api.example.com/users?token=1", seen.url)
        assertEquals("POST", seen.method)
        assertEquals(201, seen.statusCode)
        assertEquals<Map<String, String>?>(
            mapOf("content-type" to "application/json", "authorization" to "redacted"),
            seen.requestHeaders
        )
        assertEquals<Map<String, String>?>(mapOf("x-trace" to "abc"), seen.responseHeaders)
        assertEquals("""{"secret":1}""", seen.requestBody)
        assertEquals("""{"ok":true}""", seen.responseBody)
        assertEquals(1_760_000_000_000L, seen.timestamp)
        assertEquals(41L, seen.duration)
        assertEquals(512L, seen.transferSize)

        assertEquals("https://api.example.com/redacted", result.name as String)
        assertEquals("POST", result.method as String)
        assertEquals(201, result.status as Int)
        assertEquals("resource", result.entryType as String)
        assertEquals(12.5, result.startTime as Double)
        assertEquals(1_760_000_000_000.0, result.timestamp as Double)
        assertEquals(40.75, result.duration as Double, "untouched fractional duration must be preserved verbatim")
        assertEquals(512.0, result.transferSize as Double)
        assertEquals("yes", result.requestHeaders["x-masked"] as String)
        assertFalse(hasOwnProperty(result, "responseHeaders"))
        assertEquals("""{"safe":true}""", result.requestBody as String)
        assertFalse(hasOwnProperty(result, "responseBody"))
        assertNull(maskFn(null))
    }

    @Test
    fun maskCapturedNetworkRequestFnMutatesAndClearsTimingFields() {
        val mutateOptions = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { request ->
                request.apply {
                    timestamp = 1_760_000_000_500L
                    duration = 250L
                    transferSize = 1024L
                }
            }
        }
        val mutateFn = mutateOptions["session_recording"]["maskCapturedNetworkRequestFn"]
        val mutated = mutateFn(
            js("({ name: 'https://api.example.com/a', timestamp: 1760000000000, duration: 40.75, transferSize: 512 })")
        )
        assertEquals("number", jsTypeOf(mutated.timestamp))
        assertEquals("number", jsTypeOf(mutated.duration))
        assertEquals("number", jsTypeOf(mutated.transferSize))
        assertEquals(1_760_000_000_500.0, mutated.timestamp as Double)
        assertEquals(250.0, mutated.duration as Double)
        assertEquals(1024.0, mutated.transferSize as Double)

        val clearOptions = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { request ->
                request.apply {
                    timestamp = null
                    duration = null
                    transferSize = null
                }
            }
        }
        val clearFn = clearOptions["session_recording"]["maskCapturedNetworkRequestFn"]
        val cleared = clearFn(
            js("({ name: 'https://api.example.com/b', timestamp: 1760000000000, duration: 40.75, transferSize: 512 })")
        )
        assertEquals(1_760_000_000_000.0, cleared.timestamp as Double, "clearing timestamp to null must keep original")
        assertFalse(hasOwnProperty(cleared, "duration"))
        assertFalse(hasOwnProperty(cleared, "transferSize"))
    }

    @Test
    fun maskCapturedNetworkRequestFnDropsOnNullAndHandlesInitialEntries() {
        var lastObserved: CapturedNetworkRequest? = null
        val options = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { request ->
                lastObserved = request
                if (request.url.contains("/drop")) null else request
            }
        }
        val maskFn = options["session_recording"]["maskCapturedNetworkRequestFn"]

        assertNull(maskFn(js("({ name: 'https://api.example.com/drop', method: 'GET' })")))

        val initialEntry = js("({ name: 'https://api.example.com/init', entryType: 'navigation', isInitial: true })")
        val kept = maskFn(initialEntry)
        assertEquals("https://api.example.com/init", kept.name as String)
        assertTrue(kept.isInitial as Boolean)
        assertFalse(hasOwnProperty(kept, "method"))
        assertFalse(hasOwnProperty(kept, "status"))

        val edgeEntry = js(
            "({ name: 'https://api.example.com/edge', method: 'GET', status: NaN, " +
                "requestHeaders: ['not-a-map'], timestamp: NaN, duration: Infinity, transferSize: -Infinity })"
        )
        val edgeMasked = maskFn(edgeEntry)
        val edgeObserved = assertNotNull(lastObserved)
        assertNull(edgeObserved.statusCode)
        assertNull(edgeObserved.requestHeaders)
        assertNull(edgeObserved.timestamp)
        assertNull(edgeObserved.duration)
        assertNull(edgeObserved.transferSize)
        assertFalse(hasOwnProperty(edgeMasked, "status"))
        assertFalse(hasOwnProperty(edgeMasked, "requestHeaders"))
    }

    @Test
    fun maskCapturedNetworkRequestFnPropagatesExceptionsToPostHogJs() {
        val options = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { throw IllegalStateException("boom") }
        }
        val maskFn = options["session_recording"]["maskCapturedNetworkRequestFn"]

        assertFailsWith<IllegalStateException> {
            maskFn(js("({ name: 'https://api.example.com/boom', isInitial: true })"))
        }
    }
}
