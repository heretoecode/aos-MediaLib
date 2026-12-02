package com.archos.mediascraper.preprocess;

import android.net.Uri;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Supernova P6(d) (owner, 30 Nov 2026): a TMDB ID written in the folder or file name always wins, e.g.
 * {@code Show Title (2019) [tmdbid-12345]/Season 01/...} or {@code Movie (2020) {tmdb-67890}/Movie.mkv}. The
 * matcher reads it first and never guesses past it. The innermost (last) ID in the path is the one used.
 */
public final class NameTmdbId {
    private static final Pattern ID =
        Pattern.compile("[\\[{]\\s*tmdb(?:id)?\\s*[-=:]\\s*(\\d{1,9})\\s*[\\]}]", Pattern.CASE_INSENSITIVE);

    private NameTmdbId() {
    }

    /** The TMDB ID in this path, or -1 when none is written. */
    public static int find(String path) {
        if (path == null)
            return -1;
        Matcher matcher = ID.matcher(path);
        int found = -1;
        while (matcher.find()) {
            try {
                found = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException tooLong) {
                found = -1;
            }
        }
        return found > 0 ? found : -1;
    }

    /** The TMDB ID in this file's folder or name, or -1. */
    public static int find(Uri file) {
        if (file == null)
            return -1;
        String path = file.getPath();
        return find(path != null ? path : file.toString());
    }
}
