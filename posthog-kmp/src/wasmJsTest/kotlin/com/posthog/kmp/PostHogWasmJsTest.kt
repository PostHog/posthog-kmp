@file:OptIn(ExperimentalWasmJsInterop::class)
@file:Suppress("UnusedParameter")

package com.posthog.kmp

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostHogWasmJsTest {
    private lateinit var fakePostHog: PostHogJsApi

    @BeforeTest
    fun setUp() {
        fakePostHog = createFakePostHog()
        mockPostHogWasmJs = fakePostHog
        currentConfig = null
    }

    @AfterTest
    fun tearDown() {
        mockPostHogWasmJs = null
        currentConfig = null
    }

    @Test
    fun setupDelegatesConfigurationToPostHogJs() {
        PostHog.setup(
            PostHogConfig("phc_test") {
                host = "https://example.com"
                debug = true
                captureScreenViews = true
                preloadFeatureFlags = false
                optOut = true
                personProfiles = PersonProfiles.ALWAYS
                sessionReplay { captureLogs = true }
                autocapture = true
                errorTracking { autoCapture = true }
                evaluationContexts = listOf("web", "checkout")
                surveys = false
            },
            PostHogContext()
        )

        assertEquals("phc_test", readString(fakePostHog, "apiKey"))
        assertEquals("https://example.com", readNestedString(fakePostHog, "options", "api_host"))
        assertTrue(readNestedBoolean(fakePostHog, "options", "debug"))
        assertTrue(readNestedBoolean(fakePostHog, "options", "capture_pageview"))
        assertTrue(readNestedBoolean(fakePostHog, "options", "autocapture"))
        assertTrue(readNestedBoolean(fakePostHog, "options", "capture_exceptions"))
        assertTrue(readNestedBoolean(fakePostHog, "options", "advanced_disable_feature_flags_on_first_load"))
        assertTrue(readNestedBoolean(fakePostHog, "options", "disable_surveys"))
        assertEquals("always", readNestedString(fakePostHog, "options", "person_profiles"))
        assertTrue(readDeepBoolean(fakePostHog, "options", "session_recording", "captureLogs"))
        assertTrue(readBoolean(fakePostHog, "optedOut"))
        assertEquals("posthog-kmp", readString(fakePostHog, "sdkName"))
        assertEquals("web,checkout", readEvaluationContexts(fakePostHog))
    }

    @Test
    fun setupMapsMaskFlagsToSessionRecordingIndependently() {
        for (text in listOf(false, true)) {
            for (images in listOf(false, true)) {
                fakePostHog = createFakePostHog()
                mockPostHogWasmJs = fakePostHog
                currentConfig = null

                PostHog.setup(
                    PostHogConfig("phc_test") {
                        sessionReplay {
                            maskAllTextInputs = text
                            maskAllImages = images
                        }
                    },
                    PostHogContext()
                )

                assertEquals(
                    text,
                    readDeepBoolean(fakePostHog, "options", "session_recording", "maskAllInputs"),
                    "text=$text images=$images"
                )
                assertEquals(
                    images,
                    readDeepBoolean(fakePostHog, "options", "session_recording", "maskAllImages"),
                    "text=$text images=$images"
                )
            }
        }
    }

    @Test
    fun setupOmitsUnsetNetworkCaptureOptionsSoProjectSettingsControlThem() {
        PostHog.setup(
            PostHogConfig("phc_test") {
                sessionReplay {}
            },
            PostHogContext()
        )

        val options = readNestedObject(fakePostHog, "options")
        assertFalse(hasJsProperty(options, "capture_performance"))
        assertFalse(hasDeepJsProperty(options, "session_recording", "recordHeaders"))
        assertFalse(hasDeepJsProperty(options, "session_recording", "recordBody"))
        assertFalse(hasDeepJsProperty(options, "session_recording", "networkCaptureConfig"))
        assertFalse(hasDeepJsProperty(options, "session_recording", "maskCapturedNetworkRequestFn"))
    }

    @Test
    fun setupMapsNetworkCaptureOptionsWithoutLegacyNetworkCaptureConfig() {
        for (telemetry in listOf(false, true)) {
            for (headers in listOf(false, true)) {
                for (bodies in listOf(false, true)) {
                    fakePostHog = createFakePostHog()
                    mockPostHogWasmJs = fakePostHog
                    currentConfig = null

                    PostHog.setup(
                        PostHogConfig("phc_test") {
                            sessionReplay {
                                captureNetworkTelemetry = telemetry
                                captureNetworkHeaders = headers
                                captureNetworkBodies = bodies
                            }
                        },
                        PostHogContext()
                    )

                    val caseLabel = "telemetry=$telemetry headers=$headers bodies=$bodies"
                    assertDeepBoolean(fakePostHog, "options", "capture_performance", "network_timing", telemetry, caseLabel)
                    assertDeepBoolean(fakePostHog, "options", "session_recording", "recordHeaders", telemetry && headers, caseLabel)
                    assertDeepBoolean(fakePostHog, "options", "session_recording", "recordBody", telemetry && bodies, caseLabel)
                    assertFalse(
                        hasDeepJsProperty(readNestedObject(fakePostHog, "options"), "session_recording", "networkCaptureConfig"),
                        "networkCaptureConfig is not a valid posthog-js option"
                    )
                    assertFalse(
                        hasDeepJsProperty(readNestedObject(fakePostHog, "options"), "session_recording", "maskCapturedNetworkRequestFn"),
                        "maskCapturedNetworkRequestFn must stay unset so default body scrubbing stays active"
                    )
                }
            }
        }
    }

    @Test
    fun setupDisablesHeadersAndBodiesWhenCaptureNetworkTelemetryIsFalse() = verifyTelemetryFalseDisablesHeadersAndBodies()

    @Test
    fun setupBridgesMaskCapturedNetworkRequestFn() {
        var observed: CapturedNetworkRequest? = null
        PostHog.setup(
            PostHogConfig("phc_test") {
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
                            responseBody = request.responseBody,
                            timestamp = request.timestamp,
                            duration = request.duration,
                            transferSize = request.transferSize
                        )
                        if (request.url.contains("/drop")) {
                            null
                        } else {
                            request.apply {
                                url = "https://api.example.com/redacted"
                                requestHeaders?.set("x-masked", "yes")
                                responseHeaders = null
                                requestBody = """{"safe":true}"""
                                responseBody = null
                            }
                        }
                    }
                }
            },
            PostHogContext()
        )

        val result = assertNotNull(invokeMaskCapturedNetworkRequest(fakePostHog))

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

        assertEquals("https://api.example.com/redacted", readJsString(result, "name"))
        assertEquals("POST", readJsString(result, "method"))
        assertEquals(201.0, readJsNumber(result, "status"))
        assertEquals("resource", readJsString(result, "entryType"))
        assertEquals(12.5, readJsNumber(result, "startTime"))
        assertEquals(1_760_000_000_000.0, readJsNumber(result, "timestamp"))
        assertEquals(40.75, readJsNumber(result, "duration"), "untouched fractional duration must be preserved verbatim")
        assertEquals(512.0, readJsNumber(result, "transferSize"))
        assertEquals("yes", readDeepJsString(result, "requestHeaders", "x-masked"))
        assertFalse(hasJsProperty(result, "responseHeaders"))
        assertEquals("""{"safe":true}""", readJsString(result, "requestBody"))
        assertFalse(hasJsProperty(result, "responseBody"))
        assertNull(invokeMaskCapturedNetworkRequestDrop(fakePostHog))
        assertNull(invokeMaskCapturedNetworkRequestNull(fakePostHog))

        val initial = assertNotNull(invokeMaskCapturedNetworkRequestInitial(fakePostHog))
        val initialObserved = assertNotNull(observed)
        assertNull(initialObserved.statusCode)
        assertNull(initialObserved.requestHeaders)
        assertNull(initialObserved.timestamp)
        assertNull(initialObserved.duration)
        assertNull(initialObserved.transferSize)
        assertEquals("https://api.example.com/redacted", readJsString(initial, "name"))
        assertTrue(readJsBoolean(initial, "isInitial"))
        assertFalse(hasJsProperty(initial, "method"))
        assertFalse(hasJsProperty(initial, "status"))
        assertFalse(hasJsProperty(initial, "requestHeaders"))
    }

    @Test
    fun maskCapturedNetworkRequestFnMutatesAndClearsTimingFields() {
        PostHog.setup(
            PostHogConfig("phc_test") {
                sessionReplay {
                    maskCapturedNetworkRequest = { request ->
                        request.apply {
                            timestamp = 1_760_000_000_500L
                            duration = 250L
                            transferSize = 1024L
                        }
                    }
                }
            },
            PostHogContext()
        )
        val mutated = assertNotNull(invokeMaskCapturedNetworkRequest(fakePostHog))
        assertEquals("number", jsPropertyTypeOf(mutated, "timestamp"))
        assertEquals("number", jsPropertyTypeOf(mutated, "duration"))
        assertEquals("number", jsPropertyTypeOf(mutated, "transferSize"))
        assertEquals(1_760_000_000_500.0, readJsNumber(mutated, "timestamp"))
        assertEquals(250.0, readJsNumber(mutated, "duration"))
        assertEquals(1024.0, readJsNumber(mutated, "transferSize"))

        fakePostHog = createFakePostHog()
        mockPostHogWasmJs = fakePostHog
        currentConfig = null
        PostHog.setup(
            PostHogConfig("phc_test") {
                sessionReplay {
                    maskCapturedNetworkRequest = { request ->
                        request.apply {
                            timestamp = null
                            duration = null
                            transferSize = null
                        }
                    }
                }
            },
            PostHogContext()
        )
        val cleared = assertNotNull(invokeMaskCapturedNetworkRequest(fakePostHog))
        assertEquals(1_760_000_000_000.0, readJsNumber(cleared, "timestamp"))
        assertFalse(hasJsProperty(cleared, "duration"))
        assertFalse(hasJsProperty(cleared, "transferSize"))
    }

    @Test
    fun maskCapturedNetworkRequestFnReadsResponseStatusAndPreservesSentinels() = verifyResponseStatusSentinels()

    @Test
    fun maskCapturedNetworkRequestFnRedactsAndRewritesResponseStatus() = verifyResponseStatusRedaction()

    @Test
    fun maskCapturedNetworkRequestFnCatchesNonInitialThrowsAndPropagatesInitial() {
        fakePostHog = setupWasmMaskCallback(maskCallback = throwingWasmMask("boom"))
        assertNull(invokeMaskEntry(fakePostHog, makePageUrlEntry()))
        assertNull(invokeMaskEntry(fakePostHog, makeRequestEntryWithIsInitialFalse()))
        assertNull(invokeMaskEntry(fakePostHog, makeRequestEntryWithNumericIsInitial()))
        assertNull(invokeMaskEntry(fakePostHog, makeRequestEntryWithStringIsInitial()))
        assertTrue(invokeMaskEntryCatchesThrow(fakePostHog, makeInitialNavigationEntry()))
    }

    @Test
    fun maskCapturedNetworkRequestFnLogsOncePerSetupOnlyInDebug() = verifyMaskFailureLogOnce()

    @Test
    fun setupMapsBeforeSendToPostHogJs() {
        PostHog.setup(
            PostHogConfig("phc_test") {
                beforeSend = listOf(
                    PostHogBeforeSend {
                        it.copy {
                            this.event = "sanitized"
                            distinctId = "anonymous"
                            properties = it.properties - "email"
                        }
                    }
                )
            },
            PostHogContext()
        )

        val result = assertNotNull(invokeBeforeSend(fakePostHog))

        assertEquals("sanitized", readJsString(result, "event"))
        assertEquals("anonymous", readDeepJsString(result, "properties", "distinct_id"))
        assertEquals("paid", readDeepJsString(result, "properties", "plan"))
        assertFalse(hasDeepJsProperty(result, "properties", "email"))
        assertTrue(hasDeepJsProperty(result, "properties", "nullable"))
        assertTrue(isDeepJsNull(result, "properties", "nullable"))
        assertEquals("two", readDeepJsArrayString(result, "properties", "nested", 1, 0))
        assertEquals(0.0, readDeepJsDateTime(result, "properties", "date"))
        assertNull(invokeBeforeSendWithoutDistinctId(fakePostHog))
        assertNull(invokeBeforeSendWithoutEvent(fakePostHog))
    }

    @Test
    fun beforeSendContainsCallbackExceptions() {
        var sentinelCalled = false
        PostHog.setup(
            PostHogConfig("phc_test") {
                beforeSend = listOf(
                    PostHogBeforeSend { it.copy { this.event = "transformed" } },
                    PostHogBeforeSend { throw IllegalStateException("failed") },
                    PostHogBeforeSend {
                        sentinelCalled = true
                        it
                    }
                )
            },
            PostHogContext()
        )

        assertNull(invokeBeforeSend(fakePostHog))
        assertFalse(sentinelCalled)
    }

    @Test
    fun beforeSendContainsPropertyConversionExceptions() {
        var callbackCalled = false
        PostHog.setup(
            PostHogConfig("key") {
                beforeSend = listOf(PostHogBeforeSend {
                    callbackCalled = true
                    it
                })
            },
            PostHogContext()
        )

        assertNull(invokeBeforeSendWithThrowingGetter(fakePostHog))
        assertFalse(callbackCalled)
    }

    @Test
    fun captureDropsNullPropertyKeys() {
        PostHog.capture("checkout", mapOf("keep" to true, "drop" to null))
        assertTrue(readNestedBoolean(fakePostHog, "properties", "keep"))
        assertFalse(hasNestedProperty(fakePostHog, "properties", "drop"))
    }

    @Test
    fun captureConvertsPropertiesGroupsAndTimestamp() {
        PostHog.capture(
            event = "checkout",
            properties = mapOf(
                "currency" to "USD",
                "amount" to 42,
                "nested" to mapOf("source" to "wasm"),
                "items" to listOf("one", "two")
            ),
            options = CaptureOptions {
                groups = mapOf("company" to "posthog")
                timestamp = 1_700_000_000_000
            }
        )

        assertEquals("checkout", readString(fakePostHog, "event"))
        assertEquals("USD", readNestedString(fakePostHog, "properties", "currency"))
        assertEquals(42.0, readNestedNumber(fakePostHog, "properties", "amount"))
        assertEquals("wasm", readDeepString(fakePostHog, "properties", "nested", "source"))
        assertEquals("two", readArrayString(fakePostHog, "properties", "items", 1))
        assertEquals("posthog", readDeepString(fakePostHog, "properties", "\$groups", "company"))
        assertEquals(1_700_000_000_000.0, readTimestamp(fakePostHog))
        assertEquals("2023-11-14T22:13:20.000Z", readTimestampIso(fakePostHog))
    }

    @Test
    fun captureSerializesSetsAsArrays() {
        PostHog.capture("checkout", mapOf("tags" to setOf("a"), "nested" to mapOf("ids" to setOf(1))))

        assertEquals("""["a"]""", readPropertyJson(fakePostHog, "tags"))
        assertEquals("""{"ids":[1]}""", readPropertyJson(fakePostHog, "nested"))
    }

    @Test
    fun featureFlagResultsAreConvertedToCommonModels() {
        val result = PostHog.getFeatureFlagResult("checkout-flow", sendFeatureFlagEvent = false)
        val allResults = PostHog.getAllFeatureFlags()

        assertNotNull(result)
        assertEquals("checkout-flow", result.key)
        assertTrue(result.enabled)
        assertEquals("test", result.variant)
        assertEquals(mapOf("color" to "blue"), result.payload)
        assertFalse(readNestedBoolean(fakePostHog, "featureFlagOptions", "send_event"))
        assertEquals(result, allResults["checkout-flow"])
    }

    @Test
    fun screenCapturesScreenEventWithName() {
        PostHog.screen(screenName = "Checkout", properties = mapOf("section" to "demo"))

        assertEquals("\$screen", readString(fakePostHog, "event"))
        assertEquals("Checkout", readNestedString(fakePostHog, "properties", "\$screen_name"))
        assertEquals("demo", readNestedString(fakePostHog, "properties", "section"))
    }

    @Test
    fun screenNameWinsOverProperty() {
        PostHog.screen(screenName = "Checkout", properties = mapOf("\$screen_name" to "Override"))

        assertEquals("Checkout", readNestedString(fakePostHog, "properties", "\$screen_name"))
    }

    @Test
    fun identifyRoutesDistinctIdAndProperties() {
        PostHog.identify(
            distinctId = "user_42",
            userProperties = mapOf("plan" to "scale"),
            userPropertiesSetOnce = mapOf("signup_source" to "wasm")
        )

        assertEquals("user_42", readString(fakePostHog, "distinctId"))
        assertEquals("scale", readNestedString(fakePostHog, "userProperties", "plan"))
        assertEquals("wasm", readNestedString(fakePostHog, "userPropertiesSetOnce", "signup_source"))
    }

    @Test
    fun flushDrainsRequestAndRetryQueues() {
        PostHog.flush()

        assertTrue(readBoolean(fakePostHog, "requestQueueUnloaded"))
        assertTrue(readBoolean(fakePostHog, "retryQueueUnloaded"))
    }

    @Test
    fun reloadFeatureFlagsCallbackIgnoresStaleImmediateFire() {
        val results = mutableListOf<PostHogFeatureFlagsLoaded>()

        PostHog.reloadFeatureFlags { results.add(it) }

        assertEquals(0, results.size, "registration must not deliver stale flags")
        assertEquals(1.0, readNumber(fakePostHog, "reloadCount"))
        assertFalse(readBoolean(fakePostHog, "unsubscribed"))

        notifyFeatureFlags(fakePostHog)
        assertEquals(mapOf<String, Any>("beta" to "test"), results.single().variants)
        assertTrue(results.single().errorsLoading)
        assertTrue(readBoolean(fakePostHog, "unsubscribed"))

        notifyFeatureFlags(fakePostHog)
        assertEquals(1, results.size, "an already queued notification must not fire twice")
    }

    @Test
    fun reloadFeatureFlagsCallbackBeforeSetupReportsError() {
        markUnloaded(fakePostHog)
        val results = mutableListOf<PostHogFeatureFlagsLoaded>()

        PostHog.reloadFeatureFlags { results.add(it) }

        assertTrue(results.single().errorsLoading)
        assertFalse(hasFlagsCallback(fakePostHog))
    }

    @Test
    fun onFeatureFlagsRegisteredBeforeSetupAttachesAtSetup() {
        markUnloaded(fakePostHog)
        val results = mutableListOf<PostHogFeatureFlagsLoaded>()
        val subscription = PostHog.onFeatureFlags { results.add(it) }
        assertFalse(hasFlagsCallback(fakePostHog))

        PostHog.setup(PostHogConfig("phc_test"), PostHogContext())
        notifyFeatureFlags(fakePostHog)
        assertEquals(listOf(listOf("stale"), listOf("beta")), results.map { it.flags })

        subscription.unsubscribe()
        subscription.unsubscribe()
        assertTrue(readBoolean(fakePostHog, "unsubscribed"))
    }

    @Test
    fun onFeatureFlagsReadsLatestLoadErrorsWhenContextIsMissing() {
        // Like posthog-js: each load stores its errors, and a new listener gets cached flags without a context
        fun lateListenerErrorsLoading(errors: String): Boolean {
            setFeatureFlagErrors(fakePostHog, errors)
            val results = mutableListOf<PostHogFeatureFlagsLoaded>()
            PostHog.onFeatureFlags { results.add(it) }
            return results.single().errorsLoading
        }

        assertFalse(lateListenerErrorsLoading(""))
        assertTrue(lateListenerErrorsLoading("connection_error"), "a failed load must reach a late listener")
        assertTrue(lateListenerErrorsLoading("quota_limited"), "a quota-limited load fires no callback but still failed")
        assertFalse(lateListenerErrorsLoading("errors_while_computing_flags"), "posthog-js reports this load with errorsLoading = false")
    }

    @Test
    fun eventOptionsAreSentAsLegacyPropertiesThatWin() {
        PostHog.capture(
            "checkout",
            mapOf("\$cookieless_mode" to false),
            CaptureOptions { eventOptions = mapOf(PostHogEventOptions.COOKIELESS_MODE to true, PostHogEventOptions.PRODUCT_TOUR_ID to "tour") }
        )

        assertTrue(readNestedBoolean(fakePostHog, "properties", "\$cookieless_mode"))
        assertEquals("tour", readNestedString(fakePostHog, "properties", "\$product_tour_id"))
    }

    @Test
    fun captureAiSendsNothingAndReturnsNull() {
        assertNull(PostHog.captureAi("\$ai_generation"))
        assertFalse(hasProperty(fakePostHog, "event"))
    }

    @Test
    fun registerOptionsRegistersLegacyProperties() {
        PostHog.registerOptions(mapOf(PostHogEventOptions.DISABLE_SKEW_CORRECTION to true))
        PostHog.unregisterOptions("disable_skew_correction")

        assertTrue(readNestedBoolean(fakePostHog, "registered", "\$ignore_sent_at"))
        assertEquals("\$ignore_sent_at", readString(fakePostHog, "unregisteredKey"))
    }

    @Test
    fun propertiesForFlagsRouteToPostHogJs() {
        PostHog.setPersonPropertiesForFlags(mapOf("plan" to "pro", "drop" to null), reloadFeatureFlags = false)
        PostHog.setGroupPropertiesForFlags("company", mapOf("plan" to "enterprise"))
        PostHog.resetGroupPropertiesForFlags()

        assertEquals("pro", readDeepString(fakePostHog, "personForFlags", "properties", "plan"))
        assertFalse(hasNestedProperty(readNestedObject(fakePostHog, "personForFlags"), "properties", "drop"))
        assertFalse(readNestedBoolean(fakePostHog, "personForFlags", "reload"))
        assertTrue(readNestedBoolean(fakePostHog, "groupForFlags", "reload"))
        assertEquals("all", readString(fakePostHog, "resetGroupType"))
        assertEquals(1.0, readNumber(fakePostHog, "reloadCount"))
    }

    @Test
    fun emptyVariantResultReadsAsDisabled() {
        assertFalse(assertNotNull(PostHog.getFeatureFlagResult("empty")).enabled)
    }

    @Test
    fun getAllFeatureFlagsReturnsEmptyMapWhenFlagsAreUnavailable() {
        mockPostHogWasmJs = createUninitializedFakePostHog()

        assertEquals(emptyMap(), PostHog.getAllFeatureFlags())
    }

    @Test
    fun getDistinctIdReturnsNullWhenUnavailable() {
        mockPostHogWasmJs = createUninitializedFakePostHog()

        assertEquals(null, PostHog.getDistinctId())
    }

    @Test
    fun unknownFeatureFlagReturnsNoResult() {
        mockPostHogWasmJs = createUninitializedFakePostHog()
        assertNull(PostHog.getFeatureFlagResult("missing"))
    }

    @Test
    fun featureFlagConfiguredEventOptionIsForwarded() {
        currentConfig = PostHogConfig("key") { sendFeatureFlagEvent = false }
        assertFalse(PostHog.isFeatureEnabled("disabled", defaultValue = true))
        assertFalse(readNestedBoolean(fakePostHog, "featureFlagOptions", "send_event"))
        assertFalse(PostHog.isFeatureEnabled("disabled", sendFeatureFlagEvent = true))
        assertTrue(readNestedBoolean(fakePostHog, "featureFlagOptions", "send_event"), "per-call override")
        assertEquals("blue", PostHog.getFeatureFlag("checkout"))
        assertFalse(readNestedBoolean(fakePostHog, "featureFlagOptions", "send_event"))
    }

    @Test
    fun identityAndPrivacyGettersReturnNativeValues() {
        assertEquals("user-42", PostHog.getDistinctId())
        assertEquals("anon-42", PostHog.getAnonymousId())
        assertEquals("session-42", PostHog.getSessionId())
        assertFalse(PostHog.isOptedOut())
        PostHog.optOut()
        assertTrue(PostHog.isOptedOut())
        PostHog.optIn()
        assertFalse(PostHog.isOptedOut())
    }

    @Test
    fun captureExceptionPreservesTypeMessageAndStack() {
        PostHog.captureException(IllegalStateException("checkout blew up"))

        assertEquals("IllegalStateException", readNestedString(fakePostHog, "capturedError", "name"))
        assertEquals("checkout blew up", readNestedString(fakePostHog, "capturedError", "message"))
        assertTrue(readNestedString(fakePostHog, "capturedError", "stack").isNotEmpty())
    }

    @Test
    fun optOutOptInAndResetRouteToPostHogJs() {
        PostHog.optOut()
        assertTrue(readBoolean(fakePostHog, "optedOut"))

        PostHog.optIn()
        assertTrue(readBoolean(fakePostHog, "optedIn"))

        PostHog.reset()
        assertEquals(1.0, readNumber(fakePostHog, "resetCalls"))
    }
}

