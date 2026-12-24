package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.archos.mediaprovider.VideoDb;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** R347 (the audit's soak): every scan of this device left a thread behind, waiting for DVD folders that never came. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 33)
public class ScanThreadsTest
{
    private SQLiteDatabase db;
    private VideoStoreImportService service;

    @Before
    public void open()
    {
        db = VideoDb.get(RuntimeEnvironment.getApplication());
        service = Robolectric.buildService(VideoStoreImportService.class).get();
    }

    @After
    public void close()
    {
        VideoDb.getHolder(RuntimeEnvironment.getApplication()).get().close();
    }

    private static List<Thread> waiting()
    {
        List<Thread> found = new ArrayList<>();
        for (Thread thread : Thread.getAllStackTraces().keySet())
        {
            if (thread.getName().equals("ArchosVobHandler"))
            {
                found.add(thread);
            }
        }
        return found;
    }

    private void scanEnds()
    {
        ReflectionHelpers.callInstanceMethod(service, "processDeleteFileAndVobCallback");
    }

    private int left()
    {
        try (Cursor rows = db.rawQuery("SELECT COUNT(*) FROM vob_insert", null))
        {
            rows.moveToFirst();
            return rows.getInt(0);
        }
    }

    /** Whatever is still waiting two seconds on, once it has had time to end. */
    private static int stillWaiting() throws Exception
    {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2));
        for (Thread thread : waiting())
        {
            thread.join(60_000);
        }
        return waiting().size();
    }

    @Test
    public void scansLeaveNoThreadBehind() throws Exception
    {
        int before = waiting().size();
        for (int scan = 0; scan < 3; scan++)
        {
            scanEnds();
        }
        assertEquals(before, stillWaiting());
    }

    @Test
    public void norDoesOneThatFoundDvds() throws Exception
    {
        int before = waiting().size();
        db.execSQL("INSERT INTO vob_insert(name) VALUES('1201')");
        db.execSQL("INSERT INTO vob_insert(name) VALUES('1202')");
        scanEnds();
        assertEquals("both folders handed on", 0, left());
        assertEquals(before, stillWaiting());
    }

    /** A row without a folder was struck off another list, so the scan looked at it again and again without end. */
    @Test(timeout = 60000)
    public void aRowWithoutAFolderDoesNotHoldTheScan()
    {
        db.execSQL("INSERT INTO vob_insert(name) VALUES(NULL)");
        scanEnds();
        assertEquals(0, left());
        assertTrue(db.isOpen());
    }
}
