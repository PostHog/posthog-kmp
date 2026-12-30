@file:OptIn(ExperimentalJsExport::class)

package com.posthog.kmp

import kotlin.math.roundToLong

/**
 * JavaScript implementation using the official posthog-js library.
 *
 * This implementation wraps the posthog-js npm package for full
 * browser compatibility including session recording, autocapture,
 * and all web-specific features.
 */

@JsModule("posthog-js")
@JsNonModule
private external object PostHogJsModule

internal var mockPostHogJs: dynamic = null

private val PostHogJs: dynamic
    get() {
        if (mockPostHogJs != null) return mockPostHogJs
        val raw: dynamic = PostHogJsModule
        return when {
            raw?.init != null -> raw
            raw?.default?.init != null -> raw.default
            raw?.posthog?.init != null -> raw.posthog
            else -> raw
        }
    }


@Suppress("UNUSED_PARAMETER")
internal actual fun platformSetup(config: PostHogConfig, context: PostHogContext) {
    val options = js("{}")
    options["api_host"] = config.host
    options["debug"] = config.debug
    options["capture_pageview"] = config.captureScreenViews
    options["capture_pageleave"] = config.captureScreenViews
    options["autocapture"] = config.autocapture
    config.errorTracking?.let { options["capture_exceptions"] = it.autoCapture }
    options["persistence"] = "localStorage"
    options["defaults"] = "2026-05-30"
    options["bootstrap"] = js("{}")
    config.evaluationContexts?.let { options["evaluation_contexts"] = it.toTypedArray() }

    if (config.beforeSend.isNotEmpty()) {
        options["before_send"] = { captureResult: dynamic ->
            processBeforeSend(config, captureResult)
        }
    }
    
    options["person_profiles"] = when (config.personProfiles) {
        PersonProfiles.ALWAYS -> "always"
        PersonProfiles.IDENTIFIED_ONLY -> "identified_only"
        PersonProfiles.NEVER -> "never"
    }
    
    config.sessionReplay?.takeIf { it.enabled }?.let { configureSessionRecording(options, it, config.debug) }

    // advanced_disable_feature_flags (without _on_first_load) would disable flag evaluation permanently
    options["advanced_disable_feature_flags_on_first_load"] = !config.preloadFeatureFlags
    options["disable_surveys"] = !config.surveys

    PostHogJs.init(config.projectToken, options)

    val instance: dynamic = PostHogJs
    if (instance._overrideSDKInfo != null) {
        instance._overrideSDKInfo("posthog-kmp", PostHogKmpVersion.VERSION)
    }

    if (config.optOut) {
        PostHogJs.opt_out_capturing()
    }

    // a failed init leaves them pending; attach can deliver synchronously and unsubscribe, so drain a copy
    if (isPostHogJsLoaded()) {
        val pending = pendingFeatureFlagsListeners.toList()
        pendingFeatureFlagsListeners.clear()
        pending.forEach { it.attach() }
    }
}

internal actual fun platformCapture(
    event: String,
    properties: Map<String, Any>?,
    groups: Map<String, String>?,
    timestamp: Long?,
    options: Map<String, Any>?
) {
    captureEvent(event, withLegacyOptionProperties(properties, options), groups, timestamp)
}

private fun captureEvent(
    event: String,
    properties: Map<String, Any>?,
    groups: Map<String, String>?,
    timestamp: Long?
) {
    val options = js("{}")
    if (timestamp != null) {
        options["timestamp"] = kotlin.js.Date(timestamp.toDouble())
    }

    // posthog-js has no per-capture groups option; $groups as an event property merges at ingestion
    val mergedProperties = if (properties == null && groups == null) {
        null
    } else {
        buildMap<String, Any?> {
            properties?.let { putAll(it) }
            groups?.let { put(PostHogProperties.GROUPS, it) }
        }.toJsObject()
    }

    PostHogJs.capture(event, mergedProperties, options)
}

@Suppress("UNUSED_PARAMETER")
internal actual fun platformCaptureAi(
    event: String,
    properties: Map<String, Any>?,
    groups: Map<String, String>?,
    timestamp: Long?,
    options: Map<String, Any>?
): String? {
    if (currentConfig?.debug == true) console.log("[PostHog] captureAi isn't supported on JavaScript; $event was not sent.")
    return null
}

