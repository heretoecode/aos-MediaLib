package com.archos.mediascraper.preprocess;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Supernova P6 (a) (owner, 4 Dec 2026): "Only Fools and Horses - S01E05 - A Slow Bus to Chingford.mp4" became Surfside
 * 6, and "... S03E03 ..." Step by Step. The cause: looking an episode up again used the episode's own TMDB id as the
 * show's id, so TMDB answered with whatever show has that number. Now the show name read from the file or folder
 * leads: a show found by number is only kept when its title resembles that name (or the number was written in the
 * name), and a search result whose title shares no meaningful word with the name is never taken. Pure, for tests.
 */
public final class TitleResemblance {
    private static final Set<String> QUIET = new HashSet<>(Arrays.asList(
        "the", "and", "for", "with", "from", "season", "episode", "part", "complete", "series", "show",
        "720p", "1080p", "2160p", "4k", "uhd", "hdr", "web", "webrip", "webdl", "bluray", "remux", "x264", "x265",
        "hevc", "h264", "h265", "aac", "ddp", "atmos", "proper", "repack", "tmdbid", "tmdb", "imdbid", "tvdbid"));

    private TitleResemblance() {
    }

    /** The meaningful words of a name: three letters or more, not release clutter, not bare numbers. */
    static Set<String> words(String text) {
        Set<String> found = new HashSet<>();
        if (text == null)
            return found;
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (word.length() >= 3 && !QUIET.contains(word) && !word.matches("s\\d+e\\d+|\\d+"))
                found.add(word);
        }
        return found;
    }

    /**
     * True when the title or the original title shares a meaningful word with the name read from the file, or when
     * the name has none to judge by (a bare "S01E01.mkv"): only a name that says something can rule a result out.
     */
    public static boolean resembles(String parsedName, String title, String originalTitle) {
        Set<String> wanted = words(parsedName);
        if (wanted.isEmpty())
            return true;
        Set<String> offered = words(title);
        offered.addAll(words(originalTitle));
        for (String word : wanted) {
            for (String other : offered) {
                if (alike(word, other))
                    return true;
            }
        }
        return false;
    }

    /**
     * The same word, or the same word in another language or form: both start with the same five letters or more
     * ("Dinosaurier" and "Dinosaurs", "Horses" and "Horse"). "Surfside" and "Fools" are never alike.
     */
    static boolean alike(String one, String two) {
        if (one.equals(two))
            return true;
        int shared = 0;
        int most = Math.min(one.length(), two.length());
        while (shared < most && one.charAt(shared) == two.charAt(shared))
            shared++;
        return shared >= STEM;
    }

    static final int STEM = 5;

    /**
     * The TMDB show id to look an already matched episode up again with: the id written in the name always wins; then
     * the show's own id, never the episode's. Zero or less means "search by the name instead".
     */
    public static long rescrapeShowId(int namedId, long showOnlineId) {
        if (namedId > 0)
            return namedId;
        return showOnlineId > 0 ? showOnlineId : -1;
    }

    /** Whether the stored show may be looked up again by its number, or the name must lead a fresh search. */
    public static boolean trustStoredShow(int namedId, String storedShowName, String parsedShowName) {
        if (namedId > 0)
            return true;
        if (storedShowName == null || storedShowName.trim().isEmpty())
            return false;
        return resembles(parsedShowName, storedShowName, null);
    }
}
