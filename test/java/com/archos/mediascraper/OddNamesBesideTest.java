package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import com.archos.filecorelibrary.FileUtilsQ;

import com.archos.mediacenter.utils.videodb.VideoDbInfo;
import com.archos.mediacenter.utils.videodb.XmlDb;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What lies beside a video is found by its name, whatever signs are in it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class OddNamesBesideTest
{
    private static final String[] NAMES = {"Pier #2", "Who Sailed?", "100% Proof", "50%25 Off", "Rock & Roll + Rain",
                                           "[Harbour] Lights", "Été à la mer", "Star * Night"};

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
    public void itsDescriptionIsFound() throws Exception
    {
        for (String name : NAMES)
        {
            File folder = kept.newFolder(name + " folder");
            File video = file(folder, name + ".mkv", "");
            file(folder, name + ".nfo", "<movie><title>Found</title></movie>");
            for (Uri uri : spellings(video))
            {
                BaseTags tags = NfoParser.getTagForFile(uri, context);
                assertNotNull(uri.toString(), tags);
                assertEquals("Found", tags.getTitle());
            }
        }
    }

    @Test
    public void itsPictureIsFound() throws Exception
    {
        for (String name : NAMES)
        {
            File folder = kept.newFolder(name + " folder");
            File video = file(folder, name + ".mkv", "");
            file(folder, name + "-poster.jpg", "x");
            file(folder, name + "-fanart.jpg", "x");
            for (Uri uri : spellings(video))
            {
                assertNotNull(uri.toString(), LocalImages.findPoster(uri));
                assertNotNull(uri.toString(), LocalImages.findBackdrop(uri, null, false));
            }
        }
    }

    /** Where a film stopped is written in one note beside it, and found again. */
    @Test
    public void itsResumePointIsWrittenAndFound() throws Exception
    {
        for (String name : NAMES)
        {
            File folder = kept.newFolder(name + " folder");
            Uri video = Uri.fromFile(file(folder, name + ".mkv", ""));
            VideoDbInfo stopped = new VideoDbInfo(video);
            stopped.duration = 6000;
            stopped.resume = 2400;
            assertTrue(name, ReflectionHelpers.<Boolean>callStaticMethod(XmlDb.class, "writeXml",
                ReflectionHelpers.ClassParameter.from(VideoDbInfo.class, stopped),
                ReflectionHelpers.ClassParameter.from(Uri.class, null)));

            List<String> beside = new ArrayList<>(Arrays.asList(folder.list()));
            assertTrue(beside.remove(name + ".mkv"));
            assertEquals(name, Arrays.asList("." + name + ".mkv.40.archos.resume.xml"), beside);
            assertNotNull(name, XmlDb.getReadXmlPath(video));
        }
    }

    /** As a page asks for it, and as the library's rows have it: a path as it stands (a %25 in one can't be told). */
    private static List<Uri> spellings(File video)
    {
        return video.getName().contains("%25") ? Arrays.asList(Uri.fromFile(video))
                                               : Arrays.asList(Uri.fromFile(video), Uri.parse(video.getPath()));
    }

    private static File file(File folder, String name, String text) throws Exception
    {
        File file = new File(folder, name);
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return file;
    }
}
