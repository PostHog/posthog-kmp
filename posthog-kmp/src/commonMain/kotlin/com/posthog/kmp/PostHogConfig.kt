@file:JvmName("PostHogConfigs")

package com.posthog.kmp

import kotlin.jvm.JvmName
import kotlin.jvm.JvmOverloads
import kotlin.reflect.KClass

/** Marks the PostHog configuration builders, so a nested block can't set an outer block's options by accident. */
@DslMarker
public annotation class PostHogDsl

/**
 * Creates the configuration for [PostHog.setup].
 *
 * ```kotlin
 * val config = PostHogConfig("phc_your_project_token") {
 *     host = PostHogConfig.HOST_EU
 *     sessionReplay { maskAllImages = false }
 * }
 * ```
 *
 * @param projectToken Your PostHog project token, which starts with `phc_`. Find it in your project settings:
 *   https://us.posthog.com/settings/project-details#variables.
 * @param configure Sets the options. See [PostHogConfig.Builder] for each one and its default.
 */
public fun PostHogConfig(projectToken: String, configure: PostHogConfig.Builder.() -> Unit = {}): PostHogConfig =
    PostHogConfig.Builder(projectToken).apply(configure).build()

/**
 * Configuration for [PostHog.setup]. Create it with the [PostHogConfig] function. Each property holds the
 * [PostHogConfig.Builder] option of the same name.
 */
public class PostHogConfig private constructor(builder: Builder) {
    public val projectToken: String = builder.projectToken
    public val host: String = builder.host
    public val debug: Boolean = builder.debug
    public val captureApplicationLifecycleEvents: Boolean = builder.captureApplicationLifecycleEvents
    public val captureScreenViews: Boolean = builder.captureScreenViews
    public val captureDeepLinks: Boolean = builder.captureDeepLinks
    public val sendFeatureFlagEvent: Boolean = builder.sendFeatureFlagEvent
    public val preloadFeatureFlags: Boolean = builder.preloadFeatureFlags
    public val flushAt: Int = builder.flushAt
    public val flushIntervalSeconds: Int = builder.flushIntervalSeconds
    public val maxQueueSize: Int = builder.maxQueueSize
    public val maxBatchSize: Int = builder.maxBatchSize
    public val optOut: Boolean = builder.optOut
    public val personProfiles: PersonProfiles = builder.personProfiles
    public val sessionReplay: SessionReplayConfig? = builder.sessionReplayConfig
    public val autocapture: Boolean = builder.autocapture
    public val beforeSend: List<PostHogBeforeSend> = builder.beforeSend.toList()
    public val errorTracking: ErrorTrackingConfig? = builder.errorTrackingConfig
    public val capturePushNotificationSubscriptions: Boolean = builder.capturePushNotificationSubscriptions
    public val capturePushNotificationOpened: Boolean = builder.capturePushNotificationOpened
    public val surveys: Boolean = builder.surveys
    public val evaluationContexts: List<String>? = builder.evaluationContexts?.toList()
    public val captureAiCompression: PostHogCompression? = builder.captureAiCompression
    public val captureAiMaxQueueSize: Int? = builder.captureAiMaxQueueSize
    public val captureAiTimeout: Int? = builder.captureAiTimeout
    public val captureAiMaxEventBytes: Int? = builder.captureAiMaxEventBytes

    /** Sets the options of a [PostHogConfig]. */
    @PostHogDsl
    public class Builder internal constructor(internal val projectToken: String) {
        /** PostHog instance URL. Defaults to [HOST_US]. */
        public var host: String = HOST_US

        /** Enable debug logging. Defaults to false. */
        public var debug: Boolean = false

        /** Automatically capture app lifecycle events. Defaults to true. */
        public var captureApplicationLifecycleEvents: Boolean = true

        /**
         * Automatically capture screen and page views. Defaults to true, like the native SDKs. Android sends a
         * `$screen` event with the Activity's label when it starts, iOS sends one when a view controller appears,
         * and web sends `$pageview` and `$pageleave`. A Compose Multiplatform app usually has one Activity or view
         * controller, so call [PostHog.screen] for each Compose screen. Ignored on macOS and JVM.
         */
        public var captureScreenViews: Boolean = true

        /** Capture deep link opens (Android only). Defaults to true. */
        public var captureDeepLinks: Boolean = true

