package com.posthog.kmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PostHogConfigTest {

    @Test
    fun defaultsToUsCloudHost() {
        assertEquals(PostHogConfig.HOST_US, PostHogConfig("phc_test").host)
    }

    @Test
    fun captureScreenViewsDefaultsToEnabled() {
        assertEquals(true, PostHogConfig("phc_test").captureScreenViews)
    }

    @Test
    fun defaultsToIdentifiedOnlyPersonProfiles() {
        assertEquals(PersonProfiles.IDENTIFIED_ONLY, PostHogConfig("phc_test").personProfiles)
    }

    @Test
    fun pushNotificationCaptureDefaultsToEnabled() {
        val config = PostHogConfig("phc_test")

        assertEquals(true, config.capturePushNotificationSubscriptions)
        assertEquals(true, config.capturePushNotificationOpened)
    }

    @Test
    fun surveysDefaultsToEnabled() {
        assertEquals(true, PostHogConfig("phc_test").surveys)
    }

    @Test
    fun defaultsErrorTrackingToNull() {
        assertNull(PostHogConfig("phc_test").errorTracking)
    }

    @Test
    fun errorTrackingDefaultsMatchNativeSdks() {
        val config = ErrorTrackingConfig()
        assertEquals(false, config.autoCapture)
        assertEquals(emptyList(), config.inAppIncludes)
        assertEquals(emptyList(), config.ignoredExceptionTypes)
        assertEquals(emptyList(), config.inAppExcludes)
        assertEquals(true, config.inAppByDefault)
    }

    @Test
    fun sessionReplayDefaultsMatchNativeSdks() {
        val config = SessionReplayConfig()
        assertEquals(true, config.maskAllTextInputs)
        assertEquals(true, config.maskAllImages)
        assertEquals(true, config.captureNetworkTelemetry)
        assertEquals(false, config.captureNetworkHeaders)
        assertEquals(false, config.captureNetworkBodies)
        assertNull(config.maskCapturedNetworkRequest)
        assertEquals(false, config.captureLogs)
        assertEquals(true, config.captureLogcat)
        assertEquals(1000L, config.throttleDelayMs)
        assertEquals(false, config.verifyScreenshotMaskAlignment)
        assertEquals(IosCaptureMethod.STANDARD, config.iosCaptureMethod)
        assertEquals(false, config.isCaptureNetworkTelemetrySet)
        assertEquals(false, config.isCaptureNetworkHeadersSet)
        assertEquals(false, config.isCaptureNetworkBodiesSet)
    }

    @Test
    fun sessionReplayTracksExplicitNetworkCaptureAssignmentsEvenWhenSetToDefaults() {
        val config = PostHogConfig("phc_test") {
            sessionReplay {
                captureNetworkTelemetry = true
                captureNetworkHeaders = false
                captureNetworkBodies = false
            }
        }

        val replay = config.sessionReplay!!
        assertEquals(true, replay.captureNetworkTelemetry)
        assertEquals(false, replay.captureNetworkHeaders)
        assertEquals(false, replay.captureNetworkBodies)
        assertEquals(true, replay.isCaptureNetworkTelemetrySet)
        assertEquals(true, replay.isCaptureNetworkHeadersSet)
        assertEquals(true, replay.isCaptureNetworkBodiesSet)
    }

    @Test
    fun sessionReplayNetworkPayloadOptionsArePreserved() {
        val maskFn: (CapturedNetworkRequest) -> CapturedNetworkRequest? = { request ->
            request.apply { requestBody = "[redacted]" }
        }
        val config = PostHogConfig("phc_test") {
            sessionReplay {
                captureNetworkTelemetry = false
                captureNetworkHeaders = true
                captureNetworkBodies = true
                maskCapturedNetworkRequest = maskFn
            }
        }

        val replay = config.sessionReplay!!
        assertEquals(false, replay.captureNetworkTelemetry)
        assertEquals(true, replay.captureNetworkHeaders)
        assertEquals(true, replay.captureNetworkBodies)
        assertSame(maskFn, replay.maskCapturedNetworkRequest)
    }

    @Test
    fun capturedNetworkRequestDefaultsEqualityAndMutation() {
        val minimal = CapturedNetworkRequest(url = "https://api.example.com/items")
        assertEquals("https://api.example.com/items", minimal.url)
        assertNull(minimal.method)
        assertNull(minimal.statusCode)
        assertNull(minimal.requestHeaders)
        assertNull(minimal.responseHeaders)
        assertNull(minimal.requestBody)
        assertNull(minimal.responseBody)
        assertNull(minimal.timestamp)
        assertNull(minimal.duration)
        assertNull(minimal.transferSize)

        val fullA = CapturedNetworkRequest(
            url = "https://api.example.com/items",
            method = "POST",
            statusCode = 201,
            requestHeaders = mutableMapOf("content-type" to "application/json"),
            responseHeaders = mutableMapOf("x-request-id" to "abc"),
            requestBody = """{"a":1}""",
            responseBody = """{"ok":true}""",
            timestamp = 1_760_000_000_000L,
            duration = 125L,
            transferSize = 2048L
        )
        val fullB = CapturedNetworkRequest(
            url = "https://api.example.com/items",
            method = "POST",
            statusCode = 201,
            requestHeaders = mutableMapOf("content-type" to "application/json"),
            responseHeaders = mutableMapOf("x-request-id" to "abc"),
            requestBody = """{"a":1}""",
            responseBody = """{"ok":true}""",
            timestamp = 1_760_000_000_000L,
            duration = 125L,
            transferSize = 2048L
        )

        assertEquals(fullA, fullB)
        assertEquals(fullA.hashCode(), fullB.hashCode())
        assertEquals(fullA.toString(), fullB.toString())

        fullA.timestamp = 1_760_000_000_500L
        assertEquals(false, fullA == fullB)
        fullA.timestamp = 1_760_000_000_000L

        fullA.duration = 200L
        assertEquals(false, fullA == fullB)
        fullA.duration = 125L

        fullA.transferSize = null
        assertEquals(false, fullA == fullB)
        fullA.transferSize = 2048L
        assertEquals(fullA, fullB)

        fullA.requestBody = null
        fullA.requestHeaders?.set("x-custom", "1")
        assertEquals(false, fullA == fullB)
    }

    @Test
    fun capturedNetworkRequestToStringDoesNotExposeHeaderOrBodyContents() {
        val populated = CapturedNetworkRequest(
            url = "https://api.example.com/login",
            method = "POST",
            statusCode = 200,
            requestHeaders = mutableMapOf(
                "x-api-key" to "super-secret-key",
                "authorization" to "Bearer secret-token"
            ),
            responseHeaders = mutableMapOf("set-cookie" to "session=secret-cookie"),
            requestBody = """{"password":"my-password"}""",
            responseBody = """{"token":"my-response-token"}""",
            timestamp = 1_760_000_000_000L,
            duration = 125L,
            transferSize = 2048L
        )

        val populatedText = populated.toString()
        for (secret in listOf(
            "x-api-key",
            "super-secret-key",
            "authorization",
            "Bearer secret-token",
            "set-cookie",
            "session=secret-cookie",
            "my-password",
            "my-response-token"
        )) {
            assertFalse(populatedText.contains(secret), "toString must omit '$secret', got: $populatedText")
        }
        assertTrue(populatedText.contains("url=https://api.example.com/login"))
        assertTrue(populatedText.contains("method=POST"))
        assertTrue(populatedText.contains("statusCode=200"))
        assertTrue(populatedText.contains("requestHeadersCount=2"))
        assertTrue(populatedText.contains("responseHeadersCount=1"))
        assertTrue(populatedText.contains("requestBodyLength=${populated.requestBody!!.length}"))
        assertTrue(populatedText.contains("responseBodyLength=${populated.responseBody!!.length}"))
        assertTrue(populatedText.contains("timestamp=1760000000000"))
        assertTrue(populatedText.contains("duration=125"))
        assertTrue(populatedText.contains("transferSize=2048"))

        val minimalText = CapturedNetworkRequest(url = "https://api.example.com/min").toString()
        assertTrue(minimalText.contains("requestHeadersCount=null"))
        assertTrue(minimalText.contains("responseHeadersCount=null"))
        assertTrue(minimalText.contains("requestBodyLength=null"))
        assertTrue(minimalText.contains("responseBodyLength=null"))

        val emptyText = CapturedNetworkRequest(
            url = "https://api.example.com/empty",
            requestHeaders = mutableMapOf(),
            responseHeaders = mutableMapOf(),
            requestBody = "",
            responseBody = ""
        ).toString()
        assertTrue(emptyText.contains("requestHeadersCount=0"))
        assertTrue(emptyText.contains("responseHeadersCount=0"))
        assertTrue(emptyText.contains("requestBodyLength=0"))
        assertTrue(emptyText.contains("responseBodyLength=0"))
    }

    @Test
    fun beforeSendWithoutCallbacksPreservesEvent() {
        val event = PostHogEvent("checkout", "user-1", mapOf("plan" to "paid"))
        val config = PostHogConfig("key")
        assertSame(event, config.runBeforeSend(event))
    }

    @Test
    fun beforeSendCallbacksRunInOrder() {
        val config = PostHogConfig("phc_test") {
            beforeSend = listOf(
                PostHogBeforeSend { it.copy { properties = it.properties + ("first" to true) } },
                PostHogBeforeSend {
                    it.copy { properties = it.properties + ("saw_first" to it.properties.containsKey("first")) }
                }
            )
        }

        val result = config.runBeforeSend(PostHogEvent("checkout", "user-1", emptyMap()))

        assertEquals(mapOf("first" to true, "saw_first" to true), result?.properties)
    }

    @Test
    fun beforeSendKeepsOptionsSetByEarlierCallback() {
        val config = PostHogConfig("phc_test") {
            beforeSend = listOf(
                PostHogBeforeSend { it.copy { options = mapOf("process_person_profile" to false) } },
                PostHogBeforeSend { PostHogEvent(it.event, it.distinctId, it.properties) }
            )
        }

        val result = config.runBeforeSend(
            PostHogEvent("checkout", "user-1", emptyMap(), mapOf("process_person_profile" to true))
        )

        assertEquals(mapOf<String, Any?>("process_person_profile" to false), result?.options)
    }

    @Test
    fun beforeSendFailureMessageNamesEventAndExceptionTypeOnly() {
        val message = beforeSendFailureMessage(
            PostHogEvent("checkout", "user-1", emptyMap()),
            IllegalStateException("secret@example.com")
        )

        assertEquals("Before-send callback threw IllegalStateException; event \"checkout\" was dropped.", message)
    }

    @Test
    fun beforeSendDropsTransformedEventAndStopsAfterCallbackException() {
        var errorCount = 0
        var sentinelCalled = false
        val failure = IllegalStateException("failed")
        val config = PostHogConfig("phc_test") {
            beforeSend = listOf(
                PostHogBeforeSend { it.copy { this.event = "transformed" } },
                PostHogBeforeSend { throw failure },
                PostHogBeforeSend {
                    sentinelCalled = true
                    it
                }
            )
        }

        val result = config.runBeforeSend(PostHogEvent("checkout", "user-1", emptyMap())) {
            assertSame(failure, it)
            errorCount++
        }

        assertNull(result)
        assertEquals(false, sentinelCalled)
        assertEquals(1, errorCount)
    }

    @Test
    fun beforeSendStopsAfterDroppedEvent() {
        var finalCallbackCalled = false
        val config = PostHogConfig("phc_test") {
            beforeSend = listOf(
                PostHogBeforeSend { null },
                PostHogBeforeSend {
                    finalCallbackCalled = true
                    it
                }
            )
        }

        assertNull(config.runBeforeSend(PostHogEvent("checkout", "user-1", emptyMap())))
        assertEquals(false, finalCallbackCalled)
    }
}
