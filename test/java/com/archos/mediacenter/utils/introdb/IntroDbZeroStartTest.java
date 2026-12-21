package com.archos.mediacenter.utils.introdb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** N1 (NOVA e5886e04): TheIntroDB's zero-start credits are not a skip over the whole episode. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class IntroDbZeroStartTest
{
    @Test public void zeroStartCreditsAreDroppedAndValidOnesKept() throws Exception
    {
        JSONObject media = new JSONObject("{\"type\":\"episode\",\"season\":1,\"episode\":2," +
            "\"intro\":[{\"start_ms\":null,\"end_ms\":0},{\"start_ms\":5000,\"end_ms\":65000}]," +
            "\"credits\":[{\"start_ms\":0,\"end_ms\":null},{\"start_ms\":2500000,\"end_ms\":null}]," +
            "\"preview\":[{\"start_ms\":0,\"end_ms\":0}]}");
        IntroDbResult result = IntroDbApiHelper.parseMedia(media);
        assertEquals(1, result.getIntro().size());
        assertEquals(1, result.getCredits().size());
        assertEquals(0, result.getPreview().size());
    }

    @Test public void boundsAreCheckedBySegmentType()
    {
        assertTrue(IntroDbApiHelper.isUsableSegment(null, 60000L, true));
        assertFalse(IntroDbApiHelper.isUsableSegment(70000L, 60000L, true));
        assertFalse(IntroDbApiHelper.isUsableSegment(0L, null, false));
        assertTrue(IntroDbApiHelper.isUsableSegment(2500000L, null, false));
        assertFalse(IntroDbApiHelper.isUsableSegment(-1L, 5L, false));
    }
}
