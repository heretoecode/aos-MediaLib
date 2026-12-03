package com.archos.mediascraper.xml;

import static org.junit.Assert.assertEquals;

import com.archos.mediascraper.SearchResult;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Supernova P54a (owner's diagnostics, 3 Dec 2026): a show matched by the TMDB ID in its name reached
 * getDetailsInternal with no original title, and lowercasing it crashed the background scraper, closing the app.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ShowScraper4NamedIdTest {
    @Test
    public void aResultWithNoOriginalTitleUsesItsTitle() {
        SearchResult named = new SearchResult();
        named.setTitle("Only Fools and Horses");
        assertEquals("only fools and horses", ShowScraper4.lowerOriginalTitle(named));
    }

    @Test
    public void aResultWithNoTitleAtAllIsEmptyNotACrash() {
        assertEquals("", ShowScraper4.lowerOriginalTitle(new SearchResult()));
    }

    @Test
    public void theOriginalTitleWinsWhenThere() {
        SearchResult result = new SearchResult();
        result.setTitle("Shown");
        result.setOriginalTitle("Original");
        assertEquals("original", ShowScraper4.lowerOriginalTitle(result));
    }
}
