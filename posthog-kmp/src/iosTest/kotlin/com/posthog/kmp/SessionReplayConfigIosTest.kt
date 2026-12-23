@file:OptIn(ExperimentalForeignApi::class)

package com.posthog.kmp

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSNumber
import platform.Foundation.numberWithInt
import platform.Foundation.numberWithLongLong
import swiftPMImport.com.posthog.posthog.kmp.PostHogCapturedNetworkRequest as NativeCapturedNetworkRequest
import swiftPMImport.com.posthog.posthog.kmp.PostHogConfig as NativePostHogConfig
import swiftPMImport.com.posthog.posthog.kmp.PostHogSessionReplayCaptureMethodGpu
import swiftPMImport.com.posthog.posthog.kmp.PostHogSessionReplayCaptureMethodStandard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SessionReplayConfigIosTest {
    private fun nativeConfigFor(sessionReplay: SessionReplayConfig, debug: Boolean = false): NativePostHogConfig {
        val native = NativePostHogConfig(projectToken = "phc_test", host = "https://us.i.posthog.com")
        native.configurePlatformCapture(
            PostHogConfig("phc_test") {
                this.debug = debug
                sessionReplayConfig = sessionReplay
            }
        )
        return native
    }

    @Test
    fun testDefaultCaptureMethodIsStandard() {
        val native = nativeConfigFor(SessionReplayConfig())
        assertEquals(PostHogSessionReplayCaptureMethodStandard, native.sessionReplayConfig.captureMethod)
    }

    // posthog-ios defaults to .standard, so only an opt-in to GPU shows the mapping is passed through.
    @Test
    fun testGpuCaptureMethodIsApplied() {
        val native = nativeConfigFor(SessionReplayConfig { iosCaptureMethod = IosCaptureMethod.GPU })
        assertEquals(PostHogSessionReplayCaptureMethodGpu, native.sessionReplayConfig.captureMethod)
    }

    @Test
    fun testMaskFlagsAreAppliedIndependently() {
        for (text in listOf(false, true)) {
            for (images in listOf(false, true)) {
                val native = nativeConfigFor(
                    SessionReplayConfig {
                        maskAllTextInputs = text
                        maskAllImages = images
                    }
                )
                assertEquals(text, native.sessionReplayConfig.maskAllTextInputs, "text=$text images=$images")
                assertEquals(images, native.sessionReplayConfig.maskAllImages, "text=$text images=$images")
            }
        }
    }

    @Test
    fun testNetworkPayloadFlagsAreAppliedIndependentlyAndCallbackUnsetByDefault() {
        for (headers in listOf(false, true)) {
            for (bodies in listOf(false, true)) {
                val native = nativeConfigFor(
                    SessionReplayConfig {
                        captureNetworkHeaders = headers
                        captureNetworkBodies = bodies
                    }
                )
                assertEquals(
                    headers,
                    native.sessionReplayConfig.captureNetworkHeaders,
                    "headers=$headers bodies=$bodies"
                )
                assertEquals(
                    bodies,
                    native.sessionReplayConfig.captureNetworkBodies,
                    "headers=$headers bodies=$bodies"
                )
                assertNull(
                    native.sessionReplayConfig.maskCapturedNetworkRequest,
                    "maskCapturedNetworkRequest must stay nil so default body scrubbing stays active"
                )
            }
        }
    }

    @Test
    fun testMaskCapturedNetworkRequestBridgesFields() {
        var observed: CapturedNetworkRequest? = null
        val native = nativeConfigFor(
            SessionReplayConfig {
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
                        method = "PUT"
                        statusCode = 202
                        requestHeaders?.set("x-masked", "yes")
                        responseHeaders = null
                        requestBody = """{"safe":true}"""
                        responseBody = null
                        timestamp = 1_760_000_000_500L
                        duration = 250L
                        transferSize = 1024L
                    }
                }
            }
        )

        val callback = assertNotNull(native.sessionReplayConfig.maskCapturedNetworkRequest)
        val input = NativeCapturedNetworkRequest(
            url = "https://api.example.com/items",
            method = "POST",
            statusCode = NSNumber.numberWithInt(201),
            requestHeaders = mapOf<Any?, Any?>("content-type" to "application/json", "authorization" to "redacted"),
            responseHeaders = mapOf<Any?, Any?>("x-trace" to "abc"),
            requestBody = """{"secret":1}""",
            responseBody = """{"ok":true}""",
            timestamp = 1_760_000_000_000L,
            duration = NSNumber.numberWithLongLong(120L),
            transferSize = NSNumber.numberWithLongLong(512L)
        )

        val result = assertNotNull(callback(input))
        val seen = assertNotNull(observed)
        assertEquals("https://api.example.com/items", seen.url)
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
        assertEquals(120L, seen.duration)
        assertEquals(512L, seen.transferSize)

        assertEquals("https://api.example.com/redacted", result.url)
        assertEquals("PUT", result.method)
        assertEquals(202, result.statusCode?.intValue)
        assertEquals(
            mapOf<Any?, Any?>("content-type" to "application/json", "authorization" to "redacted", "x-masked" to "yes"),
            result.requestHeaders
        )
        assertNull(result.responseHeaders)
        assertEquals("""{"safe":true}""", result.requestBody)
        assertNull(result.responseBody)
        assertEquals(1_760_000_000_500L, result.timestamp)
        assertEquals(250L, result.duration?.longLongValue)
        assertEquals(1024L, result.transferSize?.longLongValue)
    }

    @Test
    fun testMaskCapturedNetworkRequestPreservesNullTimestampAndClearsDurationAndTransferSize() {
        val native = nativeConfigFor(
            SessionReplayConfig {
                maskCapturedNetworkRequest = { request ->
                    request.apply {
                        timestamp = null
                        duration = null
                        transferSize = null
                    }
                }
            }
        )
        val callback = assertNotNull(native.sessionReplayConfig.maskCapturedNetworkRequest)
        val input = NativeCapturedNetworkRequest(
            url = "https://api.example.com/items",
            method = "GET",
            statusCode = NSNumber.numberWithInt(200),
            requestHeaders = null,
            responseHeaders = null,
            requestBody = null,
            responseBody = null,
            timestamp = 1_760_000_000_000L,
            duration = NSNumber.numberWithLongLong(75L),
            transferSize = NSNumber.numberWithLongLong(384L)
        )

        val result = assertNotNull(callback(input))
        assertEquals(1_760_000_000_000L, result.timestamp)
        assertNull(result.duration)
        assertNull(result.transferSize)
    }

    @Test
    fun testMaskCapturedNetworkRequestDropsOnNullAndContainsExceptions() {
        val native = nativeConfigFor(
            SessionReplayConfig {
                maskCapturedNetworkRequest = { request ->
                    when {
                        request.url.contains("/drop") -> null
                        request.url.contains("/throw") -> error("format %@ %s")
                        else -> request
                    }
                }
            },
            debug = true
        )
        val callback = assertNotNull(native.sessionReplayConfig.maskCapturedNetworkRequest)

        assertNull(callback(minimalNativeRequest("https://api.example.com/drop")))
        assertNull(callback(minimalNativeRequest("https://api.example.com/throw")))
        // Second throw exercises the already-logged branch of the log-once guard.
        assertNull(callback(minimalNativeRequest("https://api.example.com/throw")))
    }

    private fun minimalNativeRequest(url: String): NativeCapturedNetworkRequest = NativeCapturedNetworkRequest(
        url = url,
        method = null,
        statusCode = null,
        requestHeaders = null,
        responseHeaders = null,
        requestBody = null,
        responseBody = null,
        timestamp = 0L,
        duration = null,
        transferSize = null
    )

    @Test
    fun testThrottleDelayIsConvertedToSeconds() {
        val native = nativeConfigFor(SessionReplayConfig { throttleDelayMs = 2500L })
        assertEquals(2.5, native.sessionReplayConfig.throttleDelay)
    }
}
