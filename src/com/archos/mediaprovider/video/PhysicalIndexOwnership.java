package com.archos.mediaprovider.video;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** Physical remote_id belongs to an index. Public _id belongs to the user's library row. */
final class PhysicalIndexOwnership
{
    static boolean local(String path)
    {
        String scheme = Uri.parse(path).getScheme();
        return scheme == null || scheme.equals("file") || scheme.equals("content");
    }

    static ContentValues localDestination(ContentResolver resolver, String replacement, long size) throws IOException
    {
        Uri uri = Uri.parse(replacement);
        if (uri.getScheme() != null && !uri.getScheme().equals("file"))
            throw new IOException("Replacement needs an indexed local file");
        String path = uri.getScheme() == null ? replacement : uri.getPath();
        try (Cursor rows = resolver.query(MediaStore.Files.getContentUri("external"),
            new String[] {"_id", "_data", "_display_name", "_size", "date_modified"},
            "_data=? AND media_type=3", new String[] {path}, null))
        {
            if (rows == null || rows.getCount() != 1 || !rows.moveToFirst() || rows.isNull(3) || rows.getLong(3) != size)
                throw new IOException("Replacement has no unique local MediaStore identity");
            ContentValues values = new ContentValues();
            DatabaseUtils.cursorRowToContentValues(rows, values);
            if (values.getAsLong("_id") <= 0 || values.getAsLong("_id") >= VideoOpenHelper.SCANNED_ID_OFFSET)
                throw new IOException("Local MediaStore identity is outside its index range");
            return values;
        }
        catch (RuntimeException unavailable)
        {
            throw new IOException("Local MediaStore identity is unavailable", unavailable);
        }
    }

    /** Import replacements use an in-place write so recursive DELETE triggers cannot destroy retained user state. */
    /** Import rows left for the next reconciliation because their id and path disagree (counted for tests). */
    static volatile int skippedConflicts;

    static long upsertImported(SQLiteDatabase db, ContentValues values)
    {
        Long id = values.getAsLong("_id");
        String path = values.getAsString("_data");
        if (id == null || path == null)
            return db.insert("files_import", null, values);
        db.beginTransaction();
        try
        {
            boolean existing;
            try (Cursor row = db.rawQuery("SELECT _id,_data FROM files_import WHERE _id=? OR _data=?",
                                         new String[] {"" + id, path}))
            {
                existing = row.moveToFirst();
                if (existing && (row.getCount() != 1 || row.getLong(0) != id || !path.equals(row.getString(1))))
                {
                    // 0.158.21 (owner's report, 7 Dec 19:56): this threw on the import worker and Android closed
                    // the app mid-film. The row is left as it is for the next reconciliation; nothing is written.
                    skippedConflicts++;
                    db.setTransactionSuccessful();
                    return -1;
                }
            }
            long result;
            if (existing)
            {
                db.update("files_import", values, "_id=? AND _data=?", new String[] {"" + id, path});
                ContentValues physical = compatible(db, "files", values);
                physical.remove("_id");
                physical.remove("remote_id");
                db.update("files", physical, "remote_id=? AND _data=?", new String[] {"" + id, path});
                result = id;
            }
            else
                result = db.insertOrThrow("files_import", null, values);
            db.setTransactionSuccessful();
            return result;
        }
        finally
        {
            db.endTransaction();
        }
    }

    static long publicId(ContentResolver resolver, long remote, String path)
    {
        try (Cursor row = resolver.query(VideoStoreInternal.FILES, new String[] {"_id"},
                                         "remote_id=? AND _data=?", new String[] {"" + remote, path}, null))
        {
            return row != null && row.moveToFirst() ? row.getLong(0) : remote;
        }
    }