        /** Send `$feature_flag_called` events when feature flags are evaluated. Defaults to true. */
        public var sendFeatureFlagEvent: Boolean = true

        /** Load feature flags at setup. Defaults to true. */
        public var preloadFeatureFlags: Boolean = true

        /** Number of queued events that triggers a send. Defaults to 20. */
        public var flushAt: Int = 20

        /** Interval in seconds between automatic sends. Defaults to 30. */
        public var flushIntervalSeconds: Int = 30

        /** Maximum number of events to queue. Defaults to 1000. */
        public var maxQueueSize: Int = 1000

        /** Maximum number of events per request. Defaults to 50. */
        public var maxBatchSize: Int = 50

        /** Start with capture opted out. Defaults to false. */
        public var optOut: Boolean = false

        /** When to create person profiles. Defaults to [PersonProfiles.IDENTIFIED_ONLY]. */
        public var personProfiles: PersonProfiles = PersonProfiles.IDENTIFIED_ONLY

        /** Enable automatic event capture (platform dependent). Defaults to false. */
        public var autocapture: Boolean = false

        /** Synchronous callbacks that can change or drop events before they are queued, run in order. */
        public var beforeSend: List<PostHogBeforeSend> = emptyList()

        /**
         * Auto-register the FCM token at startup when Firebase Messaging is available (Android only). Defaults
         * to true.
         */
        public var capturePushNotificationSubscriptions: Boolean = true

        /** Capture push notification opens automatically (Android only). Defaults to true. */
        public var capturePushNotificationOpened: Boolean = true

        /**
         * Load surveys and show the ones that match. Defaults to true. Set to false to keep the SDK from loading
         * or showing surveys. Applies on iOS 15+ and web. On Android, surveys display only when the app also
         * depends on `com.posthog:posthog-android-surveys-compose`. Ignored on macOS and JVM.
         */
        public var surveys: Boolean = true

        /**
         * Evaluation context tags that limit which feature flags are evaluated. Defaults to null, which evaluates
         * every flag. When set, PostHog evaluates only the flags that have at least one of these evaluation tags,
         * plus flags with no evaluation tags.
         */
        public var evaluationContexts: List<String>? = null

        /**
         * How [PostHog.captureAi] request bodies are compressed. Defaults to null, which uses the native SDK's
         * default, [PostHogCompression.GZIP]. Other requests aren't affected. Android, JVM, iOS and macOS only.
         */
        public var captureAiCompression: PostHogCompression? = null

        /**
         * Maximum number of [PostHog.captureAi] events kept in their on-disk queue before the oldest are
         * dropped. Defaults to null, which uses the native SDK's default, 100. The queue also keeps at most
         * 50 MiB of AI events. A value of 0 or less uses the default. Android, JVM, iOS and macOS only.
         */
        public var captureAiMaxQueueSize: Int? = null

        /**
         * How long, in seconds, a [PostHog.captureAi] request can go without network activity before it times
         * out. Defaults to null, which uses the native SDK's default, 60. A value of 0 or less uses the default.
         * Android, JVM, iOS and macOS only.
         */
        public var captureAiTimeout: Int? = null

        /**
         * Largest [PostHog.captureAi] event that the app wants to send, in bytes of serialized properties. The
         * SDK allows 64 KiB more for the rest of the event. PostHog may lower it. Accepted range is 1 to
         * 48,000,000: a value of 0 or less leaves it unset, and a larger value uses 48,000,000 and logs a warning.
         *
         * Defaults to null, which starts at 12,000,000 and then follows the limit PostHog reports for the project.
         * The SDK keeps that limit for the next launch. Until PostHog reports a limit, the option applies as set.
         * After that, the SDK uses the lower of the option and the project's limit, so a larger value only helps
         * projects PostHog has granted a larger limit.
         *
         * An event over the limit is sent without its content properties (`$ai_input`, `$ai_output`,
         * `$ai_output_choices`, `$ai_input_state`, `$ai_output_state` and `$ai_tools`), with
         * `$ai_content_removal_reason` set to `event_too_large` and `$ai_event_bytes_before_removal` set to the
         * size of its serialized properties before removal. If it is still over the limit without them, it is
         * dropped and [PostHog.captureAi] returns
         * `null`. An event PostHog refuses for its size is sent once more without its content properties.
         *
         * Earlier versions counted the whole event against this value, so the same value now lets up to 64 KiB
         * more through. Android, JVM, iOS and macOS only.
         */
        public var captureAiMaxEventBytes: Int? = null