private fun createFakePostHog(): PostHogJsApi = js(
    """(() => {
        const fake = {
            __loaded: true,
            init(apiKey, options) {
                this.apiKey = apiKey;
                this.options = options;
                this.__loaded = true;
                return this;
            },
            _overrideSDKInfo(sdkName, sdkVersion) {
                this.sdkName = sdkName;
                this.sdkVersion = sdkVersion;
            },
            optedOut: false,
            opt_out_capturing() { this.optedOut = true; },
            opt_in_capturing() { this.optedIn = true; this.optedOut = false; },
            has_opted_out_capturing() { return this.optedOut; },
            get_distinct_id() { return 'user-42'; },
            get_property(key) { return key === '${'$'}device_id' ? 'anon-42' : undefined; },
            get_session_id() { return 'session-42'; },
            isFeatureEnabled(key, options) {
                this.featureFlagOptions = options;
                return key === 'disabled' ? false : undefined;
            },
            getFeatureFlag(key, options) {
                this.featureFlagOptions = options;
                return key === 'checkout' ? 'blue' : undefined;
            },
            reset() { this.resetCalls = (this.resetCalls || 0) + 1; },
            register(properties) { this.registered = properties; },
            unregister(key) { this.unregisteredKey = key; },
            capture(event, properties, options) {
                this.event = event;
                this.properties = properties;
                this.captureOptions = options;
            },
            identify(distinctId, userProperties, userPropertiesSetOnce) {
                this.distinctId = distinctId;
                this.userProperties = userProperties;
                this.userPropertiesSetOnce = userPropertiesSetOnce;
            },
            unsubscribed: false,
            onFeatureFlags(callback) {
                this.flagsCallback = callback;
                this.unsubscribed = false;
                callback(['stale'], { stale: true });
                return () => { this.unsubscribed = true; };
            },
            setPersonPropertiesForFlags(properties, reload) { this.personForFlags = { properties, reload }; },
            setGroupPropertiesForFlags() { throw new Error('turns on person processing'); },
            resetGroupPropertiesForFlags(groupType) { this.resetGroupType = groupType == null ? 'all' : groupType; },
            reloadFeatureFlags() {
                this.reloadCount = (this.reloadCount || 0) + 1;
            },
            getFeatureFlagResult(key, options) {
                this.featureFlagOptions = options;
                if (key === 'empty') return { key: key, enabled: true, variant: '' };
                return { key: key, enabled: true, variant: 'test', payload: { color: 'blue' } };
            },
            getAllFeatureFlags() {
                return [{ key: 'checkout-flow', enabled: true, variant: 'test', payload: { color: 'blue' } }];
            },
            captureException(error, additionalProperties) {
                this.capturedError = error;
                this.capturedErrorProperties = additionalProperties;
            }
        };
        fake.featureFlags = { setGroupPropertiesForFlags(properties, reload) { fake.groupForFlags = { properties, reload }; } };
        fake._requestQueue = { unload() { fake.requestQueueUnloaded = true; } };
        fake._retryQueue = { unload() { fake.retryQueueUnloaded = true; } };
        return fake;
    })()"""
)

