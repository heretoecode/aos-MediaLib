package com.archos.medialib;

import java.io.IOException;
import java.util.Map;
import java.util.WeakHashMap;

/** Recovery is independent of diagnostic logging. Owner identity fences metadata and obsolete backend reads. */
public final class PlaybackReadEvents
{
    public interface Listener
    {
        void failed(Object owner, IOException cause);
    }
    private static volatile Listener listener;
    private static final Map<Object, PlaybackReadGuard> GUARDS = new WeakHashMap<>();
    private static final Map<Object, Boolean> PAUSED = new WeakHashMap<>();

    public static void install(Listener value)
    {
        listener = value;
    }
    public static synchronized void register(Object owner, PlaybackReadGuard guard)
    {
        GUARDS.put(owner, guard);
        guard.paused(Boolean.TRUE.equals(PAUSED.get(owner)));
    }
    public static synchronized void unregister(Object owner, PlaybackReadGuard guard)
    {
        if (GUARDS.get(owner) == guard)
        {
            GUARDS.remove(owner);
            PAUSED.remove(owner);
        }
    }
    public static synchronized boolean paused(Object owner, boolean paused)
    {
        if (owner == null)
            return false;
        PAUSED.put(owner, paused);
        PlaybackReadGuard guard = GUARDS.get(owner);
        if (guard == null)
            return false;
        guard.paused(paused);
        return true;
    }
    public static void failed(Object owner, IOException cause)
    {
        Listener sink = listener;
        if (sink != null)
            sink.failed(owner, cause);
    }
    private PlaybackReadEvents()
    {
    }
}
