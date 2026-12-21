package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class ScanProcessLockTest
{
    public static void main(String[] args) throws Exception
    {
        try (ScanProcessLock lease = ScanProcessLock.acquire(new File(args[0]), () -> false))
        {
            Files.writeString(new File(args[1]).toPath(), "acquired");
        }
    }

    @Test public void secondProcessCannotScanUntilFirstProcessReleasesLease() throws Exception
    {
        File directory = Files.createTempDirectory("scan-process-lock").toFile();
        File lock = new File(directory, "scan.lock");
        File entered = new File(directory, "entered");
        Process child = null;
        try
        {
            try (ScanProcessLock lease = ScanProcessLock.acquire(lock, () -> false))
            {
                child = new ProcessBuilder(new File(System.getProperty("java.home"), "bin/java").toString(), "-cp",
                                           System.getProperty("java.class.path"), ScanProcessLockTest.class.getName(),
                                           lock.toString(), entered.toString())
                            .inheritIO()
                            .start();
                assertFalse(child.waitFor(200, TimeUnit.MILLISECONDS));
                assertFalse(entered.exists());
                assertThrows(InterruptedIOException.class, () -> ScanProcessLock.acquire(lock, () -> true));
            }
            assertTrue(child.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue());
            assertTrue(entered.exists());
        }
        finally
        {
            if (child != null)
                child.destroyForcibly();
            entered.delete();
            lock.delete();
            directory.delete();
        }
    }

    /** X4 (0.158): a scan that already holds the lease (waiting its turn) takes it again without waiting on itself. */
    @Test public void theHolderTakesTheLeaseAgainWithoutWaiting() throws Exception
    {
        File lock = File.createTempFile("scan", ".lock");
        try (ScanProcessLock outer = ScanProcessLock.acquire(lock, () -> false))
        {
            try (ScanProcessLock inner = ScanProcessLock.acquire(lock, () -> false))
            {
                assertTrue(lock.exists());
            }
            // Still held after the inner one closes: another holder would still have to wait.
            assertThrows(InterruptedIOException.class, () -> ScanProcessLock.acquire(lock, () -> true));
        }
        try (ScanProcessLock again = ScanProcessLock.acquire(lock, () -> false))
        {
            assertTrue(lock.exists());
        }
        finally
        {
            lock.delete();
        }
    }
}