private fun createUninitializedFakePostHog(): PostHogJsApi = js(
    "({ getAllFeatureFlags() { return undefined; }, get_distinct_id() { return undefined; }, getFeatureFlagResult() { return undefined; } })"
)

private fun readString(target: PostHogJsApi, key: String): String = js("target[key]")
private fun readBoolean(target: PostHogJsApi, key: String): Boolean = js("target[key]")
private fun readNumber(target: PostHogJsApi, key: String): Double = js("target[key]")
private fun readNestedObject(target: PostHogJsApi, key: String): PostHogJsApi = js("target[key]")
private fun readNestedString(target: PostHogJsApi, parent: String, key: String): String = js("target[parent][key]")
private fun readNestedBoolean(target: PostHogJsApi, parent: String, key: String): Boolean = js("target[parent][key]")
private fun readNestedNumber(target: PostHogJsApi, parent: String, key: String): Double = js("target[parent][key]")
private fun readDeepString(target: PostHogJsApi, parent: String, child: String, key: String): String = js("target[parent][child][key]")
private fun readDeepBoolean(target: PostHogJsApi, parent: String, child: String, key: String): Boolean = js("target[parent][child][key]")
private fun readArrayString(target: PostHogJsApi, parent: String, child: String, index: Int): String = js("target[parent][child][index]")
private fun readPropertyJson(target: PostHogJsApi, key: String): String = js("JSON.stringify(target.properties[key])")
private fun readTimestamp(target: PostHogJsApi): Double = js("target.captureOptions.timestamp.getTime()")
private fun readTimestampIso(target: PostHogJsApi): String = js("target.captureOptions.timestamp.toISOString()")
private fun invokeBeforeSend(target: PostHogJsApi): JsAny? = js(
    "target.options.before_send({ event: 'checkout', properties: { distinct_id: 'user-1', " +
        "email: 'person@example.com', plan: 'paid', nullable: null, nested: [['one'], ['two']], " +
        "date: new Date(0) } })"
)
private fun invokeBeforeSendWithoutDistinctId(target: PostHogJsApi): JsAny? =
    js("target.options.before_send({ event: 'checkout', properties: {} })")
