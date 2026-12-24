package com.archos.medialib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class PlaybackReadGuardTest
{
    @Test(timeout = 5000)
    public void fakeServerDropsIdleConnectionOldBytesArePoisonedAndFreshGenerationSucceeds() throws Exception
    {
        AtomicInteger failures = new AtomicInteger();
        CountDownLatch paused = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0))
        {
            server.setSoTimeout(3000);
            CompletableFuture<Void> serving = CompletableFuture.runAsync(() -> {
                try
                {
                    try (Socket first = server.accept())
                    {
                        first.getOutputStream().write(new byte[] {1, 2, 3, 4});
                        first.getOutputStream().flush();
                        if (!paused.await(60, TimeUnit.SECONDS))
                            throw new IOException("Pause not reached");
                        // An idle server drops a response whose Content-Length promised eight bytes.
                    }
                    try (Socket second = server.accept())
                    {
                        second.getOutputStream().write(new byte[] {5, 6, 7, 8, 9, 10, 11, 12});
                    }
                }
                catch (Exception failure)
                {
                    throw new RuntimeException(failure);
                }
            });
            try (PlaybackReadGuard old = new PlaybackReadGuard(failure -> failures.incrementAndGet());
                 Socket first = new Socket("127.0.0.1", server.getLocalPort()))
            {
                InputStream input = old.wrap(first.getInputStream(), 8);
                assertEquals(4, input.readNBytes(4).length);
                old.paused(true);
                paused.countDown();
                old.paused(false);
                assertThrows(EOFException.class, input::read);
                assertThrows(IOException.class, input::read);
                assertEquals(1, failures.get());
            }
            try (PlaybackReadGuard fresh = new PlaybackReadGuard(failure -> failures.incrementAndGet());
                 Socket second = new Socket("127.0.0.1", server.getLocalPort()))
            {
                InputStream input = fresh.wrap(second.getInputStream(), 8);
                assertEquals(8, input.readNBytes(8).length);
                assertEquals(-1, input.read());
            }
            serving.get(60, TimeUnit.SECONDS);
            assertEquals(1, failures.get());
        }
    }

    @Test(timeout = 5000) public void pauseBudgetIsSharedAndLateGuardRegistrationHonorsPause() throws Exception
    {
        Object owner = new Object();
        assertFalse(PlaybackReadEvents.paused(owner, true));
        PlaybackReadGuard guard = new PlaybackReadGuard(failure -> { throw new AssertionError(failure); });
        PlaybackReadEvents.register(owner, guard);
        try
        {
            InputStream input = guard.wrap(new ByteArrayInputStream(new byte[70000]), 70000);
            assertEquals(65536, input.readNBytes(65536).length);
            CompletableFuture<Integer> blocked = CompletableFuture.supplyAsync(() -> {
                try
                {
                    return input.read();
                }
                catch (IOException failure)
                {
                    throw new RuntimeException(failure);
                }
            });
            assertThrows(TimeoutException.class, () -> blocked.get(50, TimeUnit.MILLISECONDS));
            assertTrue(PlaybackReadEvents.paused(owner, false));
            assertEquals(Integer.valueOf(0), blocked.get(60, TimeUnit.SECONDS));
        }
        finally
        {
            guard.close();
            PlaybackReadEvents.unregister(owner, guard);
        }
    }

    @Test public void intentionalCloseDoesNotReportReadFailureAndLateInputsAreClosed() throws Exception
    {
        AtomicInteger failures = new AtomicInteger(), closes = new AtomicInteger();
        PlaybackReadGuard guard = new PlaybackReadGuard(failure -> failures.incrementAndGet());
        guard.close();
        InputStream late = new ByteArrayInputStream(new byte[4]) {
            @Override public void close()
            {
                closes.incrementAndGet();
            }
        };
        assertThrows(IOException.class, () -> guard.wrap(late, 4));
        assertEquals(1, closes.get());
        assertEquals(0, failures.get());
    }
}
