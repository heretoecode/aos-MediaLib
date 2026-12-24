package com.archos.mediascraper;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import com.archos.filecorelibrary.FileUtilsQ;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** The pictures somebody keeps beside a video are read and copied, never taken away. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class OwnPicturesStayTest
{
    @Rule
    public final TemporaryFolder kept = new TemporaryFolder();

    private Context context;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        FileUtilsQ.getInstance(context);
    }

    @Test
    public void aFilmsOwnPosterAndFanartStay() throws Exception
    {
        File folder = kept.newFolder("Harbour #2 Lights");
        File video = text(folder, "Harbour #2 Lights.mkv", "");
        text(folder, "Harbour #2 Lights.nfo", "<movie><title>Harbour Lights</title></movie>");
        File poster = picture(folder, "poster.jpg");
        File fanart = picture(folder, "fanart.jpg");

        BaseTags tags = NfoParser.getTagForFile(Uri.fromFile(video), context);
        assertNotNull(tags);
        tags.downloadBackdrop(context);

        assertTrue("copied", tags.getDefaultPoster().getLargeFileF().exists());
        assertTrue("copied", tags.getDefaultBackdrop().getLargeFileF().exists());
        assertTrue("the poster beside the film stays", poster.exists());
        assertTrue("the fanart beside the film stays", fanart.exists());
    }

    @Test
    public void aShowsOwnPicturesStay() throws Exception
    {
        File show = kept.newFolder("Greenwood");
        File season = new File(show, "Season 01");
        assertTrue(season.mkdir());
        File video = text(season, "Greenwood S01E01.mkv", "");
        text(season, "Greenwood S01E01.nfo", "<episodedetails><title>Rain</title><showtitle>Greenwood</showtitle>"
            + "<season>1</season><episode>1</episode></episodedetails>");
        text(show, "tvshow.nfo", "<tvshow><title>Greenwood</title></tvshow>");
        File poster = picture(show, "poster.jpg");
        File fanart = picture(show, "fanart.jpg");
        File first = picture(show, "season01-poster.jpg");

        EpisodeTags tags = (EpisodeTags) NfoParser.getTagForFile(Uri.fromFile(video), context);
        assertNotNull(tags);
        tags.downloadPoster(context);
        tags.getShowTags().downloadPoster(context);
        tags.getShowTags().downloadBackdrop(context);

        assertTrue("copied", tags.getShowTags().getDefaultPoster().getLargeFileF().exists());
        assertTrue("the show's poster stays", poster.exists());
        assertTrue("the show's fanart stays", fanart.exists());
        assertTrue("the season's poster stays", first.exists());
    }

    private static File text(File folder, String name, String text) throws Exception
    {
        File file = new File(folder, name);
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static File picture(File folder, String name) throws Exception
    {
        File file = new File(folder, name);
        Bitmap picture = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        return file;
    }
}