private fun invokeBeforeSendWithoutEvent(target: PostHogJsApi): JsAny? =
    js("target.options.before_send({ properties: { distinct_id: 'user-1' } })")
private fun readJsString(target: JsAny, key: String): String = js("target[key]")
private fun readJsBoolean(target: JsAny, key: String): Boolean = js("target[key]")
private fun readJsNumber(target: JsAny, key: String): Double = js("target[key]")
private fun jsPropertyTypeOf(target: JsAny, key: String): String = js("typeof target[key]")
private fun hasJsProperty(target: JsAny, key: String): Boolean =
    js("Object.prototype.hasOwnProperty.call(target, key)")
private fun invokeMaskCapturedNetworkRequest(target: PostHogJsApi): JsAny? = js(
    "target.options.session_recording.maskCapturedNetworkRequestFn({ " +
        "name: 'https://api.example.com/users?token=1', method: 'POST', status: 201, " +
        "entryType: 'resource', startTime: 12.5, timestamp: 1760000000000, duration: 40.75, " +
        "transferSize: 512, isInitial: false, " +
        "requestHeaders: { 'content-type': 'application/json', authorization: 'redacted' }, " +
        "responseHeaders: { 'x-trace': 'abc' }, " +
        "requestBody: '{\"secret\":1}', responseBody: '{\"ok\":true}' })"
)
private fun invokeMaskCapturedNetworkRequestDrop(target: PostHogJsApi): JsAny? =
    js("target.options.session_recording.maskCapturedNetworkRequestFn({ name: 'https://api.example.com/drop', method: 'GET' })")
