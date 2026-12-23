package com.posthog.kmp

import com.posthog.PostHogInterface
import okhttp3.Interceptor
import okhttp3.Response
import kotlin.jvm.JvmOverloads

/**
 * OkHttp [Interceptor] tied to the PostHog KMP SDK instance on Android.
 *
 * Attach this interceptor to your `OkHttpClient` (before or after [PostHog.setup]) to capture
 * network timing, headers, bodies, and [SessionReplayConfig.maskCapturedNetworkRequest] for
 * session replay. When [SessionReplayConfig.captureNetworkBodies] is enabled, register it as the
 * last application interceptor (after any interceptor that inspects concrete `RequestBody`
 * subclasses such as `MultipartBody`).
 *
 * Before [PostHog.setup] or after [PostHog.close], requests pass through unmodified. Network
 * telemetry is captured only when both [captureNetworkTelemetry] and
 * [SessionReplayConfig.captureNetworkTelemetry] are `true`, remote session replay settings allow
 * it, and session replay is active.
 *
 * @param captureNetworkTelemetry Whether to capture network timing telemetry for session replay.
 *   Defaults to `true`.
 */
public class PostHogOkHttpInterceptor
    @JvmOverloads
    public constructor(
        private val captureNetworkTelemetry: Boolean = true,
    ) : Interceptor {
        private class CachedDelegate(
            val instance: PostHogInterface,
            val captureNetworkTelemetry: Boolean,
            val delegate: com.posthog.PostHogOkHttpInterceptor,
        )

        @Volatile
        private var cachedDelegate: CachedDelegate? = null
        private val delegateLock = Any()

        internal fun hasCachedDelegate(): Boolean = cachedDelegate != null

        override fun intercept(chain: Interceptor.Chain): Response {
            val instance = postHogInstance
            if (instance == null) {
                clearCachedDelegateIfUnbound()
                return chain.proceed(chain.request())
            }
            val binding = postHogNetworkBinding
            val configTelemetry = if (binding != null && binding.instance === instance) {
                binding.captureNetworkTelemetry
            } else {
                if (postHogInstance !== instance) {
                    clearCachedDelegateIfUnbound()
                    return chain.proceed(chain.request())
                }
                currentConfig?.sessionReplay?.captureNetworkTelemetry != false
            }
            val telemetryEnabled = captureNetworkTelemetry && configTelemetry
            val delegate = resolveDelegate(instance, telemetryEnabled)
            return delegate.intercept(chain)
        }

        private fun clearCachedDelegateIfUnbound() {
            if (cachedDelegate != null) {
                synchronized(delegateLock) {
                    if (postHogInstance == null) {
                        cachedDelegate = null
                    }
                }
            }
        }

        private fun resolveDelegate(
            instance: PostHogInterface,
            telemetryEnabled: Boolean,
        ): com.posthog.PostHogOkHttpInterceptor {
            val existing = cachedDelegate
            if (existing != null &&
                existing.instance === instance &&
                existing.captureNetworkTelemetry == telemetryEnabled
            ) {
                return existing.delegate
            }
            return synchronized(delegateLock) {
                val current = cachedDelegate
                if (current != null &&
                    current.instance === instance &&
                    current.captureNetworkTelemetry == telemetryEnabled
                ) {
                    current.delegate
                } else {
                    com.posthog.PostHogOkHttpInterceptor(
                        captureNetworkTelemetry = telemetryEnabled,
                        postHog = instance,
                    ).also { created ->
                        if (postHogInstance === instance) {
                            cachedDelegate = CachedDelegate(instance, telemetryEnabled, created)
                        }
                    }
                }
            }
        }
    }
