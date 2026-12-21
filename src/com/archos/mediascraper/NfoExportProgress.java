package com.archos.mediascraper;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Reports completed export tasks, not rows merely dispatched to NfoWriter's queue. */
public final class NfoExportProgress
{
    public enum Outcome
    {
        WRITTEN,
        SKIPPED_READ_ONLY,
        FAILED,
        CANCELLED,
        UNREPORTED
    }
    public static final class Snapshot
    {
        public final long jobId;
        public final int done;
        public final int total;
        public final String currentTitle;
        public final boolean finished;
        public final boolean cancelled;
        public final int written, skippedReadOnly, failed;

        Snapshot(long jobId, int done, int total, String currentTitle, boolean finished)
        {
            this(jobId, done, total, currentTitle, finished, false, 0, 0, 0);
        }
        Snapshot(long jobId, int done, int total, String currentTitle, boolean finished, boolean cancelled, int written,
                 int skippedReadOnly, int failed)
        {
            this.cancelled = cancelled;
            this.written = written;
            this.skippedReadOnly = skippedReadOnly;
            this.failed = failed;
            this.jobId = jobId;
            this.done = done;
            this.total = total;
            this.currentTitle = currentTitle;
            this.finished = finished;
        }
    }

    public static final class Tracker
    {
        private final long jobId;
        private final int total;
        private int done;
        private int written, skipped, failed;
        private boolean finished, cancelled;

        private Tracker(int total)
        {
            this.total = Math.max(0, total);
            jobId = IDS.incrementAndGet();
            publish(new Snapshot(jobId, 0, this.total, "", this.total == 0));
        }

        public synchronized void completed(String title)
        {
            completed(title, Outcome.UNREPORTED);
        }
        public synchronized void completed(String title, Outcome outcome)
        {
            if (finished || done >= total)
                return;
            if (outcome == Outcome.CANCELLED)
            {
                cancelled = true;
                return;
            }
            done++;
            if (outcome == Outcome.WRITTEN)
                written++;
            else if (outcome == Outcome.SKIPPED_READ_ONLY)
                skipped++;
            else if (outcome == Outcome.FAILED)
                failed++;
            publish(new Snapshot(jobId, done, total, title == null ? "" : title, done == total, cancelled, written,
                                 skipped, failed));
        }
        public synchronized void finish()
        {
            finish(false);
        }
        public synchronized void finish(boolean cancelled)
        {
            this.cancelled |= cancelled;
            finished = true;
            if (current.jobId == jobId)
                publish(new Snapshot(jobId, done, total, current.currentTitle, true, this.cancelled, written, skipped,
                                     failed));
        }
    }

    private static final AtomicLong IDS = new AtomicLong();
    private static final CopyOnWriteArrayList<Consumer<Snapshot>> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile Snapshot current = new Snapshot(0, 0, 0, "", true);

    public static Tracker begin(int total)
    {
        return new Tracker(total);
    }

    public static Snapshot current()
    {
        return current;
    }

    public static AutoCloseable listen(Executor executor, Consumer<Snapshot> listener)
    {
        AtomicBoolean active = new AtomicBoolean(true);
        Consumer<Snapshot> dispatch = snapshot -> executor.execute(() -> {
            if (active.get())
                listener.accept(snapshot);
        });
        LISTENERS.add(dispatch);
        dispatch.accept(current);
        return () ->
        {
            active.set(false);
            LISTENERS.remove(dispatch);
        };
    }

    private static synchronized void publish(Snapshot snapshot)
    {
        if (snapshot.jobId < current.jobId)
            return;
        current = snapshot;
        for (Consumer<Snapshot> listener : LISTENERS)
        {
            try
            {
                listener.accept(snapshot);
            }
            catch (RuntimeException ignored)
            {
                // A detached/rejected UI executor must never abort an export.
            }
        }
    }

    private NfoExportProgress()
    {
    }
}