private fun invokeMaskCapturedNetworkRequestNull(target: PostHogJsApi): JsAny? =
    js("target.options.session_recording.maskCapturedNetworkRequestFn(null)")
private fun invokeMaskCapturedNetworkRequestInitial(target: PostHogJsApi): JsAny? = js(
    "target.options.session_recording.maskCapturedNetworkRequestFn(" +
        "{ name: 'https://api.example.com/init', entryType: 'navigation', isInitial: true, " +
        "status: NaN, requestHeaders: ['not-a-map'], timestamp: NaN, duration: Infinity, transferSize: -Infinity })"
)
private fun verifyResponseStatusSentinels() {
    val observedStatuses = mutableListOf<Int?>()
    val fake = setupWasmMaskCallback { request ->
        observedStatuses.add(request.statusCode)
        request
    }
    val cases = listOf(
        Triple(makeObserverStatusEntry(404), null, 404.0),
        Triple(makeObserverStatusWithUndefinedEntry(404), null, 404.0),
        Triple(makeObserverStatusWithUndefinedEntry(0), null, 0.0),
        Triple(makeFetchStatusEntry(0, 0), 0.0, 0.0),
        Triple(makeFetchStatusEntry(0, 200), 0.0, null),
        Triple(makeFetchStatusEntry(503, 200), 503.0, null),
        Triple(makeObserverNanResponseStatusEntry(), null, null),
    )
    for ((entry, expectedStatus, expectedResponseStatus) in cases) {
        val result = assertNotNull(invokeMaskEntry(fake, entry))
        assertOptionalJsNumber(result, "status", expectedStatus)
        assertOptionalJsNumber(result, "responseStatus", expectedResponseStatus)
    }
    assertEquals(listOf(404, 404, null, null, null, 503, null), observedStatuses)
}

