package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.net.Uri;
import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class NetworkHistoryCountersTest
{
    @Test public void terminalEventCarriesMeasuredRemovedCount()
    {
        Application app = RuntimeEnvironment.getApplication();
        NetworkScannerServiceVideo.previewScanEvent(app, Uri.parse("webdavs://example.test/Films"), "complete",
                                                    "history", 1, 12, 3, 2, 4);
        Intent event = Shadows.shadowOf(app).getBroadcastIntents().get(0);
        assertEquals(4, event.getLongExtra("removed", -1));
        assertEquals(3, event.getLongExtra("added", -1));
        assertEquals(2, event.getLongExtra("updated", -1));
    }
}
