package com.archos.mediaprovider.video;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.provider.BaseColumns;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * DVD folders whose .vob files came, changed or went since the last scan: the database's own triggers write each
 * folder down ("vob_insert"), and {@link VobHandler} then leaves one visible title in each.
 */
final class NewVobs
{
    private NewVobs()
    {
    }

    /** Hands each folder on and strikes it off the list; without any there is nothing to do, nor a thread to do it. */
    static void handle(Context context, SQLiteDatabase db, BooleanSupplier goOn)
    {
        Map<Long, String> folders = read(db);
        if (folders.isEmpty())
        {
            return;
        }
        VobHandler handler = new VobHandler(context);
        try
        {
            for (Map.Entry<Long, String> folder : folders.entrySet())
            {
                if (!goOn.getAsBoolean())
                {
                    return;
                }
                handler.handleVob(folder.getValue());
                // By its number alone: a row without a folder has to go too, or it would come back at every scan.
                db.delete("vob_insert", BaseColumns._ID + "=?", new String[] {String.valueOf(folder.getKey())});
            }
        }
        finally
        {
            handler.finish();
        }
    }

    private static Map<Long, String> read(SQLiteDatabase db)
    {
        Map<Long, String> folders = new LinkedHashMap<>();
        try (Cursor rows = db.rawQuery("SELECT _id, name FROM vob_insert ORDER BY _id", null))
        {
            while (rows.moveToNext())
            {
                folders.put(rows.getLong(0), rows.getString(1));
            }
        }
        return folders;
    }
}
