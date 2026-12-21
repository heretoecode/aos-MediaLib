package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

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
import org.robolectric.Shadows;
import android.os.Looper;
import androidx.preference.PreferenceManager;
import org.junit.After;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class ScanMetadataHandoffTest
{
    @After public void leaveBackgrounded()
    {
        ((LifecycleRegistry)ProcessLifecycleOwner.get().getLifecycle()).setCurrentState(Lifecycle.State.CREATED);
    }

    @Test public void longImportDefersMetadataUntilForegroundAndPreservesNetworkForce() throws Exception
    {
        LifecycleRegistry lifecycle = (LifecycleRegistry)ProcessLifecycleOwner.get().getLifecycle();
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
            .edit()
            .putBoolean("supernova_onboarding_complete", true)
            .commit();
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
                assertTrue(intent.getBooleanExtra("FORCE_AFTER_NETWORK_SCAN", false));
                return intent.getComponent();
            }
        };
        Intent intent = new Intent(context, AutoScrapeService.class).putExtra("FORCE_AFTER_NETWORK_SCAN", true);
        assertNotNull(ScanMetadataHandoff.request(context, intent));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, starts[0]);
        assertTrue(
            context.getSharedPreferences("scan-metadata-handoff", Context.MODE_PRIVATE).getBoolean("pending", false));
        lifecycle.setCurrentState(Lifecycle.State.STARTED);
        assertEquals(1, starts[0]);
        assertFalse(
            context.getSharedPreferences("scan-metadata-handoff", Context.MODE_PRIVATE).getBoolean("pending", false));
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        lifecycle.setCurrentState(Lifecycle.State.STARTED);
        assertEquals(1, starts[0]);
    }
}
