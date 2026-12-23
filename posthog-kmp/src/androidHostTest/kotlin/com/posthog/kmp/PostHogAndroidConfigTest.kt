package com.posthog.kmp

import com.posthog.PostHogCapturedNetworkRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PostHogAndroidConfigTest {

    @Test
    fun screenshotMaskAlignmentVerificationDefaultsToDisabled() {
        for (sessionReplay in listOf(null, SessionReplayConfig())) {
            val nativeConfig = PostHogConfig("phc_test") { sessionReplayConfig = sessionReplay }.toAndroidConfig()

            assertEquals(false, nativeConfig.sessionReplayConfig.verifyScreenshotMaskAlignment)
        }
    }

    @Test
    fun mapsScreenshotMaskAlignmentVerification() {
        for (verify in listOf(false, true)) {
            val nativeConfig = PostHogConfig("phc_test") { sessionReplay { verifyScreenshotMaskAlignment = verify } }.toAndroidConfig()

            assertEquals(true, nativeConfig.sessionReplay)
            assertEquals(verify, nativeConfig.sessionReplayConfig.verifyScreenshotMaskAlignment)
        }
    }

    @Test
    fun mapsMaskFlagsToNativeConfigIndependently() {
        for (text in listOf(false, true)) {
            for (images in listOf(false, true)) {
                val nativeConfig = PostHogConfig("phc_test") {
                    sessionReplay {
                        maskAllTextInputs = text
                        maskAllImages = images
                    }
                }.toAndroidConfig()

                assertEquals(text, nativeConfig.sessionReplayConfig.maskAllTextInputs, "text=$text images=$images")
                assertEquals(images, nativeConfig.sessionReplayConfig.maskAllImages, "text=$text images=$images")
            }
        }
    }

    @Test
    fun mapsNetworkPayloadFlagsIndependentlyAndLeavesMaskCallbackUnsetByDefault() {
        for (headers in listOf(false, true)) {
            for (bodies in listOf(false, true)) {
                val nativeConfig = PostHogConfig("phc_test") {
                    sessionReplay {
                        captureNetworkHeaders = headers
                        captureNetworkBodies = bodies
                    }
                }.toAndroidConfig()

                assertEquals(
                    headers,
                    nativeConfig.sessionReplayConfig.captureNetworkHeaders,
                    "headers=$headers bodies=$bodies"
                )
                assertEquals(
                    bodies,
                    nativeConfig.sessionReplayConfig.captureNetworkBodies,
                    "headers=$headers bodies=$bodies"
                )
                assertNull(
                    nativeConfig.sessionReplayConfig.maskCapturedNetworkRequest,
                    "maskCapturedNetworkRequest must stay null so default body scrubbing stays active"
                )
            }
        }
    }

    @Test
    fun adaptsMaskCapturedNetworkRequestCallbackToNativeSdk() {
        var observed: CapturedNetworkRequest? = null
        val nativeConfig = PostHogConfig("phc_test") {
            sessionReplay {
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
                        responseBody = request.responseBody
                    )
                    if (request.url.contains("/drop")) {
                        null
                    } else {
                        request.apply {
                            url = "https://api.example.com/redacted"
                            method = "PUT"
                            statusCode = 202
                            requestHeaders?.set("x-masked", "yes")
                            responseHeaders = null
                            requestBody = """{"safe":true}"""
                            responseBody = null
                        }
                    }
                }
            }
        }.toAndroidConfig()

        val nativeCallback = assertNotNull(nativeConfig.sessionReplayConfig.maskCapturedNetworkRequest)
        val input = PostHogCapturedNetworkRequest(
            url = "https://api.example.com/items",
            method = "POST",
            statusCode = 201,
            requestHeaders = mutableMapOf("content-type" to "application/json", "authorization" to "redacted"),
            responseHeaders = mutableMapOf("x-trace" to "abc"),
            requestBody = """{"secret":1}""",
            responseBody = """{"ok":true}""",
            timestamp = 1_760_000_000_000L,
            duration = 120L,
            transferSize = 512L
        )

        val result = assertNotNull(nativeCallback.mask(input))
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

        assertEquals("https://api.example.com/redacted", result.url)
        assertEquals("PUT", result.method)
        assertEquals(202, result.statusCode)
        assertEquals(
            mutableMapOf("content-type" to "application/json", "authorization" to "redacted", "x-masked" to "yes"),
            result.requestHeaders
        )
        assertNull(result.responseHeaders)
        assertEquals("""{"safe":true}""", result.requestBody)
        assertNull(result.responseBody)
        assertEquals(1_760_000_000_000L, result.timestamp)
        assertEquals(120L, result.duration)
        assertEquals(512L, result.transferSize)

        val dropped = nativeCallback.mask(
            PostHogCapturedNetworkRequest(url = "https://api.example.com/drop", method = "GET")
        )
        assertNull(dropped)
    }

    @Test
    fun pushNotificationCaptureDefaultsMatchNativeSdk() {
        val nativeConfig = PostHogConfig("phc_test").toAndroidConfig()

        assertEquals(true, nativeConfig.capturePushNotificationSubscriptions)
        assertEquals(true, nativeConfig.capturePushNotificationOpened)
    }

    @Test
    fun mapsPushNotificationCaptureOptionsIndependently() {
        for (subscriptions in listOf(false, true)) {
            for (opened in listOf(false, true)) {
                val config = PostHogConfig("phc_test") {
                    capturePushNotificationSubscriptions = subscriptions
                    capturePushNotificationOpened = opened
                }

                val nativeConfig = config.toAndroidConfig()

                assertEquals(subscriptions, nativeConfig.capturePushNotificationSubscriptions)
                assertEquals(opened, nativeConfig.capturePushNotificationOpened)
            }
        }
    }

    @Test
    fun mapsEvaluationContexts() {
        assertEquals(null, PostHogConfig("phc_test").toAndroidConfig().evaluationContexts)
        assertEquals(
            listOf("production", "checkout"),
            PostHogConfig("phc_test") { evaluationContexts = listOf("production", "checkout") }
                .toAndroidConfig().evaluationContexts
        )
    }

    @Test
    fun mapsSurveys() {
        for (surveys in listOf(false, true)) {
            val nativeConfig = PostHogConfig("phc_test") { this.surveys = surveys }.toAndroidConfig()

            assertEquals(surveys, nativeConfig.surveys)
        }
    }
}