        internal var sessionReplayConfig: SessionReplayConfig? = null
        internal var errorTrackingConfig: ErrorTrackingConfig? = null

        /** Turns on session replay (Android and iOS) with the given options. Off unless you call this. */
        @JvmOverloads
        public fun sessionReplay(configure: SessionReplayConfig.Builder.() -> Unit = {}) {
            sessionReplayConfig = SessionReplayConfig(configure)
        }

        /** Configures error tracking with the given options. */
        @JvmOverloads
        public fun errorTracking(configure: ErrorTrackingConfig.Builder.() -> Unit = {}) {
            errorTrackingConfig = ErrorTrackingConfig(configure)
        }

        internal fun build(): PostHogConfig = PostHogConfig(this)
    }

    public companion object {
        /** PostHog US Cloud instance */
        public const val HOST_US: String = "https://us.i.posthog.com"

        /** PostHog EU Cloud instance */
        public const val HOST_EU: String = "https://eu.i.posthog.com"
    }
}

/**
 * How the SDK compresses request bodies.
 */
public enum class PostHogCompression {
    /** Gzip request bodies */
    GZIP,

    /** Send request bodies uncompressed */
    NONE
}

/**
 * How iOS captures each session replay screenshot.
 */
public enum class IosCaptureMethod {
    /** Draws the window on the main thread, once the screen has settled. The default. */
    STANDARD,

    /**
     * Experimental. Copies the window's layers and renders the copy on the GPU, in short
     * main-thread steps. Content from another process, such as a web view's page, is not captured,
     * and Metal content, including Compose Multiplatform screens, is recorded as a placeholder.
     * Falls back to [STANDARD] when a capture can't be made this way.
     */
    GPU
}

/**
 * Person profile modes for feature flag targeting and person data.
 */
public enum class PersonProfiles {
    /** Create person profiles for all users */
    ALWAYS,

    /** Only create profiles for identified users */
    IDENTIFIED_ONLY,

    /** Never create person profiles */
    NEVER
}

internal fun ErrorTrackingConfig(configure: ErrorTrackingConfig.Builder.() -> Unit = {}): ErrorTrackingConfig =
    ErrorTrackingConfig.Builder().apply(configure).build()

/**
 * Error tracking options, set with [PostHogConfig.Builder.errorTracking]. Each property holds the
 * [ErrorTrackingConfig.Builder] option of the same name.
 *
 * TODO: Add exceptionSteps when PostHog.addExceptionStep is available in the common API.
 * TODO: Add support for configuring individual Web exception autocapture sources.
 */
public class ErrorTrackingConfig private constructor(builder: Builder) {
    public val autoCapture: Boolean = builder.autoCapture
    public val inAppIncludes: List<String> = builder.inAppIncludes.toList()
    public val ignoredExceptionTypes: List<KClass<out Throwable>> = builder.ignoredExceptionTypes.toList()
    public val inAppExcludes: List<String> = builder.inAppExcludes.toList()
    public val inAppByDefault: Boolean = builder.inAppByDefault

    /** Sets the options of an [ErrorTrackingConfig]. */
    @PostHogDsl
    public class Builder internal constructor() {
        /**
         * Automatically capture unhandled exceptions. Defaults to false.
         *
         * On Web, enabling this captures unhandled errors and unhandled promise rejections.
         * Console errors remain disabled.
         *
         * On Android, symbolication of minified frames requires the PostHog Android Gradle plugin
         * to upload the ProGuard or R8 mappings. On iOS, server-side symbolication requires uploading
         * the app's debug symbols (dSYMs).
         */
        public var autoCapture: Boolean = false

        /** Additional package or bundle prefixes to mark as in-app frames. Android, JVM, and iOS. */
        public var inAppIncludes: List<String> = emptyList()

        /**
         * Throwable types that should not be captured. Android, JVM, and iOS.
         *
         * Android and JVM match throwable classes through their type hierarchy. iOS matches simple class names,
         * so classes with the same name in different packages are treated as the same type. Native signal and
         * Mach exception types cannot be represented by [KClass] and are not filtered by this setting.
         */
        public var ignoredExceptionTypes: List<KClass<out Throwable>> = emptyList()

