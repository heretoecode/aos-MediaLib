package com.archos.mediaprovider.video;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import androidx.preference.PreferenceManager;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Supernova scanning rules (owner, approved 4 Dec 2026; mock-ups scanning-rules/tv/01–04): Settings › Library ›
 * Finding Videos (Look for new videos, Watch this device, Skip small files, Skip folders named) and each connection's
 * Look for videos. The scanner obeys them; Scan library and Scan one source still look, but they too skip what the
 * rules skip.
 */
public final class ScanRules
{
    public static final String LOOK_FOR_NEW = "supernova_look_for_new";
    public static final String WATCH_DEVICE = "supernova_watch_device";
    public static final String SKIP_SMALL = "supernova_skip_small_mb";
    public static final String[] SKIP_SMALL_VALUES = {"0", "50", "100", "300"};
    public static final String[] SKIP_SMALL_NAMES = {"Off", "Under 50 MB", "Under 100 MB", "Under 300 MB"};
    /** The ticked names, as shown; capital letters don't matter. */
    public static final String SKIP_FOLDERS = "supernova_skip_folders";
    /** The names the user added (Your Names), ticked or not. */
    public static final String OWN_NAMES = "supernova_skip_folder_names";
    /** Common Names, all unticked to start (owner, 4 Dec, `02` v2). */
    public static final String[] COMMON_NAMES = {"Sample", "Samples", "Trailers", "Featurettes", "Behind the Scenes",
                                                 "Deleted Scenes", "Interviews", "Extras"};
    /** Each connection's Look for videos, keyed by its canonical root. */
    public static final String CONNECTION_PREFIX = "supernova_look_for_videos:";
    public static final String[] CONNECTION_VALUES = {"settings", "3", "12", "24", "0"};
    public static final String[] CONNECTION_NAMES = {"As in Settings", "Every 3 hours", "Every 12 hours", "Daily",
                                                     "Only when I ask"};
    static final String SCANNED_PREFIX = "supernova_source_scanned:";
    static final long HOUR_MS = 60L * 60L * 1000L;

    private ScanRules()
    {
    }

    static SharedPreferences prefs(Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    public static boolean watchesDevice(Context context)
    {
        return prefs(context).getBoolean(WATCH_DEVICE, true);
    }

    /** Smallest video kept, in bytes; 0 keeps every size. */
    public static long minimumBytes(SharedPreferences preferences)
    {
        String stored = preferences.getString(SKIP_SMALL, "0");
        for (String value : SKIP_SMALL_VALUES)
        {
            if (value.equals(stored))
            {
                return Long.parseLong(value) * 1024L * 1024L;
            }
        }
        return 0;
    }

    /** The ticked folder names, in lower case. */
    public static Set<String> skippedNames(SharedPreferences preferences)
    {
        Set<String> names = new HashSet<>();
        for (String name : preferences.getStringSet(SKIP_FOLDERS, Collections.emptySet()))
        {
            if (name != null && !name.trim().isEmpty())
            {
                names.add(name.trim().toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }

    public static boolean skipsFolder(Context context, String name)
    {
        return skipsFolder(skippedNames(prefs(context)), name);
    }

    /** Pure: a folder whose name is ticked, whatever its capital letters. */
    public static boolean skipsFolder(Set<String> names, String name)
    {
        return name != null && names.contains(name.trim().toLowerCase(Locale.ROOT));
    }

    /** Pure: a path with any folder named as a ticked name. */
    public static boolean inSkippedFolder(Set<String> names, String path)
    {
        if (path == null || names.isEmpty())
        {
            return false;
        }
        String[] parts = path.split("/");
        for (int i = 0; i < parts.length - 1; i++)
        {
            if (skipsFolder(names, Uri.decode(parts[i])))
            {
                return true;
            }
        }
        return false;
    }

    public static boolean tooSmall(Context context, long bytes)
    {
        return tooSmall(minimumBytes(prefs(context)), bytes);
    }

    /** Pure: a known size under the minimum. An unknown size (0 or less) is kept. */
    public static boolean tooSmall(long minimum, long bytes)
    {
        return minimum > 0 && bytes > 0 && bytes < minimum;
    }

    /** Hours between automatic looks at one connection: its own choice, or Settings'; 0 is "Only when I ask". */
    public static int connectionHours(SharedPreferences preferences, String root)
    {
        String own = preferences.getString(CONNECTION_PREFIX + root, "settings");
        if (!"settings".equals(own))
        {
            for (String value : CONNECTION_VALUES)
            {
                if (value.equals(own))
                {
                    return Integer.parseInt(value);
                }
            }
        }
        String global = preferences.getString(LOOK_FOR_NEW, "6");
        for (String value : new String[] {"3", "6", "12", "24", "0"})
        {
            if (value.equals(global))
            {
                return Integer.parseInt(value);
            }
        }
        return 6;
    }

    /** Whether an automatic scan may look at this connection now. Scan library and Scan one source always look. */
    public static boolean connectionDue(SharedPreferences preferences, String root, long now)
    {
        int hours = connectionHours(preferences, root);
        if (hours == 0)
        {
            return false;
        }
        long last = preferences.getLong(SCANNED_PREFIX + root, 0);
        return last <= 0 || now - last >= hours * HOUR_MS || now < last;
    }

    public static void scanned(Context context, String root, long now)
    {
        prefs(context).edit().putLong(SCANNED_PREFIX + root, now).apply();
    }

    /** SQL for the local import: videos under the minimum size are left out (other files keep every size). */
    static String sizeClause(String sizeColumn, String dataColumn, long minimum)
    {
        if (minimum <= 0)
        {
            return "";
        }
        return " AND NOT (" + sizeColumn + " > 0 AND " + sizeColumn + " < " + minimum + " AND "
            + LocalImportScope.typeClauseVideos(dataColumn) + ")";
    }

    /** SQL for the local import: nothing inside a ticked folder (LIKE ignores capital letters). */
    static String folderClause(String dataColumn, Set<String> names)
    {
        StringBuilder clause = new StringBuilder();
        for (String name : names)
        {
            if (name.isEmpty())
            {
                continue;
            }
            String safe = VideoStoreImportImpl.literalPrefix(name).replace("'", "''");
            clause.append(" AND ").append(dataColumn).append(" NOT LIKE '%/").append(safe).append("/%' ESCAPE '\\'");
        }
        return clause.toString();
    }
}
