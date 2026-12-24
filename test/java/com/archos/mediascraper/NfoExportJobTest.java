package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mockStatic;
import android.content.Context;
import android.content.ContentResolver;

import android.app.Application;
import android.database.MatrixCursor;
import android.net.Uri;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(application = Application.class, sdk = 30) public class NfoExportJobTest
{
    private NfoExportJob.Target target(String path)
    {
        return new NfoExportJob.Target(1, Uri.parse(path), "Library title", 7, BaseTags.MOVIE, 45, 67, 89, 100);
    }
    @Test public void preflightIncludesUnmatchedVideosAndCountsPutioWithoutOpeningTransport() throws Exception
    {
        MatrixCursor rows = new MatrixCursor(NfoExportJob.PROJECTION);
        rows.addRow(new Object[] {1, "/storage/drive/One.mkv", "One", 7, 1, 45, 67, 89, 100});
        rows.addRow(new Object[] {2, "webdavs://webdav.put.io/Films/Two.mkv", "Two", 0, 0, 0, 0, 0, 0});
        NfoExportJob.Plan plan = NfoExportJob.fromCursor(rows);
        assertTrue(rows.isClosed());
        assertEquals(2, plan.total);
        assertEquals(1, plan.knownReadOnly);
        assertThrows(java.io.IOException.class, () -> NfoExportJob.fromCursor(null));
    }
    @Test public void completedWritesReadOnlyAndFailuresHaveDistinctCounts() throws Exception
    {
        AtomicInteger writes = new AtomicInteger(), checked = new AtomicInteger();
        NfoExportJob.Plan plan = new NfoExportJob.Plan(List.of(target("webdavs://webdav.put.io/Films/One.mkv"),
                                                               target("file:///readonly.mkv"), target("file:///ok.mkv"),
                                                               target("file:///failed.mkv")));
        NfoExportJob.Job job = NfoExportJob.start(plan, new NfoExportJob.Backend() {
            @Override public boolean readOnly(NfoExportJob.Target row)
            {
                checked.incrementAndGet();
                return row.file().getPath().equals("/readonly.mkv");
            }
            @Override
            public NfoExportProgress.Outcome write(NfoExportJob.Target row, NfoExportCancellation cancellation)
            {
                writes.incrementAndGet();
                return row.file().getPath().equals("/failed.mkv") ? NfoExportProgress.Outcome.FAILED
                                                                  : NfoExportProgress.Outcome.WRITTEN;
            }
        });
        job.await();
        NfoExportProgress.Snapshot value = NfoExportProgress.current();
        assertTrue(value.finished);
        assertFalse(value.cancelled);
        assertEquals(4, value.done);
        assertEquals(1, value.written);
        assertEquals(2, value.skippedReadOnly);
        assertEquals(1, value.failed);
        assertEquals(2, writes.get());
        assertEquals(3, checked.get());
    }
    @Test public void progressDoesNotCountAWriteBeforeCompletionAndCancelStopsBeforeTheNextFile() throws Exception
    {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger writes = new AtomicInteger();
        NfoExportJob.Backend backend = new NfoExportJob.Backend() {
            @Override public boolean readOnly(NfoExportJob.Target row)
            {
                return false;
            }
            @Override
            public NfoExportProgress.Outcome write(NfoExportJob.Target row, NfoExportCancellation cancellation)
                throws Exception
            {
                writes.incrementAndGet();
                entered.countDown();
                release.await(60, TimeUnit.SECONDS);
                cancellation.check();
                return NfoExportProgress.Outcome.WRITTEN;
            }
        };
        NfoExportJob.Plan plan = new NfoExportJob.Plan(List.of(target("file:///one.mkv"), target("file:///two.mkv")));
        NfoExportJob.Job job = NfoExportJob.start(plan, backend);
        try
        {
            assertTrue(entered.await(60, TimeUnit.SECONDS));
            assertEquals(0, NfoExportProgress.current().done);
            assertThrows(IllegalStateException.class, () -> NfoExportJob.start(plan, backend));
            job.cancel();
        }
        finally
        {
            release.countDown();
            job.await();
        }
        assertTrue(NfoExportProgress.current().cancelled);
        assertTrue(NfoExportProgress.current().finished);
        assertEquals(0, NfoExportProgress.current().done);
        assertEquals(1, writes.get());
        NfoExportJob.Job next = NfoExportJob.start(new NfoExportJob.Plan(List.of()), backend);
        next.await();
        assertFalse(NfoExportProgress.current().cancelled);
        assertTrue(NfoExportProgress.current().finished);
    }
    @Test public void deletedOrChangedPreflightIdentityFailsBeforeBuildingTagsOrWriting() throws Exception
    {
        Context context = mock(Context.class);
        ContentResolver resolver = mock(ContentResolver.class);
        when(context.getContentResolver()).thenReturn(resolver);
        when(resolver.query(any(Uri.class), any(String[].class), any(String.class), any(String[].class),
                            nullable(String.class)))
            .thenReturn(new MatrixCursor(new String[] {"_id"}));
        try (var writer = mockStatic(NfoWriter.class); var tags = mockStatic(TagsFactory.class))
        {
            NfoExportProgress.Outcome outcome =
                new NfoExportJob.NativeBackend(context).write(target("file:///one.mkv"), new NfoExportCancellation());
            assertEquals(NfoExportProgress.Outcome.FAILED, outcome);
            writer.verifyNoInteractions();
            tags.verifyNoInteractions();
        }
    }
}
