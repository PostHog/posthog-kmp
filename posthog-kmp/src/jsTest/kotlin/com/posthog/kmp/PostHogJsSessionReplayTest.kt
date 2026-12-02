package com.posthog.kmp

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PostHogJsSessionReplayTest {

    @AfterTest
    fun tearDown() {
        mockPostHogJs = null
        currentConfig = null
    }

    @Test
    fun setupMapsMaskFlagsToSessionRecordingIndependently() {
        for (text in listOf(false, true)) {
            for (images in listOf(false, true)) {
                var options: dynamic = null
                val fakeJs: dynamic = js("{}")
                fakeJs.init = { _: String, initOptions: dynamic -> options = initOptions }
                mockPostHogJs = fakeJs
                currentConfig = null

                PostHog.setup(
                    PostHogConfig("key") {
                        sessionReplay {
                            maskAllTextInputs = text
                            maskAllImages = images
                        }
                    },
                    PostHogContext()
                )

                val recording = options["session_recording"]
                assertEquals(text, recording["maskAllInputs"] as Boolean, "text=$text images=$images")
                assertEquals(images, recording["maskAllImages"] as Boolean, "text=$text images=$images")
            }
        }
    }
}
