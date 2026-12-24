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

    private fun setupAndCaptureOptions(
        debug: Boolean = false,
        configure: SessionReplayConfig.Builder.() -> Unit
    ): dynamic {
        var options: dynamic = null
        val fakeJs: dynamic = js("{}")
        fakeJs.init = { _: String, initOptions: dynamic -> options = initOptions }
        mockPostHogJs = fakeJs
        currentConfig = null

        PostHog.setup(
            PostHogConfig("key") {
                this.debug = debug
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
                        telemetry && headers,
                        recording["recordHeaders"] as Boolean,
                        "telemetry=$telemetry headers=$headers bodies=$bodies"
                    )
                    assertEquals(
                        telemetry && bodies,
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
    fun setupDisablesHeadersAndBodiesWhenCaptureNetworkTelemetryIsFalse() {
        val telemetryOffOnly = setupAndCaptureOptions {
            captureNetworkTelemetry = false
        }
        assertFalse(telemetryOffOnly["capture_performance"]["network_timing"] as Boolean)
        assertFalse(telemetryOffOnly["session_recording"]["recordHeaders"] as Boolean)
        assertFalse(telemetryOffOnly["session_recording"]["recordBody"] as Boolean)

        val telemetryOffWithPayloads = setupAndCaptureOptions {
            captureNetworkTelemetry = false
            captureNetworkHeaders = true
            captureNetworkBodies = true
        }
        assertFalse(telemetryOffWithPayloads["capture_performance"]["network_timing"] as Boolean)
        assertFalse(telemetryOffWithPayloads["session_recording"]["recordHeaders"] as Boolean)
        assertFalse(telemetryOffWithPayloads["session_recording"]["recordBody"] as Boolean)

        val telemetryOnOnly = setupAndCaptureOptions {
            captureNetworkTelemetry = true
        }
        assertTrue(telemetryOnOnly["capture_performance"]["network_timing"] as Boolean)
        assertFalse(hasOwnProperty(telemetryOnOnly["session_recording"], "recordHeaders"))
        assertFalse(hasOwnProperty(telemetryOnOnly["session_recording"], "recordBody"))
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
    fun maskCapturedNetworkRequestFnReadsResponseStatusAndPreservesSentinels() {
        val observedStatuses = mutableListOf<Int?>()
        val identityFn = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { request ->
                observedStatuses.add(request.statusCode)
                request
            }
        }["session_recording"]["maskCapturedNetworkRequestFn"]

        val observerKept = identityFn(js("({ name: 'https://api.example.com/404', entryType: 'resource', responseStatus: 404 })"))
        assertEquals(404, observerKept.responseStatus as Int)
        assertFalse(hasOwnProperty(observerKept, "status"))

        val observerUndefinedStatus = identityFn(
            js("({ name: 'https://api.example.com/404b', entryType: 'resource', status: undefined, responseStatus: 404 })")
        )
        assertEquals(404, observerUndefinedStatus.responseStatus as Int)
        assertFalse(hasOwnProperty(observerUndefinedStatus, "status"))

        val observerSentinel = identityFn(
            js("({ name: 'https://api.example.com/opaque', entryType: 'resource', responseStatus: 0, status: undefined })")
        )
        assertEquals(0, observerSentinel.responseStatus as Int)
        assertFalse(hasOwnProperty(observerSentinel, "status"))

        val fetchSentinel = identityFn(
            js("({ name: 'https://api.example.com/failed', method: 'GET', status: 0, responseStatus: 0 })")
        )
        assertEquals(0, fetchSentinel.status as Int)
        assertEquals(0, fetchSentinel.responseStatus as Int)

        val precedenceEntry = identityFn(
            js("({ name: 'https://api.example.com/precedence', method: 'GET', status: 0, responseStatus: 200 })")
        )
        assertEquals(0, precedenceEntry.status as Int)
        assertFalse(hasOwnProperty(precedenceEntry, "responseStatus"))

        val disagreeingEntry = identityFn(
            js("({ name: 'https://api.example.com/disagree', method: 'GET', status: 503, responseStatus: 200 })")
        )
        assertEquals(503, disagreeingEntry.status as Int)
        assertFalse(hasOwnProperty(disagreeingEntry, "responseStatus"))

        val nonFiniteResponseStatus = identityFn(
            js("({ name: 'https://api.example.com/nan', entryType: 'resource', responseStatus: NaN })")
        )
        assertFalse(hasOwnProperty(nonFiniteResponseStatus, "status"))
        assertFalse(hasOwnProperty(nonFiniteResponseStatus, "responseStatus"))

        assertEquals(listOf(404, 404, null, null, null, 503, null), observedStatuses)
    }

    @Test
    fun maskCapturedNetworkRequestFnRedactsAndRewritesResponseStatus() {
        val clearedObserved = mutableListOf<Int?>()
        val clearFn = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { request ->
                clearedObserved.add(request.statusCode)
                request.apply { statusCode = null }
            }
        }["session_recording"]["maskCapturedNetworkRequestFn"]

        val observerCleared = clearFn(
            js("({ name: 'https://api.example.com/404', entryType: 'resource', responseStatus: 404 })")
        )
        assertFalse(hasOwnProperty(observerCleared, "status"))
        assertFalse(hasOwnProperty(observerCleared, "responseStatus"))

        val fetchCleared = clearFn(
            js("({ name: 'https://api.example.com/ok', method: 'GET', status: 200, responseStatus: 200 })")
        )
        assertFalse(hasOwnProperty(fetchCleared, "status"))
        assertFalse(hasOwnProperty(fetchCleared, "responseStatus"))
        assertEquals<List<Int?>>(listOf(404, 200), clearedObserved)

        val rewriteFn = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { request -> request.apply { statusCode = 299 } }
        }["session_recording"]["maskCapturedNetworkRequestFn"]

        val fetchRewritten = rewriteFn(
            js("({ name: 'https://api.example.com/ok', method: 'GET', status: 200, responseStatus: 200 })")
        )
        assertEquals(299, fetchRewritten.status as Int)
        assertFalse(hasOwnProperty(fetchRewritten, "responseStatus"))
    }

    @Test
    fun maskCapturedNetworkRequestFnCatchesNonInitialThrowsAndPropagatesInitial() {
        val options = setupAndCaptureOptions {
            maskCapturedNetworkRequest = { throw IllegalStateException("boom") }
        }
        val maskFn = options["session_recording"]["maskCapturedNetworkRequestFn"]

        assertNull(maskFn(js("({ name: 'https://app.example.com/dashboard' })")))
        assertNull(maskFn(js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: false })")))
        assertNull(maskFn(js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: 1 })")))
        assertNull(maskFn(js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: 'true' })")))
        assertFailsWith<IllegalStateException> {
            maskFn(js("({ name: 'https://api.example.com/boom', entryType: 'navigation', isInitial: true })"))
        }
    }

    @Test
    fun maskCapturedNetworkRequestFnLogsOncePerSetupOnlyInDebug() {
        val capture = installJsConsoleErrorCapture()
        try {
            val debugFn = setupAndCaptureOptions(debug = true) {
                maskCapturedNetworkRequest = throwingMask("secret-boom")
            }["session_recording"]["maskCapturedNetworkRequestFn"]

            assertNull(debugFn(js("({ name: 'https://app.example.com/dashboard' })")))
            assertNull(debugFn(js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: false })")))
            assertEquals(1, capture.calls.length as Int)
            assertEquals(
                "[PostHog] maskCapturedNetworkRequest threw IllegalStateException; dropping network record.",
                capture.calls[0] as String
            )
            assertFalse((capture.calls[0] as String).contains("secret-boom"))

            val reSetupFn = setupAndCaptureOptions(debug = true) {
                maskCapturedNetworkRequest = throwingMask("second-secret")
            }["session_recording"]["maskCapturedNetworkRequestFn"]
            assertNull(reSetupFn(js("({ name: 'https://app.example.com/dashboard' })")))
            assertEquals(2, capture.calls.length as Int)

            val quietFn = setupAndCaptureOptions(debug = false) {
                maskCapturedNetworkRequest = throwingMask("quiet-secret")
            }["session_recording"]["maskCapturedNetworkRequestFn"]
            assertNull(quietFn(js("({ name: 'https://app.example.com/dashboard' })")))
            assertEquals(2, capture.calls.length as Int)
        } finally {
            restoreJsConsoleError(capture)
        }
    }

    @Test
    fun maskCapturedNetworkRequestFnCatchesNonErrorJsThrowsAndLogsGenericType() {
        val capture = installJsConsoleErrorCapture()
        try {
            val stringThrowFn = setupAndCaptureOptions(debug = true) {
                maskCapturedNetworkRequest = { throwJsValue("string-boom") }
            }["session_recording"]["maskCapturedNetworkRequestFn"]

            assertNull(stringThrowFn(js("({ name: 'https://app.example.com/dashboard' })")))
            assertNull(stringThrowFn(js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: false })")))
            assertEquals(1, capture.calls.length as Int)
            assertEquals(
                "[PostHog] maskCapturedNetworkRequest threw Exception; dropping network record.",
                capture.calls[0] as String
            )
            assertFalse((capture.calls[0] as String).contains("string-boom"))
            assertEquals(
                "string-boom",
                catchJsThrow(stringThrowFn, js("({ name: 'https://api.example.com/init', entryType: 'navigation', isInitial: true })")) as String
            )

            val objectThrowFn = setupAndCaptureOptions(debug = true) {
                maskCapturedNetworkRequest = { throwJsValue(js("({ secret: 'nope' })")) }
            }["session_recording"]["maskCapturedNetworkRequestFn"]
            assertNull(objectThrowFn(js("({ name: 'https://app.example.com/dashboard' })")))
            assertEquals(2, capture.calls.length as Int)
            assertEquals(
                "[PostHog] maskCapturedNetworkRequest threw Exception; dropping network record.",
                capture.calls[1] as String
            )
            assertFalse((capture.calls[1] as String).contains("nope"))
        } finally {
            restoreJsConsoleError(capture)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun throwJsValue(value: dynamic): Nothing = js("throw value")

    @Suppress("UNUSED_PARAMETER")
    private fun catchJsThrow(fn: dynamic, entry: dynamic): dynamic =
        js("(() => { try { fn(entry); return undefined; } catch (e) { return e; } })()")

    private fun throwingMask(message: String): (CapturedNetworkRequest) -> CapturedNetworkRequest? =
        { throw IllegalStateException(message) }

    private fun installJsConsoleErrorCapture(): dynamic = js(
        """(() => {
            const original = console.error;
            const calls = [];
            console.error = (...args) => { calls.push(args.map(String).join(' | ')); };
            return { original, calls };
        })()"""
    )

    @Suppress("UNUSED_PARAMETER")
    private fun restoreJsConsoleError(capture: dynamic) {
        js("console.error = capture.original;")
    }
}