        /** Package or bundle prefixes to mark as external frames. iOS and macOS only. */
        public var inAppExcludes: List<String> = emptyList()

        /** Whether unmatched stack frames are considered in-app. Defaults to true. iOS and macOS only. */
        public var inAppByDefault: Boolean = true

        internal fun build(): ErrorTrackingConfig = ErrorTrackingConfig(this)
    }
}

/**
 * A network request captured for session replay, passed to
 * [SessionReplayConfig.maskCapturedNetworkRequest] after mandatory privacy cleaning has been applied.
 *
 * Mutate properties in place or return a new instance to customize what is recorded, or return
 * `null` to drop the request from replay.
 *
 * [toString] summarizes request metadata, header counts, and body lengths without printing header or body contents.
 *
 * @property url Recorded request URL with any embedded user credentials and `#fragment` already
 *   removed on mobile.
 * @property method HTTP request method (for example, `"GET"` or `"POST"`), or `null` when
 *   unavailable (such as browser initial performance entries and replay page URLs). On Android,
 *   clearing [method] to `null` in [SessionReplayConfig.maskCapturedNetworkRequest] keeps the
 *   original method.
 * @property statusCode HTTP response status code, or `null` when no response was received or the status
 *   is unavailable (such as opaque cross-origin responses or replay page URLs on web).
 * @property requestHeaders Captured request headers (lowercase names on mobile) with sensitive
 *   values replaced by `"redacted"`, or `null` when header capture is disabled or unavailable.
 * @property responseHeaders Captured response headers (lowercase names on mobile) with sensitive
 *   values replaced by `"redacted"`, or `null` when header capture is disabled or no response was received.
 * @property requestBody Captured request body string (or a size or deny-list placeholder), or
 *   `null` when body capture is disabled, absent, or ineligible.
 * @property responseBody Captured response body string (or a size or deny-list placeholder), or
 *   `null` when body capture is disabled, absent, incomplete, or ineligible.
 * @property timestamp Request start timestamp in epoch milliseconds, or `null` when unavailable.
 *   Clearing [timestamp] to `null` in [SessionReplayConfig.maskCapturedNetworkRequest] keeps the
 *   original timestamp on all platforms.
 * @property duration Request duration in milliseconds, or `null` when unavailable. On Android,
 *   clearing [duration] to `null` in [SessionReplayConfig.maskCapturedNetworkRequest] keeps the
 *   original duration.
 * @property transferSize Transfer size in bytes, or `null` when unknown or omitted.
 */
public class CapturedNetworkRequest
    @JvmOverloads
    public constructor(
        public var url: String,
        public var method: String? = null,
        public var statusCode: Int? = null,
        public var requestHeaders: MutableMap<String, String>? = null,
        public var responseHeaders: MutableMap<String, String>? = null,
        public var requestBody: String? = null,
        public var responseBody: String? = null,
        public var timestamp: Long? = null,
        public var duration: Long? = null,
        public var transferSize: Long? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CapturedNetworkRequest) return false
            return url == other.url &&
                method == other.method &&
                statusCode == other.statusCode &&
                requestHeaders == other.requestHeaders &&
                responseHeaders == other.responseHeaders &&
                requestBody == other.requestBody &&
                responseBody == other.responseBody &&
                timestamp == other.timestamp &&
                duration == other.duration &&
                transferSize == other.transferSize
        }

        override fun hashCode(): Int {
            var result = url.hashCode()
            result = 31 * result + (method?.hashCode() ?: 0)
            result = 31 * result + (statusCode ?: 0)
            result = 31 * result + (requestHeaders?.hashCode() ?: 0)
            result = 31 * result + (responseHeaders?.hashCode() ?: 0)
            result = 31 * result + (requestBody?.hashCode() ?: 0)
            result = 31 * result + (responseBody?.hashCode() ?: 0)
            // Avoid Long.hashCode(long), which is unavailable on Android API 23.
            result = 31 * result + (timestamp?.let { (it xor (it ushr 32)).toInt() } ?: 0)
            result = 31 * result + (duration?.let { (it xor (it ushr 32)).toInt() } ?: 0)
            result = 31 * result + (transferSize?.let { (it xor (it ushr 32)).toInt() } ?: 0)
            return result
        }

        override fun toString(): String =
            "CapturedNetworkRequest(url=$url, method=$method, statusCode=$statusCode, " +
                "requestHeadersCount=${requestHeaders?.size}, responseHeadersCount=${responseHeaders?.size}, " +
                "requestBodyLength=${requestBody?.length}, responseBodyLength=${responseBody?.length}, " +
                "timestamp=$timestamp, duration=$duration, transferSize=$transferSize)"
    }

