package com.archos.mediaprovider.video;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import java.util.UUID;

/** Worker-local, bounded telemetry; never changes import decisions or records individual media locations. */
public final class PreviewLocalImportTrace
{
    private static final ThreadLocal<PreviewLocalImportTrace> CURRENT = new ThreadLocal<>();
    private static final java.util.Map<android.os.Message, PreviewLocalImportTrace> QUEUED =
        new java.util.IdentityHashMap<>();
    private android.os.Handler owner;
    private String trigger = "native_import";
    private final Context context;
    private final String batch = UUID.randomUUID().toString(), mode;
    private final long started = SystemClock.elapsedRealtime();
    private long checked, added, updated, lastProgress;
    private int removed = -1;
    private boolean partial, countsKnown;
    private String sourceLocation = "";
    /** R35: which storages and folders the import reads, and why. */
    private String scope = "";
    private PreviewLocalImportTrace(Context context, boolean full)
    {
        this.context = context;
        mode = full ? "full" : "incremental";
    }
    public static void begin(Context context, boolean full)
    {
        ScanFailure.begin();
        ScanFailure.stage("local_import");
        PreviewLocalImportTrace trace = CURRENT.get();
        if (trace == null)
            trace = new PreviewLocalImportTrace(context, full);
        CURRENT.set(trace);
        trace.emit("started");
    }
    public static synchronized void queued(Context context, android.os.Handler owner, android.os.Message message,
                                           boolean full)
    {
        PreviewLocalImportTrace trace = new PreviewLocalImportTrace(context, full);
        trace.owner = owner;
        String trigger = message.getData().getString("preview_trigger");
        if (java.util.Arrays.asList("startup", "resume", "content_change", "android_scan").contains(trigger))
            trace.trigger = trigger;
        QUEUED.put(message, trace);
        trace.emit("requested");
        trace.emit("queued");
    }
    public static synchronized void starting(android.os.Message message)
    {
        PreviewLocalImportTrace trace = QUEUED.remove(message);
        if (trace != null)
            CURRENT.set(trace);
    }
    public static synchronized void rejected(android.os.Message message)
    {
        PreviewLocalImportTrace trace = QUEUED.remove(message);
        if (trace != null)
            trace.emit("cancelled");
    }
    public static synchronized void cancelQueued(android.os.Handler owner)
    {
        java.util.Iterator<PreviewLocalImportTrace> iterator = QUEUED.values().iterator();
        while (iterator.hasNext())
        {
            PreviewLocalImportTrace trace = iterator.next();
            if (trace.owner == owner)
            {
                iterator.remove();
                trace.emit("cancelled");
            }
        }
    }
    public static void source(String path)
    {
        PreviewLocalImportTrace trace = CURRENT.get();
        if (trace != null && path != null)
        {
            android.net.Uri uri = android.net.Uri.parse(path);
            java.util.List<String> parts = uri.getPathSegments();
            trace.sourceLocation = "";
            if (parts.size() >= 2 && "storage".equals(parts.get(0)))
            {
                trace.sourceLocation = "/storage/" + parts.get(1);
                if ("emulated".equals(parts.get(1)) && parts.size() >= 3)
                    trace.sourceLocation += "/" + parts.get(2);
            }
            else if (parts.size() >= 3 && "mnt".equals(parts.get(0)) && "media_rw".equals(parts.get(1)))
                trace.sourceLocation = "/storage/" + parts.get(2);
        }
    }

    public static void scope(String words)
    {
        PreviewLocalImportTrace trace = CURRENT.get();
        if (trace != null && words != null)
        {
            trace.scope = words.length() > 400 ? words.substring(0, 400) : words;
            trace.emit("scope");
        }
    }

    public static void checked()
    {
        PreviewLocalImportTrace t = CURRENT.get();
        if (t != null)
        {
            t.checked++;
            long now = SystemClock.elapsedRealtime();
            if (now - t.lastProgress >= 1000)
            {
                t.lastProgress = now;
                t.emit("indexing");
            }
        }
    }
    public static void reconciled(int added, int updated)
    {
        reconciled(added, updated, -1);
    }
    public static void reconciled(int added, int updated, int removed)
    {
        PreviewLocalImportTrace t = CURRENT.get();
        if (t != null)
        {
            t.removed = removed;
            t.added = Math.max(0, added);
            t.updated = Math.max(0, updated);
            t.countsKnown = added >= 0 && updated >= 0;
            t.emit("reconciled");
        }
    }
    public static void problem(String stage, Throwable failure)
    {
        ScanFailure.record(stage, failure);
        problem();
    }
    public static void problem()
    {
        PreviewLocalImportTrace t = CURRENT.get();
        if (t != null)
            t.partial = true;
    }
    public static void phase(String phase)
    {
        PreviewLocalImportTrace t = CURRENT.get();
        if (t != null &&
            java.util.Arrays.asList("metadata_queued", "metadata_failed", "metadata_skipped").contains(phase))
        {
            if ("metadata_failed".equals(phase))
                t.partial = true;
            t.emit(phase);
        }
    }
    public static void finish(boolean returned, boolean interrupted)
    {
        PreviewLocalImportTrace t = CURRENT.get();
        if (t == null)
            return;
        try
        {
            if (returned && !interrupted && !t.partial)
                ScanSchedulePolicy.completed(t.context);
            t.emit(interrupted ? "cancelled" : !returned ? "failed" : t.partial ? "partial" : "complete");
        }
        finally
        {
            CURRENT.remove();
        }
    }
    private void emit(String phase)
    {
        try
        {
            context.sendBroadcast(
                ScanFailure.attach(new Intent(context.getPackageName() + ".LOCAL_IMPORT_LIFECYCLE")
                                       .setPackage(context.getPackageName())
                                       .putExtra("batch_id", batch)
                                       .putExtra("phase", phase)
                                       .putExtra("mode", mode)
                                       .putExtra("trigger", trigger)
                                       .putExtra("checked", checked)
                                       .putExtra("total", "complete".equals(phase) ? checked : -1L)
                                       .putExtra("source_location", sourceLocation)
                                       .putExtra("scope", scope)
                                       .putExtra("added", countsKnown ? added : -1L)
                                       .putExtra("removed", removed)
                                       .putExtra("updated", countsKnown ? updated : -1L)
                                       .putExtra("counts_known", countsKnown)
                                       .putExtra("source_kind", "local")
                                       .putExtra("elapsed_ms", Math.max(0, SystemClock.elapsedRealtime() - started))));
        }
        catch (RuntimeException ignored)
        { /* Telemetry must not interrupt indexing. */
        }
    }
    private PreviewLocalImportTrace()
    {
        throw new AssertionError();
    }
}
