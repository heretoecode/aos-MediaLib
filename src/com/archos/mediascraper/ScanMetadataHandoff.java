package com.archos.mediascraper;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;
import com.archos.mediaprovider.video.ScanFailure;
import java.io.IOException;

/** A completed import must not use startService from the background on Android O+. */
public final class ScanMetadataHandoff
{
    private static boolean installed;
    private static final String PENDING = "pending";
    private static final String FORCE = "force";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static SharedPreferences prefs(Context context)
    {
        return context.getSharedPreferences("scan-metadata-handoff", Context.MODE_PRIVATE);
    }

    public static void install(Context context)
    {
        Context app = context.getApplicationContext();
        MAIN.post(() -> {
            synchronized (ScanMetadataHandoff.class)
            {
                if (installed)
                    return;
                installed = true;
            }
            ProcessLifecycleOwner.get().getLifecycle().addObserver(new DefaultLifecycleObserver() {
                @Override public void onStart(LifecycleOwner owner)
                {
                    drain(app);
                }
            });
            if (ProcessLifecycleOwner.get().getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED))
            {
                drain(app);
            }
        });
    }

    static synchronized ComponentName request(Context context, Intent intent) throws IOException
    {
        install(context);
        SharedPreferences prefs = prefs(context);
        boolean forced = prefs.getBoolean(FORCE, false) || intent.getBooleanExtra("FORCE_AFTER_NETWORK_SCAN", false);
        if (!keep(prefs.edit().putBoolean(PENDING, true).putBoolean(FORCE, forced)))
        {
            throw new IOException("Cannot preserve metadata handoff");
        }
        if (!ProcessLifecycleOwner.get().getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED))
        {
            ScanFailure.stage("metadata_deferred_until_foreground");
            return new ComponentName(context, AutoScrapeService.class);
        }
        intent.putExtra("FORCE_AFTER_NETWORK_SCAN", forced);
        ComponentName started = context.startService(intent);
        if (started == null)
        {
            throw new IOException("Metadata service not resolved");
        }
        keep(prefs.edit().remove(PENDING).remove(FORCE));
        return started;
    }

    /** Waits for the disk only off the screen's own thread; on it, the change is written a moment later. */
    private static boolean keep(SharedPreferences.Editor change)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            change.apply();
            return true;
        }
        return change.commit();
    }

    /** 0.159.4 (R271): read and written on a thread of its own; waiting for the settings file held the screen up. */
    private static void drain(Context context)
    {
        Thread worker = new Thread(() -> {
            if (prefs(context).getBoolean(PENDING, false))
            {
                AutoScrapeService.requestService(context);
            }
        }, "ScanMetadataHandoff");
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    /** Explicit Stop must not restart identification when the process next enters the foreground. */
    public static synchronized void cancelPending(Context context)
    {
        prefs(context).edit().remove(PENDING).remove(FORCE).commit();
    }

    private ScanMetadataHandoff()
    {
    }
}
