package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.ProcessLifecycleOwner;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class ScanMetadataHandoffTest
{
    @Test public void longImportDefersMetadataUntilForegroundAndPreservesNetworkForce() throws Exception
    {
        LifecycleRegistry lifecycle = (LifecycleRegistry)ProcessLifecycleOwner.get().getLifecycle();
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        int[] starts = {0};
        Context context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override public Context getApplicationContext()
            {
                return this;
            }

            @Override public ComponentName startService(Intent intent)
            {
                if (!lifecycle.getCurrentState().isAtLeast(Lifecycle.State.STARTED))
                {
                    throw new IllegalStateException("App backgrounded after 61050-row import");
                }
                starts[0]++;
                assertEquals(true, intent.getBooleanExtra("FORCE_AFTER_NETWORK_SCAN", false));
                return intent.getComponent();
            }
        };
        Intent intent = new Intent(context, AutoScrapeService.class).putExtra("FORCE_AFTER_NETWORK_SCAN", true);
        assertNotNull(ScanMetadataHandoff.request(context, intent));
        assertEquals(0, starts[0]);
        lifecycle.setCurrentState(Lifecycle.State.STARTED);
        assertNotNull(ScanMetadataHandoff.request(context, new Intent(context, AutoScrapeService.class)));
        assertEquals(1, starts[0]);
    }
}
