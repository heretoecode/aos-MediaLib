package com.archos.mediaprovider.video;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.function.BooleanSupplier;

/** A kernel-owned lease: all local/network import workers, including different app processes, serialize writes. */
public final class ScanProcessLock implements AutoCloseable
{
    private final RandomAccessFile owner;
    private final FileLock lease;

    private ScanProcessLock(RandomAccessFile owner, FileLock lease)
    {
        this.owner = owner;
        this.lease = lease;
    }

    public static ScanProcessLock acquire(File file, BooleanSupplier cancelled) throws IOException
    {
        RandomAccessFile owner = new RandomAccessFile(file, "rw");
        boolean acquired = false;
        try
        {
            FileChannel channel = owner.getChannel();
            while (true)
            {
                if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
                {
                    throw new InterruptedIOException("Scan lock wait cancelled");
                }
                FileLock lease = null;
                try
                {
                    lease = channel.tryLock();
                }
                catch (OverlappingFileLockException busy)
                {
                    // Another worker in this VM owns it; the same path is locked across VMs too.
                }
                if (lease != null)
                {
                    acquired = true;
                    return new ScanProcessLock(owner, lease);
                }
                try
                {
                    Thread.sleep(25);
                }
                catch (InterruptedException interrupted)
                {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Scan lock wait interrupted");
                }
            }
        }
        finally
        {
            if (!acquired)
            {
                owner.close();
            }
        }
    }

    @Override public void close() throws IOException
    {
        try
        {
            lease.release();
        }
        finally
        {
            owner.close();
        }
    }
}
