package com.archos.mediascraper.preprocess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.net.Uri;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Supernova P6 (a), from the owner's broken state (4 Dec 2026): episodes of Only Fools and Horses stored as matched to
 * Surfside 6 and Step by Step. Looked up again, the name in the file leads and the wrong shows are never kept.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class TitleResemblanceTest {
    private static final Uri SLOW_BUS = Uri.parse("sftp://seedbox.example/media/TV/Only Fools and Horses/Season 01/"
        + "Only Fools and Horses - S01E05 - A Slow Bus to Chingford.mp4");
    private static final Uri FRIDAY = Uri.parse("sftp://seedbox.example/media/TV/Only Fools and Horses/Season 03/"
        + "Only Fools and Horses - S03E03 - Friday the 14th.mp4");

    @Test
    public void theFileNameGivesTheShowSeasonAndEpisode() {
        SearchInfo slowBus = SearchPreprocessor.instance().parseFileBased(SLOW_BUS, SLOW_BUS);
        assertTrue(slowBus instanceof TvShowSearchInfo);
        TvShowSearchInfo episode = (TvShowSearchInfo) slowBus;
        String show = episode.getShowName().toLowerCase(java.util.Locale.ROOT);
        assertTrue(show, show.startsWith("only fools") && show.endsWith("horses"));
        assertEquals(1, episode.getSeason());
        assertEquals(5, episode.getEpisode());
        TvShowSearchInfo friday = (TvShowSearchInfo) SearchPreprocessor.instance().parseFileBased(FRIDAY, FRIDAY);
        assertEquals(3, friday.getSeason());
        assertEquals(3, friday.getEpisode());
    }

    @Test
    public void theWrongShowsStoredForThemAreNotTrustedAgain() {
        String parsed = ((TvShowSearchInfo) SearchPreprocessor.instance().parseFileBased(SLOW_BUS, SLOW_BUS))
            .getShowName();
        assertFalse(TitleResemblance.trustStoredShow(-1, "Surfside 6", parsed));
        assertFalse(TitleResemblance.trustStoredShow(-1, "Step by Step", parsed));
        assertTrue(TitleResemblance.trustStoredShow(-1, "Only Fools and Horses", parsed));
        assertTrue("an id written in the name always wins",
                   TitleResemblance.trustStoredShow(2662, "Surfside 6", parsed));
    }

    @Test
    public void anEpisodeIsLookedUpAgainByItsShowsIdNeverItsOwn() {
        // Before the fix the episode's own TMDB id (the library's video_online_id for an episode) was sent as the
        // show's id; now the show's id is used, or the id written in the name.
        assertEquals(2662, TitleResemblance.rescrapeShowId(-1, 2662));
        assertEquals(4592, TitleResemblance.rescrapeShowId(4592, 2662));
        assertEquals(-1, TitleResemblance.rescrapeShowId(-1, 0));
    }

    @Test
    public void searchResultsThatShareNoWordWithTheNameAreNeverTaken() {
        assertFalse(TitleResemblance.resembles("Only Fools and Horses", "Surfside 6", "Surfside 6"));
        assertFalse(TitleResemblance.resembles("Only Fools and Horses", "Step by Step", null));
        assertTrue(TitleResemblance.resembles("Only Fools and Horses", "Only Fools and Horses", null));
        assertTrue("a translated title still passes on its original",
                   TitleResemblance.resembles("Only Fools and Horses", "Que des fous", "Only Fools and Horses"));
        assertTrue("a bare episode number can't rule anything out", TitleResemblance.resembles("S01E01", "Lost", null));
    }

    @org.junit.Test
    public void aNameInAnotherLanguageStillResemblesItsShow() {
        org.junit.Assert.assertTrue(TitleResemblance.resembles("Die Dinosaurier", "The Dinosaurs", null));
        org.junit.Assert.assertFalse(TitleResemblance.resembles("Only Fools and Horses", "Surfside 6", null));
        org.junit.Assert.assertFalse(TitleResemblance.resembles("Only Fools and Horses", "Step by Step", null));
    }
}
