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
import android.content.SharedPreferences;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.ProcessLifecycleOwner;
import java.util.concurrent.atomic.AtomicInteger;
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
        AtomicInteger starts = new AtomicInteger();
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
                starts.incrementAndGet();
                assertTrue(intent.getBooleanExtra("FORCE_AFTER_NETWORK_SCAN", false));
                return intent.getComponent();
            }
        };
        Intent intent = new Intent(context, AutoScrapeService.class).putExtra("FORCE_AFTER_NETWORK_SCAN", true);
        assertNotNull(ScanMetadataHandoff.request(context, intent));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, starts.get());
        assertTrue(
            context.getSharedPreferences("scan-metadata-handoff", Context.MODE_PRIVATE).getBoolean("pending", false));
        lifecycle.setCurrentState(Lifecycle.State.STARTED);
        // R271 (0.159.4): the waiting request is read on a thread of its own, so it is sent a moment later.
        SharedPreferences handoff = context.getSharedPreferences("scan-metadata-handoff", Context.MODE_PRIVATE);
        for (int tries = 0; tries < 100 && handoff.getBoolean("pending", false); tries++)
            Thread.sleep(50);
        assertFalse(handoff.getBoolean("pending", false));
        assertEquals(1, starts.get());
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        lifecycle.setCurrentState(Lifecycle.State.STARTED);
        Thread.sleep(300);
        assertEquals(1, starts.get());
    }
}
