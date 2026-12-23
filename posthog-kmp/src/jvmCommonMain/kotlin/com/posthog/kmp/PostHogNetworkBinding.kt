package com.posthog.kmp

import com.posthog.PostHogInterface

internal class PostHogNetworkBinding(
    val instance: PostHogInterface,
    val captureNetworkTelemetry: Boolean,
)

@Volatile
internal var postHogNetworkBinding: PostHogNetworkBinding? = null