internal fun SessionReplayConfig(configure: SessionReplayConfig.Builder.() -> Unit = {}): SessionReplayConfig =
    SessionReplayConfig.Builder().apply(configure).build()

/**
 * Session replay options, set with [PostHogConfig.Builder.sessionReplay]. Each property holds the
 * [SessionReplayConfig.Builder] option of the same name. Defaults match the native Android and iOS SDKs.
 */
public class SessionReplayConfig private constructor(builder: Builder) {
    public val enabled: Boolean = builder.enabled
    public val maskAllTextInputs: Boolean = builder.maskAllTextInputs
    public val maskAllImages: Boolean = builder.maskAllImages
    public val captureNetworkTelemetry: Boolean = builder.captureNetworkTelemetry
    public val captureNetworkHeaders: Boolean = builder.captureNetworkHeaders
    public val captureNetworkBodies: Boolean = builder.captureNetworkBodies
    internal val isCaptureNetworkTelemetrySet: Boolean = builder.isCaptureNetworkTelemetrySet
    internal val isCaptureNetworkHeadersSet: Boolean = builder.isCaptureNetworkHeadersSet
    internal val isCaptureNetworkBodiesSet: Boolean = builder.isCaptureNetworkBodiesSet
    public val maskCapturedNetworkRequest: ((CapturedNetworkRequest) -> CapturedNetworkRequest?)? =
        builder.maskCapturedNetworkRequest
    public val captureLogs: Boolean = builder.captureLogs
    public val captureLogcat: Boolean = builder.captureLogcat
    public val throttleDelayMs: Long = builder.throttleDelayMs
    public val verifyScreenshotMaskAlignment: Boolean = builder.verifyScreenshotMaskAlignment
    public val iosCaptureMethod: IosCaptureMethod = builder.iosCaptureMethod

    /** Sets the options of a [SessionReplayConfig]. */
    @PostHogDsl
    public class Builder internal constructor() {
        /** Record sessions. Defaults to true. */
        public var enabled: Boolean = true

        /**
         * Mask all text and text inputs on Android and iOS, and text input values on web. Defaults to true.
         * On Android and iOS, the project's mobile replay masking setting can turn this on when it is off here,
         * but never turns it off. On iOS, Compose Multiplatform screens are masked whole while this or
         * [maskAllImages] is in effect. On web, when replay is enabled here, this value takes precedence over
         * the project's web masking setting.
         */
        public var maskAllTextInputs: Boolean = true

        /**
         * Mask all images on Android and iOS. Defaults to true. Web ignores it.
         * On Android and iOS, the project's mobile replay masking setting can turn this on when it is off here,
         * but never turns it off.
         */
        public var maskAllImages: Boolean = true

        internal var isCaptureNetworkTelemetrySet: Boolean = false
            private set
        internal var isCaptureNetworkHeadersSet: Boolean = false
            private set
        internal var isCaptureNetworkBodiesSet: Boolean = false
            private set

        /**
         * Include network requests in session replay (Android, iOS, and web). Defaults to true.
         *
         * On Android, attach `com.posthog.kmp.PostHogOkHttpInterceptor` to your `OkHttpClient`;
         * setting this to `false` disables network telemetry capture on that interceptor even when
         * its constructor flag is `true`.
         * On web (JS and Wasm), maps to `capture_performance.network_timing` only when explicitly
         * set, overriding the project's remote setting; leaving it unset follows the project's
         * remote setting. Setting it to `false` on web also sets `session_recording.recordHeaders`
         * and `session_recording.recordBody` to `false` so network capture turns off completely
         * even if remote header or body capture is enabled.
         */
        public var captureNetworkTelemetry: Boolean = true
            set(value) {
                isCaptureNetworkTelemetrySet = true
                field = value
            }