private fun verifyResponseStatusRedaction() {
    val clearedObserved = mutableListOf<Int?>()
    val clearFake = setupWasmMaskCallback { request ->
        clearedObserved.add(request.statusCode)
        request.apply { statusCode = null }
    }
    val observerCleared = assertNotNull(invokeMaskEntry(clearFake, makeObserverStatusEntry(404)))
    assertOptionalJsNumber(observerCleared, "status", null)
    assertOptionalJsNumber(observerCleared, "responseStatus", null)
    val fetchCleared = assertNotNull(invokeMaskEntry(clearFake, makeFetchStatusEntry(200, 200)))
    assertOptionalJsNumber(fetchCleared, "status", null)
    assertOptionalJsNumber(fetchCleared, "responseStatus", null)
    assertEquals<List<Int?>>(listOf(404, 200), clearedObserved)

    val rewriteFake = setupWasmMaskCallback { request -> request.apply { statusCode = 299 } }
    val fetchRewritten = assertNotNull(invokeMaskEntry(rewriteFake, makeFetchStatusEntry(200, 200)))
    assertOptionalJsNumber(fetchRewritten, "status", 299.0)
    assertOptionalJsNumber(fetchRewritten, "responseStatus", null)
}

private fun verifyMaskFailureLogOnce() {
    val capture = installConsoleErrorCapture()
    try {
        val debugFake = setupWasmMaskCallback(debug = true, maskCallback = throwingWasmMask("secret-boom"))
        assertNull(invokeMaskEntry(debugFake, makePageUrlEntry()))
        assertNull(invokeMaskEntry(debugFake, makeRequestEntryWithIsInitialFalse()))
        assertEquals(1, readCapturedErrorCount(capture))
        val logged = readCapturedError(capture, 0)
        assertEquals("[PostHog] maskCapturedNetworkRequest threw IllegalStateException; dropping network record.", logged)
        assertFalse(logged.contains("secret-boom"))

        val reSetupFake = setupWasmMaskCallback(debug = true, maskCallback = throwingWasmMask("second-secret"))
        assertNull(invokeMaskEntry(reSetupFake, makePageUrlEntry()))
        assertEquals(2, readCapturedErrorCount(capture))

        val quietFake = setupWasmMaskCallback(debug = false, maskCallback = throwingWasmMask("quiet-secret"))
        assertNull(invokeMaskEntry(quietFake, makePageUrlEntry()))
        assertEquals(2, readCapturedErrorCount(capture))
    } finally {
        restoreConsoleErrorCapture(capture)
    }
}

