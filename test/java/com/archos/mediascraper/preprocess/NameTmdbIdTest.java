package com.archos.mediascraper.preprocess;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Supernova P6(d): a TMDB ID in the folder or file name always wins; both spellings are read. */
public class NameTmdbIdTest {
    @Test
    public void readsTheBracketSpellingInTheShowFolder() {
        assertEquals(4592, NameTmdbId.find(
            "/media/TV/Only Fools and Horses (1981) [tmdbid-4592]/Season 01/"
                + "Only Fools and Horses - S01E05 - A Slow Bus to Chingford [720p].mp4"));
    }

    @Test
    public void readsTheBraceSpellingInAFilmName() {
        assertEquals(67890, NameTmdbId.find("/media/Films/A Film (2020) {tmdb-67890}/A Film (2020) [1080p].mkv"));
    }

    @Test
    public void theInnermostIdWins() {
        assertEquals(222, NameTmdbId.find("/media/Collection [tmdbid-111]/Part Two (2021) [tmdbid-222]/part2.mkv"));
    }

    @Test
    public void namesWithoutAnIdAreLeftToTheNormalMatcher() {
        assertEquals(-1, NameTmdbId.find("/media/TV/Only Fools and Horses/Season 03/S03E03 - Friday the 14th.mp4"));
        assertEquals(-1, NameTmdbId.find("/media/Films/tmdb fan edit (2020).mkv"));
        assertEquals(-1, NameTmdbId.find((String) null));
        assertEquals(-1, NameTmdbId.find("/media/Films/Odd [tmdbid-0]/odd.mkv"));
    }
}