internal actual fun platformScreen(screenName: String, properties: Map<String, Any>?, options: Map<String, Any>?) {
    val screenProperties = buildMap {
        put("\$screen_name", screenName)
        withLegacyOptionProperties(properties, options)?.forEach { (key, value) -> put(key, value) }
    }
    PostHogJs.capture("\$screen", screenProperties.toJsObject())
}

// posthog-js's identify, alias, group and setPersonProperties take no event properties, so their options are dropped
@Suppress("UNUSED_PARAMETER")
internal actual fun platformIdentify(
    distinctId: String,
    userProperties: Map<String, Any>?,
    userPropertiesSetOnce: Map<String, Any>?,
    options: Map<String, Any>?
) {
    PostHogJs.identify(
        distinctId,
        userProperties?.toJsObject(),
        userPropertiesSetOnce?.toJsObject()
    )
}

@Suppress("UNUSED_PARAMETER")
internal actual fun platformAlias(alias: String, options: Map<String, Any>?) {
    PostHogJs.alias(alias)
}

internal actual fun platformReset() {
    // reset(true) would also rotate $device_id, breaking device-level continuity
    PostHogJs.reset()
}

internal actual fun platformGetDistinctId(): String? {
    return PostHogJs.get_distinct_id()
}

internal actual fun platformRegister(key: String, value: Any) {
    val props = js("{}")
    // A super property is merged into later events, so it needs capture's value conversion
    props[key] = value.toJsValue()
    PostHogJs.register(props)
}

// posthog-js has no options, so they are registered as the legacy properties it reads
internal actual fun platformRegisterOptions(options: Map<String, Any>) {
    options.forEach { (key, value) -> LEGACY_OPTION_PROPERTIES[key]?.let { platformRegister(it, value) } }
}

internal actual fun platformUnregisterOptions(key: String) {
    LEGACY_OPTION_PROPERTIES[key]?.let { platformUnregister(it) }
}

internal actual fun platformUnregister(key: String) {
    PostHogJs.unregister(key)
}

@Suppress("UNUSED_PARAMETER")
internal actual fun platformSetAppLanguage(language: String?) {
    // posthog-js has no $app_language yet, so JS doesn't send it
}

@Suppress("UNUSED_PARAMETER")
internal actual fun platformGroup(
    type: String,
    key: String,
    groupProperties: Map<String, Any>?,
    options: Map<String, Any>?
) {
    if (groupProperties != null) {
        PostHogJs.group(type, key, groupProperties.toJsObject())
    } else {
        PostHogJs.group(type, key)
    }
}

internal actual fun platformIsFeatureEnabled(key: String, defaultValue: Boolean, sendFeatureFlagEvent: Boolean): Boolean {
    val options = js("{}")
    options["send_event"] = sendFeatureFlagEvent
    return PostHogJs.isFeatureEnabled(key, options) ?: defaultValue
}

internal actual fun platformGetFeatureFlag(key: String, sendFeatureFlagEvent: Boolean): Any? {
    val options = js("{}")
    options["send_event"] = sendFeatureFlagEvent
    return PostHogJs.getFeatureFlag(key, options)
}

internal actual fun platformGetAllFeatureFlags(): Map<String, FeatureFlagResult> {
    return try {
        val flags = PostHogJs.getAllFeatureFlags()
        if (flags == null || flags == undefined) {
            return emptyMap()
        }
        val map = mutableMapOf<String, FeatureFlagResult>()
        val length = flags.length as Int
        for (i in 0 until length) {
            val result = flags[i]
            val key = result.key as? String ?: continue
            map[key] = featureFlagResult(
                key = key,
                enabled = result.enabled as? Boolean ?: false,
                variant = result.variant as? String,
                payload = result.payload
            )
        }
        map
    } catch (e: Throwable) {
        emptyMap()
    }
}

internal actual fun platformReloadFeatureFlags(callback: ((PostHogFeatureFlagsLoaded) -> Unit)?) {
    if (callback == null) {
        PostHogJs.reloadFeatureFlags()
        return
    }
    if (!isPostHogJsLoaded()) {
        callback(PostHogFeatureFlagsLoaded(emptyMap(), errorsLoading = true))
        return
    }

    // onFeatureFlags fires synchronously at registration when flags are already loaded;
    // that fire carries pre-reload values and must not reach the callback
    var registered = false
    var done = false
    var unSub: dynamic = null
    unSub = PostHogJs.onFeatureFlags { _: dynamic, variants: dynamic, context: dynamic ->
        if (registered && !done) {
            done = true
            unSub()
            callback(featureFlagsLoaded(variants, context))
        }
    }
    registered = true
    PostHogJs.reloadFeatureFlags()
}