private fun verifyTelemetryFalseDisablesHeadersAndBodies() {
    val telemetryOffOnly = setupWasmSessionReplay { captureNetworkTelemetry = false }
    assertDeepBoolean(telemetryOffOnly, "options", "capture_performance", "network_timing", false)
    assertDeepBoolean(telemetryOffOnly, "options", "session_recording", "recordHeaders", false)
    assertDeepBoolean(telemetryOffOnly, "options", "session_recording", "recordBody", false)

    val telemetryOffWithPayloads = setupWasmSessionReplay {
        captureNetworkTelemetry = false
        captureNetworkHeaders = true
        captureNetworkBodies = true
    }
    assertDeepBoolean(telemetryOffWithPayloads, "options", "capture_performance", "network_timing", false)
    assertDeepBoolean(telemetryOffWithPayloads, "options", "session_recording", "recordHeaders", false)
    assertDeepBoolean(telemetryOffWithPayloads, "options", "session_recording", "recordBody", false)

    val telemetryOnOnly = setupWasmSessionReplay { captureNetworkTelemetry = true }
    assertDeepBoolean(telemetryOnOnly, "options", "capture_performance", "network_timing", true)
    assertFalse(hasDeepJsProperty(readNestedObject(telemetryOnOnly, "options"), "session_recording", "recordHeaders"))
    assertFalse(hasDeepJsProperty(readNestedObject(telemetryOnOnly, "options"), "session_recording", "recordBody"))
}

private fun isDeepJsBoolean(target: PostHogJsApi, parent: String, child: String, key: String): Boolean =
    js("Object.prototype.hasOwnProperty.call(target[parent][child], key) && typeof target[parent][child][key] === 'boolean'")

private fun assertDeepBoolean(
    target: PostHogJsApi,
    parent: String,
    child: String,
    key: String,
    expected: Boolean,
    message: String? = null
) {
    assertTrue(isDeepJsBoolean(target, parent, child, key), message ?: "$parent.$child.$key must be an explicit boolean")
    assertEquals(expected, readDeepBoolean(target, parent, child, key), message)
}

