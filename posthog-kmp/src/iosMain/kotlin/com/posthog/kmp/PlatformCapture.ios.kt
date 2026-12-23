@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.posthog.kmp

import kotlin.concurrent.atomics.AtomicBoolean
import platform.Foundation.NSLog
import platform.Foundation.NSNumber
import platform.Foundation.numberWithInt
import platform.Foundation.numberWithLongLong
import swiftPMImport.com.posthog.posthog.kmp.PostHogCapturedNetworkRequest as NativeCapturedNetworkRequest
import swiftPMImport.com.posthog.posthog.kmp.PostHogConfig as NativePostHogConfig
import swiftPMImport.com.posthog.posthog.kmp.PostHogSessionReplayCaptureMethodGpu
import swiftPMImport.com.posthog.posthog.kmp.PostHogSessionReplayCaptureMethodStandard

internal actual fun NativePostHogConfig.configurePlatformCapture(config: PostHogConfig) {
    captureElementInteractions = config.autocapture
    surveys = config.surveys
    val sessionConfig = config.sessionReplay
    if (sessionConfig?.enabled == true) {
        sessionReplay = true
        sessionReplayConfig.maskAllTextInputs = sessionConfig.maskAllTextInputs
        sessionReplayConfig.maskAllImages = sessionConfig.maskAllImages
        sessionReplayConfig.captureNetworkTelemetry = sessionConfig.captureNetworkTelemetry
        sessionReplayConfig.captureNetworkHeaders = sessionConfig.captureNetworkHeaders
        sessionReplayConfig.captureNetworkBodies = sessionConfig.captureNetworkBodies
        sessionConfig.maskCapturedNetworkRequest?.let { maskCallback ->
            val debug = config.debug
            val failureLogged = AtomicBoolean(false)
            sessionReplayConfig.maskCapturedNetworkRequest = { nativeRequest ->
                processMaskCapturedNetworkRequest(
                    nativeRequest = nativeRequest,
                    maskCallback = maskCallback,
                    debug = debug,
                    failureLogged = failureLogged
                )
            }
        }
        sessionReplayConfig.captureLogs = sessionConfig.captureLogs
        sessionReplayConfig.throttleDelay = sessionConfig.throttleDelayMs / 1000.0
        sessionReplayConfig.captureMethod = when (sessionConfig.iosCaptureMethod) {
            IosCaptureMethod.STANDARD -> PostHogSessionReplayCaptureMethodStandard
            IosCaptureMethod.GPU -> PostHogSessionReplayCaptureMethodGpu
        }
    }
}

private fun processMaskCapturedNetworkRequest(
    nativeRequest: NativeCapturedNetworkRequest?,
    maskCallback: (CapturedNetworkRequest) -> CapturedNetworkRequest?,
    debug: Boolean,
    failureLogged: AtomicBoolean
): NativeCapturedNetworkRequest? {
    nativeRequest ?: return null
    return try {
        val kmpRequest = CapturedNetworkRequest(
            url = nativeRequest.url,
            method = nativeRequest.method,
            statusCode = nativeRequest.statusCode?.intValue,
            requestHeaders = nativeRequest.requestHeaders.toStringMutableMap(),
            responseHeaders = nativeRequest.responseHeaders.toStringMutableMap(),
            requestBody = nativeRequest.requestBody,
            responseBody = nativeRequest.responseBody,
            timestamp = nativeRequest.timestamp,
            duration = nativeRequest.duration?.longLongValue,
            transferSize = nativeRequest.transferSize?.longLongValue
        )
        val masked = maskCallback(kmpRequest) ?: return null
        nativeRequest.url = masked.url
        nativeRequest.method = masked.method
        nativeRequest.statusCode = masked.statusCode?.let { NSNumber.numberWithInt(it) }
        nativeRequest.requestHeaders = masked.requestHeaders?.let { HashMap<Any?, Any?>(it) }
        nativeRequest.responseHeaders = masked.responseHeaders?.let { HashMap<Any?, Any?>(it) }
        nativeRequest.requestBody = masked.requestBody
        nativeRequest.responseBody = masked.responseBody
        masked.timestamp?.let { nativeRequest.timestamp = it }
        nativeRequest.duration = masked.duration?.let { NSNumber.numberWithLongLong(it) }
        nativeRequest.transferSize = masked.transferSize?.let { NSNumber.numberWithLongLong(it) }
        nativeRequest
    } catch (error: Throwable) {
        if (debug && failureLogged.compareAndSet(expectedValue = false, newValue = true)) {
            val typeName = (error::class.simpleName ?: "Exception").replace("%", "%%")
            NSLog("[PostHog] maskCapturedNetworkRequest threw $typeName; dropping network record.")
        }
        null
    }
}

private fun Map<Any?, *>?.toStringMutableMap(): MutableMap<String, String>? {
    this ?: return null
    val result = LinkedHashMap<String, String>(size)
    for ((key, value) in this) {
        if (key is String && value is String) {
            result[key] = value
        }
    }
    return result
}