/** [PostHog.onFeatureFlags] registrations made before setup; posthog-js drops them until it's initialized. */
private val pendingFeatureFlagsListeners = mutableListOf<FeatureFlagsListener>()

private class FeatureFlagsListener(private val callback: (PostHogFeatureFlagsLoaded) -> Unit) {
    private var unsubscribe: dynamic = null
    private var active = true

    fun attach() {
        if (!active) return
        // posthog-js iterates a snapshot of its listeners, so one unsubscribed mid-delivery still gets called
        val unsubscribeNative: dynamic = PostHogJs.onFeatureFlags { _: dynamic, variants: dynamic, context: dynamic ->
            if (active) callback(featureFlagsLoaded(variants, context))
        }
        // the callback may have unsubscribed synchronously, before there was anything to detach
        if (active) unsubscribe = unsubscribeNative else unsubscribeNative()
    }

    fun detach() {
        active = false
        pendingFeatureFlagsListeners.remove(this)
        if (unsubscribe != null) unsubscribe()
        unsubscribe = null
    }
}

internal actual fun platformOnFeatureFlags(callback: (PostHogFeatureFlagsLoaded) -> Unit): PostHogFeatureFlagsSubscription {
    val listener = FeatureFlagsListener(callback)
    if (isPostHogJsLoaded()) listener.attach() else pendingFeatureFlagsListeners.add(listener)
    return PostHogFeatureFlagsSubscription { listener.detach() }
}

/** posthog-js sets `__loaded` in `init()`; before it, flag calls reach no persistence. */
private fun isPostHogJsLoaded(): Boolean = PostHogJs.__loaded == true

private fun featureFlagsLoaded(variants: dynamic, context: dynamic): PostHogFeatureFlagsLoaded =
    PostHogFeatureFlagsLoaded(
        dynamicToMap(variants),
        errorsLoading = context?.errorsLoading as? Boolean ?: latestFeatureFlagsLoadFailed()
    )

/** The posthog-js property that holds the errors of the latest flag load. */
private const val FEATURE_FLAG_ERRORS_PROPERTY = "\$feature_flag_errors"

/** Flags loaded, but some couldn't be computed; posthog-js reports that load with `errorsLoading = false`. */
private const val ERRORS_WHILE_COMPUTING_FLAGS = "errors_while_computing_flags"

/**
 * posthog-js leaves `errorsLoading` out when it replays cached flags to a new listener, and when
 * flags change without a load. It stores the errors of its latest load, so read them instead.
 */
private fun latestFeatureFlagsLoadFailed(): Boolean = try {
    val errors: Any? = PostHogJs.get_property(FEATURE_FLAG_ERRORS_PROPERTY)
    errors is Array<*> && errors.any { it != ERRORS_WHILE_COMPUTING_FLAGS }
} catch (e: Throwable) {
    false
}

internal actual fun platformSetPersonPropertiesForFlags(properties: Map<String, Any>, reloadFeatureFlags: Boolean) {
    if (!isPostHogJsLoaded()) return
    PostHogJs.setPersonPropertiesForFlags(properties.toJsObject(), reloadFeatureFlags)
}

internal actual fun platformResetPersonPropertiesForFlags(reloadFeatureFlags: Boolean) {
    if (!isPostHogJsLoaded()) return
    PostHogJs.resetPersonPropertiesForFlags(reloadFeatureFlags)
}

internal actual fun platformSetGroupPropertiesForFlags(
    type: String,
    properties: Map<String, Any>,
    reloadFeatureFlags: Boolean
) {
    if (!isPostHogJsLoaded()) return
    // The posthog-js facade turns on person processing first, and drops the call with `person_profiles: 'never'`
    PostHogJs.featureFlags?.setGroupPropertiesForFlags(mapOf(type to properties).toJsObject(), reloadFeatureFlags)
}

