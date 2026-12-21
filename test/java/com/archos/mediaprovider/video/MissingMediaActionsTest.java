package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.nio.file.Files;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class MissingMediaActionsTest
{
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private SQLiteDatabase database;
    @Before public void setup()
    {
        database = SQLiteDatabase.create(null);
        database.execSQL(
            "CREATE TABLE files (_id INTEGER PRIMARY KEY,_data TEXT UNIQUE,_size INTEGER,remote_id INTEGER,"
            + "_display_name TEXT,volume_hidden INTEGER,bookmark INTEGER,Archos_bookmark INTEGER,"
            + "Archos_lastTimePlayed INTEGER,Archos_traktSeen INTEGER,Archos_hiddenByUser INTEGER,metadata TEXT)");
        for (String table : new String[] {"files_import", "files_scanned"})
            database.execSQL("CREATE TABLE " + table +
                             " (_id INTEGER PRIMARY KEY,_data TEXT UNIQUE,_size INTEGER,_display_name TEXT)");
        database.execSQL("CREATE TRIGGER forward_scanned_path AFTER UPDATE OF _data ON files_scanned BEGIN "
                         + "UPDATE files SET _data=NEW._data WHERE remote_id=OLD._id+2000000000; END");
    }
    @After public void close()
    {
        database.close();
    }
    private void row(long id, String path)
    {
        database.execSQL("INSERT INTO files VALUES (?,?,123,?,'Old.mkv',1,45,67,89,1,1,'metadata')",
                         new Object[] {id, path, id});
        database.execSQL("INSERT INTO " + (id >= 2000000000L ? "files_scanned" : "files_import") +
                             " VALUES (?,?,123,'Old.mkv')",
                         new Object[] {id >= 2000000000L ? id - 2000000000L : id, path});
    }
    private void preserved(long id, String path)
    {
        try (Cursor row =
                 database.rawQuery("SELECT _data,bookmark,Archos_bookmark,Archos_lastTimePlayed,"
                                       + "Archos_traktSeen,Archos_hiddenByUser,metadata FROM files WHERE _id=?",
                                   new String[] {"" + id}))
        {
            assertTrue(row.moveToFirst());
            assertEquals(path, row.getString(0));
            assertEquals(45, row.getLong(1));
            assertEquals(67, row.getLong(2));
            assertEquals(89, row.getLong(3));
            assertEquals(1, row.getLong(4));
            assertEquals(1, row.getLong(5));
            assertEquals("metadata", row.getString(6));
        }
    }
    @Test public void localAndScannedRelinkKeepPublicIdentityMetadataWatchedAndBothProgressColumns() throws Exception
    {
        row(44, "/storage/drive/Old.mkv");
        row(2000000044L, "smb://nas/Films/Old.mkv");
        assertTrue(MissingMediaActions.change(database,
                                              new MissingMediaActions.StoredFile(44, "/storage/drive/Old.mkv", 123),
                                              "/storage/drive/Moved/Old.mkv"));
        assertTrue(MissingMediaActions.change(
            database, new MissingMediaActions.StoredFile(2000000044L, "smb://nas/Films/Old.mkv", 123),
            "smb://nas/Films/Moved/Old.mkv"));
        preserved(44, "/storage/drive/Moved/Old.mkv");
        preserved(2000000044L, "smb://nas/Films/Moved/Old.mkv");
    }
    @Test public void staleIdentityAndConflictingDestinationLeaveEveryRowUnchanged() throws Exception
    {
        row(44, "/Old.mkv");
        row(45, "/Moved/Old.mkv");
        assertFalse(MissingMediaActions.change(database, new MissingMediaActions.StoredFile(44, "/Wrong.mkv", 123),
                                               "/New.mkv"));
        assertFalse(
            MissingMediaActions.change(database, new MissingMediaActions.StoredFile(44, "/Old.mkv", 124), "/New.mkv"));
        assertFalse(MissingMediaActions.change(database, new MissingMediaActions.StoredFile(44, "/Old.mkv", 123),
                                               "/Moved/Old.mkv"));
        preserved(44, "/Old.mkv");
        preserved(45, "/Moved/Old.mkv");
    }
    @Test public void databaseFailureRollsBackPhysicalAndLibraryLocationsTogether()
    {
        row(44, "/Old.mkv");
        database.execSQL(
            "CREATE TRIGGER reject_relink BEFORE UPDATE ON files BEGIN SELECT RAISE(ABORT,'fixture'); END");
        assertThrows(Exception.class,
                     ()
                         -> MissingMediaActions.change(
                             database, new MissingMediaActions.StoredFile(44, "/Old.mkv", 123), "/Moved/Old.mkv"));
        preserved(44, "/Old.mkv");
        try (Cursor physical = database.rawQuery("SELECT _data FROM files_import WHERE _id=44", null))
        {
            assertTrue(physical.moveToFirst());
            assertEquals("/Old.mkv", physical.getString(0));
        }
    }
    @Test public void removeOnlyTouchesLibraryRowsAndDoesNotDeleteTheActualFile() throws Exception
    {
        File real = temporary.newFile("Old.mkv");
        Files.write(real.toPath(), new byte[123]);
        row(44, real.getPath());
        assertTrue(
            MissingMediaActions.change(database, new MissingMediaActions.StoredFile(44, real.getPath(), 123), null));
        assertTrue(real.isFile());
        assertEquals(123, real.length());
        try (Cursor rows = database.rawQuery("SELECT COUNT(*) FROM files", null))
        {
            assertTrue(rows.moveToFirst());
            assertEquals(0, rows.getInt(0));
        }
    }
    @Test public void missingSinceIsFirstObservationForTheSameIdentityAndClearsOnRecovery()
    {
        Context context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override public String getPackageName()
            {
                return "app.supernova.player";
            }
        };
        var health = context.getSharedPreferences(SupernovaLibraryPolicy.HEALTH, 0);
        android.net.Uri file = android.net.Uri.parse("smb://nas/Films/Old.mkv");
        SupernovaLibraryPolicy.availability(context, 44, file, true);
        assertTrue(health.getLong("missing_since:44", 0) > 0);
        health.edit().putLong("missing_since:44", 123).commit();
        SupernovaLibraryPolicy.availability(context, 44, file, true);
        assertEquals(123, health.getLong("missing_since:44", 0));
        SupernovaLibraryPolicy.availability(context, 44, file, false);
        assertFalse(health.contains("media:44"));
        assertFalse(health.contains("missing_since:44"));
    }
    @Test public void crossSourceRelinkPreservesViewingStateAndRejectsAnUnownedTargetRoot() throws Exception
    {
        row(2000000044L, "smb://old/Films/Old.mkv");
        assertTrue(MissingMediaActions.change(database,
            new MissingMediaActions.StoredFile(2000000044L, "smb://old/Films/Old.mkv", 123),
            "webdavs://new/Movies/Old.mkv"));
        preserved(2000000044L, "webdavs://new/Movies/Old.mkv");
        assertThrows(java.io.IOException.class, () -> MissingMediaActions.relinkAcrossSources(
            RuntimeEnvironment.getApplication(),
            new MissingMediaActions.StoredFile(2000000044L, "smb://old/Films/Old.mkv", 123),
            android.net.Uri.parse("smb://old/Films"), android.net.Uri.parse("webdavs://different/Movies"),
            "webdavs://new/Movies/Old.mkv"));
        preserved(2000000044L, "webdavs://new/Movies/Old.mkv");
    }

    @Test public void crossingLocalAndNetworkIndexOwnershipIsRejectedWithoutMutation()
    {
        assertThrows(java.io.IOException.class, () -> MissingMediaActions.relinkAcrossSources(
            RuntimeEnvironment.getApplication(),
            new MissingMediaActions.StoredFile(2000000044L, "smb://old/Films/Old.mkv", 123),
            android.net.Uri.parse("smb://old/Films"), android.net.Uri.parse("file:///storage/drive"),
            "file:///storage/drive/Old.mkv"));
    }

}
