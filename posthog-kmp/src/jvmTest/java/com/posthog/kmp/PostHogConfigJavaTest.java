package com.posthog.kmp;

import kotlin.Unit;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PostHogConfigJavaTest {

    @Test
    public void javaBuildsConfigsThroughTheBuilders() {
        PostHogConfig config = PostHogConfigs.PostHogConfig("phc_test", builder -> {
            builder.setHost(PostHogConfig.HOST_EU);
            builder.setDebug(true);
            builder.errorTracking();
            builder.sessionReplay(replay -> {
                replay.setMaskAllImages(false);
                replay.setCaptureNetworkHeaders(true);
                replay.setCaptureNetworkBodies(true);
                replay.setMaskCapturedNetworkRequest(request -> {
                    request.setRequestBody(null);
                    return request;
                });
                return Unit.INSTANCE;
            });
            return Unit.INSTANCE;
        });

        assertEquals(PostHogConfig.HOST_EU, config.getHost());
        assertTrue(config.getDebug());
        assertFalse(config.getSessionReplay().getMaskAllImages());
        assertTrue(config.getSessionReplay().getCaptureNetworkHeaders());
        assertTrue(config.getSessionReplay().getCaptureNetworkBodies());
        CapturedNetworkRequest request = new CapturedNetworkRequest("https://api.example.com/items");
        request.setRequestBody("secret");
        request.setTimestamp(1760000000000L);
        request.setDuration(45L);
        request.setTransferSize(256L);
        CapturedNetworkRequest masked = config.getSessionReplay().getMaskCapturedNetworkRequest().invoke(request);
        assertEquals("https://api.example.com/items", masked.getUrl());
        assertEquals(null, masked.getRequestBody());
        assertEquals(Long.valueOf(1760000000000L), masked.getTimestamp());
        assertEquals(Long.valueOf(45L), masked.getDuration());
        assertEquals(Long.valueOf(256L), masked.getTransferSize());

        CapturedNetworkRequest fullRequest = new CapturedNetworkRequest(
            "https://api.example.com/items",
            "POST",
            201,
            null,
            null,
            null,
            null,
            1760000000000L,
            50L,
            512L
        );
        assertEquals(Long.valueOf(1760000000000L), fullRequest.getTimestamp());
        assertEquals(Long.valueOf(50L), fullRequest.getDuration());
        assertEquals(Long.valueOf(512L), fullRequest.getTransferSize());
        assertFalse(config.getErrorTracking().getAutoCapture());

        CaptureOptions options = PostHogModels.CaptureOptions(builder -> {
            builder.setTimestamp(42L);
            return Unit.INSTANCE;
        });
        assertEquals(Long.valueOf(42L), options.getTimestamp());
    }
}