internal actual fun platformResetGroupPropertiesForFlags(type: String?, reloadFeatureFlags: Boolean) {
    if (!isPostHogJsLoaded()) return
    // posthog-js has no reload option here and never reloads
    if (type == null) PostHogJs.resetGroupPropertiesForFlags() else PostHogJs.resetGroupPropertiesForFlags(type)
    if (reloadFeatureFlags) PostHogJs.reloadFeatureFlags()
}

internal actual fun platformGetFeatureFlagResult(key: String, sendFeatureFlagEvent: Boolean): FeatureFlagResult? {
    val options = js("{}")
    options["send_event"] = sendFeatureFlagEvent
    val result = PostHogJs.getFeatureFlagResult(key, options)
    if (result == null || result == undefined) {
        return null
    }

    val isEnabled = result.enabled as? Boolean ?: false
    val variant = result.variant as? String
    val payload = result.payload

    return featureFlagResult(
        key = key,
        enabled = isEnabled,
        variant = variant,
        payload = payload
    )
}

internal actual fun platformCaptureException(
    throwable: Throwable,
    additionalProperties: Map<String, Any>?,
    options: Map<String, Any>?
) {
    val jsThrowable: dynamic = throwable
    throwable::class.simpleName?.let { jsThrowable.name = it }
    PostHogJs.captureException(jsThrowable, withLegacyOptionProperties(additionalProperties, options)?.toJsObject())
}

internal actual fun platformGetAnonymousId(): String? {
    return PostHogJs.get_property("\$device_id")
}

internal actual fun platformGetSessionId(): String? {
    return try {
        PostHogJs.get_session_id()
    } catch (e: Throwable) {
        logError("getSessionId", e)
        null
    }
}

internal actual fun platformOptOut() {
    try {
        PostHogJs.opt_out_capturing()
    } catch (e: Throwable) {
        logError("optOut", e)
    }
}

internal actual fun platformOptIn() {
    try {
        PostHogJs.opt_in_capturing()
    } catch (e: Throwable) {
        logError("optIn", e)
    }
}

internal actual fun platformIsOptedOut(): Boolean {
    return try {
        PostHogJs.has_opted_out_capturing()
    } catch (e: Throwable) {
        logError("isOptedOut", e)
        false
    }
}

internal actual fun platformFlush() {
    try {
        // posthog-js has no public flush(); drain its queues the way its own
        // pagehide handler (_handle_unload) does
        PostHogJs._requestQueue?.unload()
        PostHogJs._retryQueue?.unload()
    } catch (e: Throwable) {
        logError("flush", e)
    }
}

internal actual fun platformClose() {
    try {
        PostHogJs.shutdown()
    } catch (e: Throwable) {
        logError("close", e)
    }
}

internal actual fun platformSetDebug(enabled: Boolean) {
    try {
        PostHogJs.debug(enabled)
    } catch (e: Throwable) {
        logError("setDebug", e)
    }
}

// ==================== Helper Functions ====================

private fun logError(operation: String, error: Throwable) {
    console.error("[PostHog] $operation failed", error)
}

private fun configureSessionRecording(options: dynamic, sessionConfig: SessionReplayConfig, debug: Boolean) {
    if (sessionConfig.isCaptureNetworkTelemetrySet) {
        options["capture_performance"] = js("{}")
        options["capture_performance"]["network_timing"] = sessionConfig.captureNetworkTelemetry
    }

    options["session_recording"] = js("{}")
    options["session_recording"]["maskAllInputs"] = sessionConfig.maskAllTextInputs
    options["session_recording"]["maskAllImages"] = sessionConfig.maskAllImages
    val disableNetworkCapture =
        sessionConfig.isCaptureNetworkTelemetrySet && !sessionConfig.captureNetworkTelemetry
    if (disableNetworkCapture || sessionConfig.isCaptureNetworkHeadersSet) {
        options["session_recording"]["recordHeaders"] =
            !disableNetworkCapture && sessionConfig.captureNetworkHeaders
    }
    if (disableNetworkCapture || sessionConfig.isCaptureNetworkBodiesSet) {
        options["session_recording"]["recordBody"] =
            !disableNetworkCapture && sessionConfig.captureNetworkBodies
    }
    sessionConfig.maskCapturedNetworkRequest?.let { maskCallback ->
        val logFailure = createMaskFailureLogger(debug)
        options["session_recording"]["maskCapturedNetworkRequestFn"] = { data: dynamic ->
            processMaskCapturedNetworkRequest(maskCallback, data, logFailure)
        }
    }
    options["session_recording"]["captureLogs"] = sessionConfig.captureLogs
}

