package com.archos.mediaprovider.video;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;

/**
 * P96 (owner, 4 Dec 2026; Supernova 0.158.20): scanning again and again. A source scanned in the last six hours is not
 * scanned again by itself (start, return to the app, the timer); Scan library and Scan one source always scan. No
 * automatic scan while a video plays. The app and the scanner process share these answers through files (their
 * settings caches are not shared), and only one of them starts a scan at a time.
 */
public final class ScanRest
{
    /** Six hours between automatic scans. */
    public static final long REST_MS = 6L * 60 * 60 * 1000;
    /** A "playing" mark older than this is left from a crash and ignored. */
    static final long PLAYING_STALE_MS = 12L * 60 * 60 * 1000;
    private static final String STARTED = "supernova-scan-started";
    private static final String PLAYING = "supernova-playing";
    private static final String LOCK = "supernova-scan.lock";

    private ScanRest()
    {
    }

    /** True when an automatic scan must wait: one started under six hours ago, or a video is playing. Pure. */
    public static boolean holds(long now, long lastStarted, long playingSince)
    {
        if (playingSince > 0 && now - playingSince < PLAYING_STALE_MS)
            return true;
        return lastStarted > 0 && now - lastStarted >= 0 && now - lastStarted < REST_MS;
    }

    public static boolean holdsAutomatic(Context context)
    {
        return holds(System.currentTimeMillis(), stamp(context, STARTED), stamp(context, PLAYING));
    }

    /** A scan (automatic or asked for) is starting now. */
    public static void started(Context context)
    {
        touch(new File(context.getFilesDir(), STARTED));
    }

    /** The player says a video is playing (true) or has stopped (false). */
    public static void playing(Context context, boolean playing)
    {
        File mark = new File(context.getFilesDir(), PLAYING);
        if (playing)
            touch(mark);
        else if (mark.exists() && !mark.delete())
            mark.setLastModified(1);
    }

    /**
     * Runs {@code work} only if no other process is starting a scan at this moment; false when another was. One
     * scanner per source: the app and the scanner process never both start the same scan.
     */
    public static boolean alone(Context context, Runnable work)
    {
        File file = new File(context.getFilesDir(), LOCK);
        try (RandomAccessFile handle = new RandomAccessFile(file, "rw");
             FileChannel channel = handle.getChannel())
        {
            FileLock lock;
            try
            {
                lock = channel.tryLock();
            }
            catch (OverlappingFileLockException sameProcess)
            {
                return false;
            }
            if (lock == null)
                return false;
            try
            {
                work.run();
            }
            finally
            {
                lock.release();
            }
            return true;
        }
        catch (IOException unavailable)
        {
            work.run();
            return true;
        }
    }

    private static long stamp(Context context, String name)
    {
        File file = new File(context.getFilesDir(), name);
        return file.exists() ? file.lastModified() : 0;
    }

    private static void touch(File file)
    {
        try
        {
            if (!file.exists())
                new java.io.FileOutputStream(file).close();
            file.setLastModified(System.currentTimeMillis());
        }
        catch (IOException ignored)
        {
            // Without the mark the next automatic scan simply isn't held back.
        }
    }
}