        /**
         * Capture HTTP request and response headers on network requests recorded for session replay. Defaults
         * to false.
         *
         * On Android and iOS, requires both this option and header capture in the project's remote session
         * replay settings to be enabled, in addition to network timing capture and active session replay.
         * Sensitive header values are replaced with `"redacted"` before [maskCapturedNetworkRequest] runs.
         * On Android, attach `com.posthog.kmp.PostHogOkHttpInterceptor` to your `OkHttpClient`.
         * On web (JS and Wasm), maps to `session_recording.recordHeaders` only when explicitly set
         * (unless [captureNetworkTelemetry] is explicitly set to `false`), overriding the project's
         * remote setting; leaving it unset follows the project's remote setting.
         */
        public var captureNetworkHeaders: Boolean = false
            set(value) {
                isCaptureNetworkHeadersSet = true
                field = value
            }

        /**
         * Capture eligible HTTP request and response bodies (up to 1,000,000 bytes) on network requests
         * recorded for session replay. Defaults to false.
         *
         * On Android and iOS, requires both this option and body capture in the project's remote session
         * replay settings to be enabled, in addition to network timing capture and active session replay.
         * When [maskCapturedNetworkRequest] is `null`, the underlying SDK applies its default body scrubber.
         * On Android, attach `com.posthog.kmp.PostHogOkHttpInterceptor` to your `OkHttpClient`.
         * On web (JS and Wasm), maps to `session_recording.recordBody` only when explicitly set
         * (unless [captureNetworkTelemetry] is explicitly set to `false`), overriding the project's
         * remote setting; leaving it unset follows the project's remote setting.
         */
        public var captureNetworkBodies: Boolean = false
            set(value) {
                isCaptureNetworkBodiesSet = true
                field = value
            }

        /**
         * Optional callback to inspect, redact, or drop each network request recorded for session replay.
         * Defaults to `null`.
         *
         * Runs after mandatory privacy cleaning (own-ingestion filtering, URL credential and `#fragment`
         * removal on mobile, sensitive header redaction, body eligibility checks, host deny-list replacement,
         * and the 1,000,000-byte cap). Setting this callback replaces the default body scrubber, and mandatory
         * content cleaning is not re-applied to the returned value. Return the request to record it, or `null`
         * to drop it. Uncaught exceptions are caught and drop the record without affecting the app's HTTP call.
         * On Android and iOS, the callback runs sequentially on a background thread (not the main thread or the
         * HTTP caller thread), so implementations accessing shared mutable state must be thread-safe.
         * On Android, attach `com.posthog.kmp.PostHogOkHttpInterceptor` to your `OkHttpClient`.
         * On web (JS and Wasm), maps to `session_recording.maskCapturedNetworkRequestFn`, which `posthog-js`
         * also calls with only [CapturedNetworkRequest.url] (`method == null`) for replay page URLs, and with
         * `method == null` (plus timing fields) for initial performance entries: returning `null` for a page URL
         * drops the replay's page event (and omits `$snapshot_host`), while returning `null` for an initial entry
         * retains timing metadata without the URL.
         */
        public var maskCapturedNetworkRequest: ((CapturedNetworkRequest) -> CapturedNetworkRequest?)? = null

        /** Capture console logs (iOS and web). Defaults to false. */
        public var captureLogs: Boolean = false

        /** Capture Android logcat output (Android only). Defaults to true. */
        public var captureLogcat: Boolean = true

        /** Minimum delay in milliseconds between replay snapshots (Android and iOS). Defaults to 1000. */
        public var throttleDelayMs: Long = 1000L

        /**
         * Experimental screenshot mask-alignment verification (Android only). Defaults to false. Can preserve
         * captures during pixel-only redraws, but adds view-hierarchy walks during capture. Windows with a
         * Compose root always use verification regardless of this flag.
         */
        public var verifyScreenshotMaskAlignment: Boolean = false

        /**
         * How iOS captures each replay screenshot (iOS only). Defaults to [IosCaptureMethod.STANDARD]; set the
         * experimental [IosCaptureMethod.GPU] for less main-thread time on screens without Compose Multiplatform,
         * web views or Metal content.
         */
        public var iosCaptureMethod: IosCaptureMethod = IosCaptureMethod.STANDARD

        internal fun build(): SessionReplayConfig = SessionReplayConfig(this)
    }
}