private fun createMaskFailureLogger(debug: Boolean): (dynamic) -> Unit {
    var failureLogged = false
    return { error ->
        if (debug && !failureLogged) {
            failureLogged = true
            console.error(maskFailureMessage(error))
        }
    }
}

private fun maskFailureMessage(error: dynamic): String {
    val typeName = (error as? Throwable)?.let { it::class.simpleName } ?: "Exception"
    return "[PostHog] maskCapturedNetworkRequest threw $typeName; dropping network record."
}

private fun processMaskCapturedNetworkRequest(
    maskCallback: (CapturedNetworkRequest) -> CapturedNetworkRequest?,
    data: dynamic,
    logFailure: (dynamic) -> Unit
): dynamic {
    if (data == null || data == undefined) return null
    return try {
        val initialTimestamp = dynamicToRoundedLong(data.timestamp)
        val initialDuration = dynamicToRoundedLong(data.duration)
        val initialTransferSize = dynamicToRoundedLong(data.transferSize)
        val rawStatus = dynamicToFiniteInt(data.status)
        val rawResponseStatus = dynamicToFiniteInt(data.responseStatus)
        val initialStatusCode = (rawStatus ?: rawResponseStatus)?.takeIf { it > 0 }
        val input = CapturedNetworkRequest(
            url = data.name as? String ?: "",
            method = data.method as? String,
            statusCode = initialStatusCode,
            requestHeaders = dynamicToStringMap(data.requestHeaders),
            responseHeaders = dynamicToStringMap(data.responseHeaders),
            requestBody = data.requestBody as? String,
            responseBody = data.responseBody as? String,
            timestamp = initialTimestamp,
            duration = initialDuration,
            transferSize = initialTransferSize
        )
        val masked = maskCallback(input) ?: return null
        data.name = masked.url
        setOrDeleteJsProperty(data, "method", masked.method)
        applyMaskedStatus(data, masked.statusCode, initialStatusCode, rawStatus, rawResponseStatus)
        setOrDeleteJsProperty(data, "requestHeaders", masked.requestHeaders?.toJsObject())
        setOrDeleteJsProperty(data, "responseHeaders", masked.responseHeaders?.toJsObject())
        setOrDeleteJsProperty(data, "requestBody", masked.requestBody)
        setOrDeleteJsProperty(data, "responseBody", masked.responseBody)
        masked.timestamp?.let {
            if (it != initialTimestamp) {
                data.timestamp = it.toDouble()
            }
        }
        if (masked.duration != initialDuration) {
            setOrDeleteJsProperty(data, "duration", masked.duration?.toDouble())
        }
        if (masked.transferSize != initialTransferSize) {
            setOrDeleteJsProperty(data, "transferSize", masked.transferSize?.toDouble())
        }
        data
    } catch (error: dynamic) {
        if (isInitialEntry(data)) throw error
        logFailure(error)
        null
    }
}

private fun applyMaskedStatus(
    data: dynamic,
    maskedStatusCode: Int?,
    initialStatusCode: Int?,
    rawStatus: Int?,
    rawResponseStatus: Int?
) {
    if (maskedStatusCode != initialStatusCode) {
        setOrDeleteJsProperty(data, "status", maskedStatusCode)
        deleteJsProperty(data, "responseStatus")
    } else {
        if (rawStatus == null) {
            deleteJsProperty(data, "status")
        }
        if (rawResponseStatus == null || (rawStatus != null && rawResponseStatus != rawStatus)) {
            deleteJsProperty(data, "responseStatus")
        }
    }
}

@Suppress("UNUSED_PARAMETER")
private fun isInitialEntry(data: dynamic): Boolean =
    js("(() => { try { return data.isInitial === true; } catch (_) { return false; } })()")

private fun dynamicToFiniteInt(value: dynamic): Int? =
    (value as? Number)?.toDouble()?.takeIf { it.isFinite() }?.toInt()

private fun dynamicToRoundedLong(value: dynamic): Long? =
    (value as? Number)?.toDouble()?.takeIf { it.isFinite() }?.roundToLong()

