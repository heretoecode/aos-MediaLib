package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ServiceConnection;
import android.database.MatrixCursor;
import android.os.IBinder;

import com.archos.mediaprovider.MediaRetrieverServiceClient;
import com.archos.mediaprovider.ThreadGate;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.159.5 (NOVA 4c516d6): a metadata scan went on asking for page after page of files once the process that reads
 * them had gone, each page failing at its first file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 28)
public class ScanStopsWithItsReaderTest
{
    private static final int PAGE = 2500;
    private final Application app = RuntimeEnvironment.getApplication();
    private final ContentResolver resolver = mock(ContentResolver.class);
    private final MediaRetrieverServiceClient reader = mock(MediaRetrieverServiceClient.class);
    private final List<String> asked = new ArrayList<>();
    private VideoStoreImportImpl importer;

    @Before
    public void setUp() throws Exception
    {
        importer = new VideoStoreImportImpl(app);
        ReflectionHelpers.<MediaRetrieverServiceClient>getField(importer, "mMediaRetrieverServiceClient")
            .unbindAndDestroy();
        ReflectionHelpers.setField(importer, "mMediaRetrieverServiceClient", reader);
        when(resolver.applyBatch(any(), any())).thenReturn(new ContentProviderResult[] {new ContentProviderResult(1)});
        when(resolver.query(eq(VideoStoreInternal.FILES), any(), any(), any(), any())).thenAnswer(call -> {
            String where = call.getArgument(2);
            asked.add(where.substring(where.lastIndexOf('>') + 1).trim());
            return page(asked.size());
        });
    }

    @After
    public void tearDown()
    {
        importer.destroy();
    }

    @Test
    public void aScanWhoseReaderHasGoneStopsAtThatPage() throws Exception
    {
        when(reader.getMetadata(any(), any(), any()))
            .thenThrow(new MediaRetrieverServiceClient.ServiceManagementException("Unbound from Service."));
        importer.doScan(resolver, app, mock(Blacklist.class), null);
        assertEquals("one page asked for, not all four", 1, asked.size());
    }

    @Test
    public void nothingWrittenStopsTheScanToo() throws Exception
    {
        when(resolver.applyBatch(any(), any())).thenReturn(new ContentProviderResult[] {new ContentProviderResult(0)});
        importer.doScan(resolver, app, mock(Blacklist.class), "/pictures");
        assertEquals(1, asked.size());
    }

    @Test
    public void aLateAnswerFromTheReaderNeverReopensAClosedOne()
    {
        MediaRetrieverServiceClient client = new MediaRetrieverServiceClient(app);
        ServiceConnection connection = ReflectionHelpers.getField(client, "mConnection");
        ThreadGate gate = ReflectionHelpers.getField(client, "mThreadGate");
        client.unbindAndDestroy();
        connection.onServiceConnected(null, mock(IBinder.class));
        connection.onServiceDisconnected(null);
        assertEquals(ThreadGate.BROKEN, gate.getState());
        assertNull(ReflectionHelpers.getField(client, "mDelegate"));
    }

    /** Four pages of made-up files, the first three full. */
    private MatrixCursor page(int number)
    {
        assertTrue("the scan must end", number <= 4);
        MatrixCursor page = new MatrixCursor(new String[] {"_id", "_data", "ArchosMediaScraper_id"});
        int rows = number < 4 ? PAGE : 1;
        for (int i = 0; i < rows; i++)
        {
            long id = (number - 1L) * PAGE + i + 1;
            page.addRow(new Object[] {id, "/films/Made-up Film " + id + ".mkv", 0});
        }
        return page;
    }
}
