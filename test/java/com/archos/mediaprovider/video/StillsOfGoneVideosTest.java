package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** R434: the still of a video that is gone goes with it; every other still stays. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public final class StillsOfGoneVideosTest
{
    private static final String FOLDER = "/data/user/0/app/app_image_thumbs/";

    @Test
    public void onlyTheStillOfAVideoThatIsGoneIsForgotten()
    {
        try (VideoOpenHelper helper = new VideoOpenHelper(RuntimeEnvironment.getApplication()))
        {
            SQLiteDatabase db = helper.getWritableDatabase();
            db.execSQL("INSERT INTO files(remote_id,_id,_data) VALUES(7,7,'/storage/emulated/0/Movies/Here.mkv')");
            db.execSQL("INSERT INTO videothumbnails(_data,video_id) VALUES('" + FOLDER + "7.jpg',7)");
            db.execSQL("INSERT INTO videothumbnails(_data,video_id) VALUES('" + FOLDER + "8.jpg',8)");
            db.execSQL("INSERT INTO videothumbnails(_data,video_id) VALUES('/storage/emulated/0/Mine.jpg',9)");

            VideoStoreImportService.forgetStillsOfGoneVideos(db);
            VideoStoreImportService.forgetStillsOfGoneVideos(db);

            assertEquals(1, DatabaseUtils.queryNumEntries(db, "videothumbnails"));
            assertEquals(7, DatabaseUtils.longForQuery(db, "SELECT video_id FROM videothumbnails", null));
            assertEquals("never a file outside the app's own folder", 1,
                         DatabaseUtils.queryNumEntries(db, "delete_files"));
            assertEquals(FOLDER + "8.jpg", DatabaseUtils.stringForQuery(db, "SELECT name FROM delete_files", null));
        }
    }
}