private fun dynamicToStringMap(value: dynamic): MutableMap<String, String>? {
    if (!isPlainJsObject(value)) return null
    val keys: Array<String> = js("Object.keys(value)")
    val result = LinkedHashMap<String, String>(keys.size)
    for (key in keys) {
        val headerValue = value[key]
        if (headerValue != null && !isUndefined(headerValue)) {
            result[key] = headerValue.toString()
        }
    }
    return result
}

@Suppress("UNUSED_PARAMETER")
private fun isPlainJsObject(value: dynamic): Boolean =
    js("typeof value === 'object' && value !== null && (Object.getPrototypeOf(value) === Object.prototype || Object.getPrototypeOf(value) === null)")

private fun setOrDeleteJsProperty(target: dynamic, key: String, value: dynamic) {
    if (value == null) {
        deleteJsProperty(target, key)
    } else {
        target[key] = value
    }
}

@Suppress("UNUSED_PARAMETER")
private fun deleteJsProperty(target: dynamic, key: String) {
    js("delete target[key]")
}

private fun processBeforeSend(config: PostHogConfig, captureResult: dynamic): dynamic {
    if (captureResult == null || captureResult == undefined) return null

    return try {
        val event = dynamicToPostHogEvent(captureResult) ?: return null
        val processed = config.runBeforeSend(event) { error ->
            if (config.debug) console.error("[PostHog] ${beforeSendFailureMessage(event, error)}")
        } ?: return null

        captureResult.event = processed.event
        captureResult.properties = processed.properties.toJsObject()
        captureResult.properties["distinct_id"] = processed.distinctId
        captureResult
    } catch (_: Throwable) {
        if (config.debug) console.error("[PostHog] Before-send processing failed; event was dropped.")
        null
    }
}

private fun dynamicToPostHogEvent(captureResult: dynamic): PostHogEvent? {
    val event = captureResult.event as? String ?: return null
    val properties = dynamicToMap(captureResult.properties)
    val distinctId = properties["distinct_id"] as? String ?: return null
    return PostHogEvent(event, distinctId, properties - "distinct_id")
}

private fun dynamicToMap(value: dynamic): Map<String, Any?> {
    if (value == null || value == undefined) return emptyMap()
    val keys: Array<String> = js("Object.keys(value)")
    return buildMap {
        for (key in keys) {
            val propertyValue = value[key]
            if (!isUndefined(propertyValue)) put(key, dynamicToKotlinValue(propertyValue))
        }
    }
}

@Suppress("UNUSED_PARAMETER")
private fun isUndefined(value: dynamic): Boolean = js("value === undefined")

private fun dynamicToKotlinValue(value: dynamic): Any? {
    if (value == null || value == undefined) return null
    return when (jsTypeOf(value)) {
        "string", "boolean", "number" -> value
        "object" -> when {
            js("Array.isArray(value)") as Boolean -> {
                val length = value.length as Int
                List(length) { index -> dynamicToKotlinValue(value[index]) }
            }
            isPlainJsObject(value) -> {
                dynamicToMap(value)
            }
            else -> value
        }
        else -> value
    }
}

private fun Map<String, Any?>.toJsObject(): dynamic {
    val obj = js("{}")
    forEach { (key, value) -> obj[key] = value.toJsValue() }
    return obj
}

private fun Any?.toJsValue(): dynamic = when (this) {
    is Map<*, *> -> {
        @Suppress("UNCHECKED_CAST")
        (this as Map<String, Any?>).toJsObject()
    }
    // Sets, queues and deques serialize as arrays, like every other collection.
    is Collection<*> -> map { it.toJsValue() }.toTypedArray()
    // Kotlin/JS boxes a Long as an object with low_1/high_1 fields and no toJSON, so it would
    // reach PostHog as that object instead of a number. Values beyond 2^53 lose precision.
    is Long -> toDouble()
    else -> this
}

@Suppress("UNUSED_PARAMETER")
internal actual fun platformSetPersonProperties(
    userProperties: Map<String, Any>?,
    userPropertiesSetOnce: Map<String, Any>?,
    options: Map<String, Any>?
) {
    PostHogJs.setPersonProperties(
        userProperties?.toJsObject() ?: js("{}"),
        userPropertiesSetOnce?.toJsObject()
    )
}