private fun setupWasmSessionReplay(
    debug: Boolean = false,
    configure: SessionReplayConfig.Builder.() -> Unit
): PostHogJsApi {
    val fake = createFakePostHog()
    mockPostHogWasmJs = fake
    currentConfig = null
    PostHog.setup(
        PostHogConfig("phc_test") {
            this.debug = debug
            sessionReplay(configure)
        },
        PostHogContext()
    )
    return fake
}

private fun setupWasmMaskCallback(
    debug: Boolean = false,
    maskCallback: (CapturedNetworkRequest) -> CapturedNetworkRequest?
): PostHogJsApi = setupWasmSessionReplay(debug = debug) {
    maskCapturedNetworkRequest = maskCallback
}

private fun throwingWasmMask(message: String): (CapturedNetworkRequest) -> CapturedNetworkRequest? =
    { throw IllegalStateException(message) }

private fun assertOptionalJsNumber(target: JsAny, key: String, expected: Double?) {
    if (expected == null) assertFalse(hasJsProperty(target, key)) else assertEquals(expected, readJsNumber(target, key))
}

private fun invokeMaskEntry(target: PostHogJsApi, entry: JsAny): JsAny? =
    js("target.options.session_recording.maskCapturedNetworkRequestFn(entry)")
private fun invokeMaskEntryCatchesThrow(target: PostHogJsApi, entry: JsAny): Boolean = js(
    "(() => { try { target.options.session_recording.maskCapturedNetworkRequestFn(entry); " +
        "return false; } catch (e) { return true; } })()"
)
private fun makeObserverStatusEntry(responseStatus: Int): JsAny =
    js("({ name: 'https://api.example.com/obs', entryType: 'resource', responseStatus: responseStatus })")
private fun makeObserverStatusWithUndefinedEntry(responseStatus: Int): JsAny =
    js("({ name: 'https://api.example.com/obs-undef', entryType: 'resource', status: undefined, responseStatus: responseStatus })")
private fun makeObserverNanResponseStatusEntry(): JsAny =
    js("({ name: 'https://api.example.com/nan', entryType: 'resource', responseStatus: NaN })")
private fun makeFetchStatusEntry(status: Int, responseStatus: Int): JsAny =
    js("({ name: 'https://api.example.com/fetch', method: 'GET', status: status, responseStatus: responseStatus })")
private fun makePageUrlEntry(): JsAny =
    js("({ name: 'https://app.example.com/dashboard' })")
private fun makeRequestEntryWithIsInitialFalse(): JsAny =
    js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: false })")
private fun makeRequestEntryWithNumericIsInitial(): JsAny =
    js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: 1 })")
private fun makeRequestEntryWithStringIsInitial(): JsAny =
    js("({ name: 'https://api.example.com/req', method: 'GET', isInitial: 'true' })")
private fun makeInitialNavigationEntry(): JsAny =
    js("({ name: 'https://api.example.com/boom', entryType: 'navigation', isInitial: true })")
private fun installConsoleErrorCapture(): JsAny = js(
    """(() => {
        const original = console.error;
        const calls = [];
        console.error = (...args) => { calls.push(args.map(String).join(' | ')); };
        return { original, calls };
    })()"""
)
private fun restoreConsoleErrorCapture(capture: JsAny): Unit = js("{ console.error = capture.original; }")
private fun readCapturedErrorCount(capture: JsAny): Int = js("capture.calls.length")
private fun readCapturedError(capture: JsAny, index: Int): String = js("capture.calls[index]")
private fun readDeepJsString(target: JsAny, parent: String, key: String): String = js("target[parent][key]")
private fun hasDeepJsProperty(target: JsAny, parent: String, key: String): Boolean =
    js("Object.prototype.hasOwnProperty.call(target[parent], key)")
private fun isDeepJsNull(target: JsAny, parent: String, key: String): Boolean = js("target[parent][key] === null")
private fun readDeepJsArrayString(
    target: JsAny,
    parent: String,
    key: String,
    outerIndex: Int,
    innerIndex: Int
): String = js("target[parent][key][outerIndex][innerIndex]")
private fun readDeepJsDateTime(target: JsAny, parent: String, key: String): Double =
    js("target[parent][key].getTime()")
private fun invokeBeforeSendWithThrowingGetter(target: PostHogJsApi): JsAny? =
    js("target.options.before_send(new Proxy({ event: 'checkout' }, " +
        "{ get(target, key) { if (key === 'properties') throw Error('failed'); return target[key]; } }))")
private fun notifyFeatureFlags(target: PostHogJsApi): Unit =
    js("{ target.flagsCallback(['beta'], { beta: 'test', off: false }, { errorsLoading: true }); }")
/** Sets the errors posthog-js stores for its latest flag load; [errors] is comma-separated. */
private fun setFeatureFlagErrors(target: PostHogJsApi, errors: String): Unit = js(
    """{
        const stored = errors ? errors.split(',') : [];
        const getProperty = target.get_property;
        target.get_property = function (key) { return key === '${'$'}feature_flag_errors' ? stored : getProperty.call(target, key); };
    }"""
)
private fun markUnloaded(target: PostHogJsApi): Unit = js("{ target.__loaded = false; }")
private fun hasFlagsCallback(target: PostHogJsApi): Boolean = js("target.flagsCallback !== undefined")
private fun readEvaluationContexts(target: PostHogJsApi): String = js("target.options.evaluation_contexts.join(',')")
private fun hasNestedProperty(target: PostHogJsApi, parent: String, key: String): Boolean =
    js("Object.prototype.hasOwnProperty.call(target[parent], key)")
private fun hasProperty(target: PostHogJsApi, key: String): Boolean = js("key in target")