    /** Caller owns the SQLite transaction and scan lock. No identity, metadata or playback row is replaced. */
    static boolean move(SQLiteDatabase db, MissingMediaActions.StoredFile expected, long oldRemote,
                        String replacement, ContentValues local) throws IOException
    {
        boolean toLocal = local(replacement);
        if (toLocal && local == null)
            throw new IOException("Local destination must be resolved through MediaStore");
        String oldTable = oldRemote >= VideoOpenHelper.SCANNED_ID_OFFSET ? "files_scanned" : "files_import";
        long oldRaw = oldRemote >= VideoOpenHelper.SCANNED_ID_OFFSET
            ? oldRemote - VideoOpenHelper.SCANNED_ID_OFFSET : oldRemote;
        ContentValues previous = new ContentValues();
        try (Cursor source = db.query(oldTable, null, "_id=? AND _data=? AND _size=?",
                                       new String[] {"" + oldRaw, expected.path(), "" + expected.size()}, null, null, null))
        {
            if (!source.moveToFirst())
                return false;
            DatabaseUtils.cursorRowToContentValues(source, previous);
        }
        String path = toLocal ? local.getAsString("_data") : replacement;
        String table = toLocal ? "files_import" : "files_scanned";
        long raw = toLocal ? local.getAsLong("_id") : nextScannedId(db);
        long remote = toLocal ? raw : raw + VideoOpenHelper.SCANNED_ID_OFFSET;
        try (Cursor conflict = db.rawQuery("SELECT _id FROM files WHERE _data=? OR remote_id=? UNION ALL "
                                          + "SELECT _id FROM " + table + " WHERE _data=? OR _id=?",
                                          new String[] {path, "" + remote, path, "" + raw}))
        {
            if (conflict.moveToFirst())
                return false;
        }
        ContentValues physical = compatible(db, table, previous);
        if (toLocal)
            physical.putAll(compatible(db, table, local));
        physical.put("_id", raw);
        physical.put("_data", path);
        physical.put("_display_name", Uri.parse(replacement).getLastPathSegment());
        if (!toLocal)
        {
            physical.put("media_type", 3);
            physical.put("date_modified", 0);
            physical.put("parent", -1);
            physical.put("Archos_smbserver", server(db, Uri.parse(replacement)));
            physical.put("archos_unique_id", "");
        }
        ContentValues publicRow = new ContentValues();
        publicRow.put("remote_id", remote);
        publicRow.put("_data", path);
        publicRow.put("_display_name", physical.getAsString("_display_name"));
        publicRow.put("volume_hidden", 0);
        publicRow.put("Archos_smbserver", toLocal ? 0 : physical.getAsLong("Archos_smbserver"));
        if (db.update("files", publicRow, "_id=? AND remote_id=? AND _data=? AND _size=?",
                      new String[] {"" + expected.id(), "" + oldRemote, expected.path(), "" + expected.size()}) != 1)
            return false;
        // Moving the public locator/owner first makes both old index delete triggers harmless.
        if (db.delete(oldTable, "_id=? AND _data=?", new String[] {"" + oldRaw, expected.path()}) != 1)
            throw new IOException("Old physical index changed");
        db.insertOrThrow(table, null, physical);
        try (Cursor check = db.rawQuery("SELECT _id FROM files WHERE _id=? AND remote_id=? AND _data=?",
                                        new String[] {"" + expected.id(), "" + remote, path}))
        {
            if (!check.moveToFirst())
                throw new IOException("Physical ownership transition did not preserve the library identity");
        }
        return true;
    }

    private static ContentValues compatible(SQLiteDatabase db, String table, ContentValues values)
    {
        Set<String> columns = new HashSet<>();
        try (Cursor schema = db.rawQuery("PRAGMA table_info(" + table + ")", null))
        {
            while (schema.moveToNext())
                columns.add(schema.getString(1));
        }
        ContentValues result = new ContentValues(values);
        for (String key : new HashSet<>(result.keySet()))
            if (!columns.contains(key) || key.equals("inserted"))
                result.remove(key);
        return result;
    }

    private static long nextScannedId(SQLiteDatabase db) throws IOException
    {
        try (Cursor next = db.rawQuery("SELECT max(ifnull((SELECT max(_id) FROM files_scanned),0),"
                                      + "ifnull((SELECT seq FROM sqlite_sequence WHERE name='files_scanned'),0))+1", null))
        {
            next.moveToFirst();
            long id = next.getLong(0);
            if (id <= 0 || id > Long.MAX_VALUE - VideoOpenHelper.SCANNED_ID_OFFSET)
                throw new IOException("Network index identity range exhausted");
            return id;
        }
    }

    private static long server(SQLiteDatabase db, Uri replacement)
    {
        String server = NetworkScannerServiceVideo.extractSmbServer(replacement);
        ContentValues values = new ContentValues();
        values.put("_data", server);
        values.put("active", 1);
        values.put("last_seen", System.currentTimeMillis() / 1000);
        db.insertWithOnConflict("smb_server", null, values, SQLiteDatabase.CONFLICT_IGNORE);
        try (Cursor row = db.rawQuery("SELECT _id FROM smb_server WHERE _data=?", new String[] {server}))
        {
            if (!row.moveToFirst())
                throw new IllegalStateException("Network server identity unavailable");
            return row.getLong(0);
        }
    }

    private PhysicalIndexOwnership()
    {
    }
}
