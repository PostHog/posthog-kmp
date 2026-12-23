package com.posthog.kmp

import android.util.Log
import com.posthog.PostHogMaskCapturedNetworkRequest
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import com.posthog.android.replay.PostHogSessionReplayConfig

internal const val MISSING_APPLICATION_WARNING: String =
    "PostHog is disabled: PostHogContext() has no Application on Android. " +
        "Call PostHog.setup() with PostHogContext(application)."

/** Logs warnings that are shown even when `debug` is off. Replaced in tests. */
internal var androidWarningLogger: (String) -> Unit = { Log.w("PostHog", it) }

internal actual fun platformSetup(config: PostHogConfig, context: PostHogContext) {
    val application = context.application
    if (application == null) {
        androidWarningLogger(MISSING_APPLICATION_WARNING)
        // Stop an instance from an earlier setup too, so the SDK is disabled as the warning says.
        val previous = postHogInstance
        postHogInstance = null
        postHogNetworkBinding = null
        previous?.close()
        return
    }
    val previous = postHogInstance
    postHogInstance = null
    postHogNetworkBinding = null
    previous?.close()
    val instance = PostHogAndroid.with(application, config.toAndroidConfig())
    postHogNetworkBinding = PostHogNetworkBinding(
        instance = instance,
        captureNetworkTelemetry = config.sessionReplay?.captureNetworkTelemetry != false,
    )
    postHogInstance = instance
}

internal fun PostHogConfig.toAndroidConfig(): PostHogAndroidConfig {
    val config = this
    return PostHogAndroidConfig(config.projectToken, config.host).apply {
        sdkName = SDK_NAME
        sdkVersion = PostHogKmpVersion.VERSION

        debug = config.debug
        captureApplicationLifecycleEvents = config.captureApplicationLifecycleEvents
        captureScreenViews = config.captureScreenViews
        captureDeepLinks = config.captureDeepLinks
        capturePushNotificationSubscriptions = config.capturePushNotificationSubscriptions
        capturePushNotificationOpened = config.capturePushNotificationOpened
        surveys = config.surveys
        sendFeatureFlagEvent = config.sendFeatureFlagEvent
        preloadFeatureFlags = config.preloadFeatureFlags

        flushAt = config.flushAt
        flushIntervalSeconds = config.flushIntervalSeconds
        maxQueueSize = config.maxQueueSize
        maxBatchSize = config.maxBatchSize

        optOut = config.optOut
        evaluationContexts = config.evaluationContexts

        personProfiles = config.personProfiles.toCorePersonProfiles()
        configureErrorTracking(config.errorTracking)
        configureCaptureAi(config)
        configureBeforeSend(config)

        config.sessionReplay?.let { sessionConfig ->
            sessionReplay = sessionConfig.enabled
            sessionReplayConfig = PostHogSessionReplayConfig(
                maskAllTextInputs = sessionConfig.maskAllTextInputs,
                maskAllImages = sessionConfig.maskAllImages,
                captureLogcat = sessionConfig.captureLogcat,
                throttleDelayMs = sessionConfig.throttleDelayMs
            ).apply {
                verifyScreenshotMaskAlignment = sessionConfig.verifyScreenshotMaskAlignment
                captureNetworkHeaders = sessionConfig.captureNetworkHeaders
                captureNetworkBodies = sessionConfig.captureNetworkBodies
                maskCapturedNetworkRequest = sessionConfig.maskCapturedNetworkRequest?.toAndroidMaskCallback()
            }
        }
    }
}

private fun ((CapturedNetworkRequest) -> CapturedNetworkRequest?).toAndroidMaskCallback():
    PostHogMaskCapturedNetworkRequest = PostHogMaskCapturedNetworkRequest { nativeRequest ->
    val kmpRequest = CapturedNetworkRequest(
        url = nativeRequest.url,
        method = nativeRequest.method,
        statusCode = nativeRequest.statusCode,
        requestHeaders = nativeRequest.requestHeaders?.toMutableMap(),
        responseHeaders = nativeRequest.responseHeaders?.toMutableMap(),
        requestBody = nativeRequest.requestBody,
        responseBody = nativeRequest.responseBody,
        timestamp = nativeRequest.timestamp,
        duration = nativeRequest.duration,
        transferSize = nativeRequest.transferSize
    )
    val masked = this(kmpRequest) ?: return@PostHogMaskCapturedNetworkRequest null
    nativeRequest.apply {
        url = masked.url
        masked.method?.let { method = it }
        statusCode = masked.statusCode
        requestHeaders = masked.requestHeaders?.toMutableMap()
        responseHeaders = masked.responseHeaders?.toMutableMap()
        requestBody = masked.requestBody
        responseBody = masked.responseBody
        masked.timestamp?.let { timestamp = it }
        masked.duration?.let { duration = it }
        transferSize = masked.transferSize
    }
}
