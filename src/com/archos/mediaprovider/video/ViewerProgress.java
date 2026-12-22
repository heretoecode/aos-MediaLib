package com.archos.mediaprovider.video;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/**
 * Users and tags (Supernova 0.161): whose progress the library shows. Every page, the player and Trakt read a file's
 * progress from the files table, as they always have; that table holds one viewer at a time. The others wait here, by
 * the file's address, and a switch puts one away and brings the next out in a single transaction.
 */
public final class ViewerProgress
{
    /** The provider's call, and its two extras: who should be watching, and who has gone for good. */
    public static final String CALL = "supernova_viewer";
    public static final String VIEWER = "viewer";
    public static final String FORGET = "forget";
    public static final String ONLY = "only";
    public static final String COPY_FROM = "copy_from";
    public static final String COPY_TO = "copy_to";
    public static final String WATCHED_BY = "watched_by";
    public static final String FILES = "files";
    /** The first user: everything watched before users arrived is theirs. */
    public static final long FIRST = 1;

    private static final String[] KEPT = {
        "bookmark", "Archos_bookmark", "Archos_lastTimePlayed", "Archos_traktSeen", "Archos_traktLibrary",
        "Archos_traktResume", "watch_session", "watch_revision", "resume_account",
    };
    private static final String LIST = String.join(", ", KEPT);
    /** A row somebody has touched: anything else needs no place here. */
    private static final String TOUCHED = "COALESCE(bookmark,0)<>0 OR COALESCE(Archos_bookmark,0)<>0 "
        + "OR COALESCE(Archos_lastTimePlayed,0)<>0 OR COALESCE(Archos_traktSeen,0)<>0 "
        + "OR COALESCE(Archos_traktLibrary,0)<>0 OR COALESCE(Archos_traktResume,0)<>0 OR watch_session IS NOT NULL "
        + "OR watch_revision<>0 OR resume_account IS NOT NULL";

    private ViewerProgress()
    {
    }

    /** Supernova schema 67. */
    static void install(SQLiteDatabase db)
    {
        db.execSQL("CREATE TABLE IF NOT EXISTS viewer_progress (viewer INTEGER NOT NULL, path TEXT NOT NULL, "
                   + "bookmark INTEGER, Archos_bookmark INTEGER, Archos_lastTimePlayed INTEGER, "
                   + "Archos_traktSeen INTEGER, Archos_traktLibrary INTEGER, Archos_traktResume INTEGER, "
                   + "watch_session TEXT, watch_revision INTEGER, resume_account TEXT, PRIMARY KEY (viewer, path))");
        db.execSQL("CREATE TABLE IF NOT EXISTS viewer_now (id INTEGER PRIMARY KEY CHECK (id = 0), "
                   + "viewer INTEGER NOT NULL)");
        db.execSQL("INSERT OR IGNORE INTO viewer_now (id, viewer) VALUES (0, " + FIRST + ")");
    }

    static long now(SQLiteDatabase db)
    {
        try (Cursor row = db.rawQuery("SELECT viewer FROM viewer_now WHERE id = 0", null))
        {
            return row.moveToFirst() ? row.getLong(0) : FIRST;
        }
    }

    /** Puts the present viewer's progress away and brings the next one's out; all of it, or none. */
    static boolean show(SQLiteDatabase db, long viewer)
    {
        db.beginTransactionNonExclusive();
        try
        {
            long before = now(db);
            if (before == viewer)
            {
                return false;
            }
            String[] old = {Long.toString(before)};
            String[] next = {Long.toString(viewer)};
            db.delete("viewer_progress", "viewer=?", old);
            db.execSQL("INSERT INTO viewer_progress (viewer, path, " + LIST + ") SELECT " + before + ", _data, " + LIST
                       + " FROM files WHERE _data IS NOT NULL AND (" + TOUCHED + ") GROUP BY _data");
            clear(db);
            // The revision on its own, first: the two triggers that listen to it act on a finished or reset row.
            db.execSQL("UPDATE files SET watch_revision = (SELECT p.watch_revision FROM viewer_progress p WHERE "
                       + "p.viewer = ? AND p.path = files._data) WHERE _data IN (SELECT path FROM viewer_progress "
                       + "WHERE viewer = ? AND watch_revision <> 0)", new Object[] {viewer, viewer});
            for (String column : KEPT)
            {
                if (!column.equals("watch_revision"))
                {
                    db.execSQL("UPDATE files SET " + column + " = (SELECT p." + column + " FROM viewer_progress p "
                               + "WHERE p.viewer = ? AND p.path = files._data) WHERE _data IN (SELECT path FROM "
                               + "viewer_progress WHERE viewer = ? AND " + column + " IS NOT NULL)",
                               new Object[] {viewer, viewer});
                }
            }
            db.delete("viewer_progress", "viewer=?", next);
            db.execSQL("UPDATE viewer_now SET viewer = ? WHERE id = 0", new Object[] {viewer});
            db.setTransactionSuccessful();
            return true;
        }
        finally
        {
            db.endTransaction();
        }
    }

    private static void clear(SQLiteDatabase db)
    {
        db.execSQL("UPDATE files SET bookmark = 0, Archos_bookmark = 0, Archos_lastTimePlayed = 0, "
                   + "Archos_traktSeen = 0, Archos_traktLibrary = 0, Archos_traktResume = 0, watch_session = NULL, "
                   + "resume_account = NULL WHERE " + TOUCHED);
        db.execSQL("UPDATE files SET watch_revision = 0 WHERE watch_revision <> 0");
    }

    /** A user who was deleted, or Guest cleared: their progress goes; no file does. */
    static void forget(SQLiteDatabase db, long viewer)
    {
        db.beginTransactionNonExclusive();
        try
        {
            db.delete("viewer_progress", "viewer=?", new String[] {Long.toString(viewer)});
            if (now(db) == viewer)
            {
                clear(db);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    /** A backup has been put back: what the library shows is this viewer's, and nobody else has progress here. */
    static void only(SQLiteDatabase db, long viewer)
    {
        db.beginTransactionNonExclusive();
        try
        {
            db.delete("viewer_progress", null, null);
            db.execSQL("UPDATE viewer_now SET viewer = ? WHERE id = 0", new Object[] {viewer});
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    /** Watched together: each of them has now watched these files, from the moment the present viewer did. */
    static void watched(SQLiteDatabase db, long[] viewers, long[] files)
    {
        db.beginTransactionNonExclusive();
        try
        {
            for (long viewer : viewers)
            {
                for (long file : files)
                {
                    db.execSQL("INSERT OR REPLACE INTO viewer_progress (viewer, path, " + LIST + ") "
                               + "SELECT ?, _data, -2, COALESCE((SELECT p.Archos_bookmark FROM viewer_progress p WHERE "
                               + "p.viewer = ? AND p.path = files._data), 0), Archos_lastTimePlayed, 1, "
                               + "COALESCE((SELECT p.Archos_traktLibrary FROM viewer_progress p WHERE p.viewer = ? AND "
                               + "p.path = files._data), 0), 0, watch_session, watch_revision, NULL "
                               + "FROM files WHERE _id = ? AND _data IS NOT NULL",
                               new Object[] {viewer, viewer, viewer, file});
                }
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    /** A file copied to this device brings what the others had watched of it. */
    static void copy(SQLiteDatabase db, String from, String to)
    {
        db.execSQL("INSERT OR IGNORE INTO viewer_progress (viewer, path, " + LIST + ") SELECT viewer, ?, " + LIST
                   + " FROM viewer_progress WHERE path = ?", new Object[] {to, from});
    }
}
