package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.content.Intent;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.Shadows;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class ScanHistoryCountersTest
{
    @Test public void localHistoryReportsCommittedRemovalCountsAndUnknownBeforeReconciliation()
    {
        Application app = RuntimeEnvironment.getApplication();
        PreviewLocalImportTrace.begin(app, true);
        PreviewLocalImportTrace.reconciled(3, 2, 1);
        PreviewLocalImportTrace.finish(true, false);
        List<Intent> events = Shadows.shadowOf(app).getBroadcastIntents();
        assertEquals(-1, events.get(0).getLongExtra("added", 99));
        Intent finished = events.get(events.size() - 1);
        assertEquals("complete", finished.getStringExtra("phase"));
        assertEquals(3, finished.getLongExtra("added", -1));
        assertEquals(2, finished.getLongExtra("updated", -1));
        assertEquals(1, finished.getIntExtra("removed", -1));
    }
}
