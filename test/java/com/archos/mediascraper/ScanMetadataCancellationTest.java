package com.archos.mediascraper;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class ScanMetadataCancellationTest
{
    @Test public void stopClearsBothDurableHandoffAndForcedNetworkOwnership()
    {
        SharedPreferences prefs =
            RuntimeEnvironment.getApplication().getSharedPreferences("scan-metadata-handoff", Context.MODE_PRIVATE);
        assertTrue(prefs.edit().putBoolean("pending", true).putBoolean("force", true).commit());
        ScanMetadataHandoff.cancelPending(RuntimeEnvironment.getApplication());
        assertFalse(prefs.getBoolean("pending", false));
        assertFalse(prefs.getBoolean("force", false));
    }
}
