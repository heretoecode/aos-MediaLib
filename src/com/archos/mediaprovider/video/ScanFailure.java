package com.archos.mediaprovider.video;

import android.content.Intent;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Worker-local failure evidence, transported only to the app's package-scoped lifecycle recorder. */
public final class ScanFailure
{
    private static final ThreadLocal<ScanFailure> CURRENT = ThreadLocal.withInitial(ScanFailure::new);
    private String stage = "dispatch";
    private Throwable failure;

    public static void begin()
    {
        CURRENT.remove();
    }

    public static void stage(String stage)
    {
        if (CURRENT.get().failure == null)
        {
            CURRENT.get().stage = stage;
        }
    }

    /** D2 (0.158.8): where this worker's scan is now, so a cut-short wait for the lock is told from a failure. */
    public static String currentStage()
    {
        return CURRENT.get().stage;
    }

    public static void record(String stage, Throwable failure)
    {
        ScanFailure current = CURRENT.get();
        if (current.failure == null)
        {
            current.stage = stage;
            current.failure = failure;
        }
    }

    public static Intent attach(Intent event)
    {
        ScanFailure current = CURRENT.get();
        event.putExtra("failure_stage", current.stage);
        if (current.failure != null)
        {
            StringWriter trace = new StringWriter();
            current.failure.printStackTrace(new PrintWriter(trace));
            event.putExtra("failure_class", current.failure.getClass().getName());
            event.putExtra("failure_message", current.failure.getMessage());
            event.putExtra("failure_trace", trace.toString());
        }
        return event;
    }

    private ScanFailure()
    {
    }
}
