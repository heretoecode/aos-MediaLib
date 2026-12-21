package com.archos.mediascraper;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;

/** Owns only this job's streams; cancellation never closes shared protocol sessions. */
final class NfoExportCancellation
{
    private volatile boolean cancelled;
    private final Set<OutputStream> streams = new HashSet<>();

    boolean cancelled()
    {
        return cancelled;
    }
    void check() throws InterruptedIOException
    {
        if (cancelled || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("NFO export stopped");
    }
    void cancel()
    {
        Set<OutputStream> closing;
        synchronized (this)
        {
            if (cancelled)
                return;
            cancelled = true;
            closing = new HashSet<>(streams);
        }
        if (!closing.isEmpty())
        {
            Thread cleanup = new Thread(() -> {
                for (OutputStream output : closing)
                    try
                    {
                        output.close();
                    }
                    catch (IOException ignored)
                    {
                        // The writer owns outcome reporting and partial-file cleanup.
                    }
            }, "NfoExportCancel");
            cleanup.setDaemon(true);
            cleanup.start();
        }
    }
    synchronized OutputStream own(OutputStream output) throws IOException
    {
        if (output == null)
            throw new IOException("NFO output unavailable");
        if (cancelled)
        {
            output.close();
            check();
        }
        streams.add(output);
        return new FilterOutputStream(output) {
            @Override public void write(byte[] bytes, int offset, int count) throws IOException
            {
                check();
                out.write(bytes, offset, count);
            }
            @Override public void write(int value) throws IOException
            {
                check();
                out.write(value);
            }
            @Override public void flush() throws IOException
            {
                check();
                out.flush();
            }
            @Override public void close() throws IOException
            {
                try
                {
                    out.close();
                }
                finally
                {
                    synchronized (NfoExportCancellation.this)
                    {
                        streams.remove(output);
                    }
                }
            }
        };
    }
}
