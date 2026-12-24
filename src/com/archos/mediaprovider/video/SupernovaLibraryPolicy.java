package com.archos.mediaprovider.video;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import androidx.preference.PreferenceManager;
import com.archos.filecorelibrary.FileUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Foundation policy only: storage failures never imply destructive library reconciliation. */
public final class SupernovaLibraryPolicy
{
    public static final String HEALTH = "supernova_library_health_v1";
    public static boolean retainsRecords(Context c)
    {
        return c != null && "app.supernova.player".equals(c.getPackageName());
    }
    public static boolean configured(Context c)
    {
        return !retainsRecords(c) ||
            PreferenceManager.getDefaultSharedPreferences(c).getBoolean("supernova_onboarding_complete", false);
    }
    /** Upgrade-only inventory migration, on the caller's worker; fresh empty inventory stays gated. */
    public static void initialiseSetup(Context context)
    {
        if (!retainsRecords(context))
            return;
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(context);
        if (p.contains("supernova_onboarding_complete"))
            return;
        Set<String> roots = new LinkedHashSet<>(p.getStringSet("supernova_library_roots", Collections.emptySet()));
        for (Uri root : historicalLocalRoots(context))
            roots.add(canonical(root));
        try (android.database.Cursor cursor = context.getContentResolver().query(
                 VideoStoreInternal.FILES_IMPORT, new String[] {VideoStore.MediaColumns.DATA}, null, null, null))
        {
            if (cursor == null)
                throw new IllegalStateException("Existing library inventory could not be read");
            boolean priorInventory = cursor.moveToFirst();
            if (cursor != null && priorInventory)
                do
                {
                    String path = cursor.getString(0);
                    if (path == null)
                        continue;
                    Uri location = Uri.parse(path);
                    if (location.getScheme() != null && !"file".equalsIgnoreCase(location.getScheme()))
                    {
                        List<String> segments = new ArrayList<>(location.getPathSegments());
                        if (!segments.isEmpty())
                            segments.remove(segments.size() - 1);
                        roots.add(canonical(
                            location.buildUpon().path("/" + android.text.TextUtils.join("/", segments)).build()));
                    }
                } while (cursor.moveToNext());
            p.edit()
                .putStringSet("supernova_library_roots", roots)
                .putBoolean("supernova_library_policy_initialized", true)
                .putBoolean("supernova_onboarding_complete", priorInventory || !roots.isEmpty())
                .commit();
        }
    }
    public static String canonical(Uri address)
    {
        Uri uri = FileUtils.wholeAddress(address);
        List<String> segments = new ArrayList<>();
        for (String segment : uri.getPathSegments())
        {
            if (segment.equals(".") || segment.isEmpty())
                continue;
            if (segment.equals(".."))
            {
                if (!segments.isEmpty())
                    segments.remove(segments.size() - 1);
            }
            else
                segments.add(segment);
        }
        String path = "/" + android.text.TextUtils.join("/", segments);
        Uri.Builder builder = uri.buildUpon()
                                  .scheme(uri.getScheme() == null ? "file" : uri.getScheme().toLowerCase(Locale.ROOT))
                                  .clearQuery()
                                  .fragment(null)
                                  .path(path);
        if (uri.getScheme() == null || "file".equalsIgnoreCase(uri.getScheme()))
            builder.encodedAuthority("");
        if (uri.getHost() != null)
            builder.encodedAuthority(uri.getHost().toLowerCase(Locale.ROOT) +
                                     (uri.getPort() < 0 ? "" : ":" + uri.getPort()));
        return builder.build().toString();
    }
    public static boolean contains(String parent, String child)
    {
        return parent.equals(child) || child.startsWith(parent.endsWith("/") ? parent : parent + "/");
    }
    /** Includes offline removable volumes already represented by the installed library. */
    public static Set<Uri> historicalLocalRoots(Context context)
    {
        Set<Uri> roots = new LinkedHashSet<>();
        try (android.database.Cursor cursor = context.getContentResolver().query(
                 VideoStoreInternal.FILES_IMPORT, new String[] {VideoStore.MediaColumns.DATA},
                 "_data LIKE '/%' OR _data LIKE 'file:%'", null, null))
        {
            if (cursor == null)
                throw new IllegalStateException("Existing library locations could not be read");
            while (cursor.moveToNext())
            {
                String location = cursor.getString(0);
                if (location != null)
                    roots.add(localRoot(Uri.parse(location)));
            }
        }
        return roots;
    }
    public static Uri localRoot(Uri location)
    {
        List<String> path = location.getPathSegments();
        int length = 0;
        if (path.size() >= 2 && path.get(0).equals("storage"))
            length = path.get(1).equals("emulated") && path.size() >= 3 ? 3 : 2;
        else if (path.size() >= 3 && path.get(0).equals("mnt") &&
                 (path.get(1).equals("media_rw") || path.get(1).equals("expand")))
            length = 3;
        else if (!path.isEmpty() && path.get(0).equals("sdcard"))
            length = 1;
        else
            length = Math.max(0, path.size() - 1);
        return Uri.parse("file:///")
            .buildUpon()
            .path("/" + android.text.TextUtils.join("/", path.subList(0, length)))
            .build();
    }
    /** Canonical roots (see {@link #canonical}) of the connections turned off on Files › Connections. */
    public static final String CONNECTIONS_OFF = "supernova_connections_off";

    public static boolean excluded(Context c, Uri uri)
    {
        if (uri == null)
            return false;
        Folders folders = new Folders(c);
        return folders.settled() ? folders.everythingOut : folders.leavesOut(canonical(uri));
    }

    /**
     * The folders chosen for the library as they are now, to be asked about many files: a folder is looked at once, for
     * all its files (R382).
     */
    public static final class Folders
    {
        private enum Files { IN, OUT, EACH }

        /** Set-up isn't finished: nothing belongs to the library yet. */
        private final boolean everythingOut;
        private final boolean everythingIn;
        private final Set<String> leftOut = new LinkedHashSet<>();
        /** Null when no folder has been chosen yet: then all are in, but for those left out. */
        private final Set<String> roots;
        private final Map<String, Files> known = new HashMap<>();

        public Folders(Context c)
        {
            everythingIn = !retainsRecords(c);
            everythingOut = !everythingIn && !configured(c);
            if (settled())
            {
                roots = null;
                return;
            }
            SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(c);
            leftOut.addAll(p.getStringSet("supernova_library_exclusions", Collections.emptySet()));
            // FL3 (0.158): a connection turned off keeps its settings, but its titles leave the library until it is
            // turned on again.
            leftOut.addAll(p.getStringSet(CONNECTIONS_OFF, Collections.emptySet()));
            roots = p.getBoolean("supernova_library_policy_initialized", false)
                ? p.getStringSet("supernova_library_roots", Collections.emptySet())
                : null;
        }

        private boolean settled()
        {
            return everythingIn || everythingOut;
        }

        public boolean excluded(Uri file)
        {
            if (file == null || settled())
                return file != null && everythingOut;
            String path = file.toString();
            String folder = path.substring(0, Math.max(0, path.lastIndexOf('/')));
            Files files = known.get(folder);
            if (files == null)
            {
                String key = canonical(Uri.parse(folder));
                files = chosenInside(key) ? Files.EACH : leavesOut(key) ? Files.OUT : Files.IN;
                known.put(folder, files);
            }
            return files == Files.EACH ? leavesOut(canonical(file)) : files == Files.OUT;
        }

        /** Something in this folder was chosen, or left out, by itself. */
        private boolean chosenInside(String folder)
        {
            for (String one : leftOut)
                if (!one.equals(folder) && contains(folder, one))
                    return true;
            if (roots != null)
                for (String one : roots)
                    if (!one.equals(folder) && contains(folder, one))
                        return true;
            return false;
        }

        private boolean leavesOut(String key)
        {
            for (String one : leftOut)
                if (contains(one, key))
                    return true;
            if (roots == null)
                return false;
            for (String root : roots)
                if (contains(root, key))
                    return false;
            return true;
        }
    }

    public static void availability(Context c, long id, Uri uri, boolean missing)
    {
        if (!retainsRecords(c))
            return;
        SharedPreferences health = c.getSharedPreferences(HEALTH, Context.MODE_PRIVATE);
        String key = "media:" + id, since = "missing_since:" + id, location = canonical(uri);
        Object previous = health.getAll().get(key);
        if (!missing && !location.equals(previous))
            return;
        SharedPreferences.Editor editor = health.edit();
        if (missing)
        {
            editor.putString(key, location);
            if (!location.equals(previous) || !health.contains(since))
                editor.putLong(since, System.currentTimeMillis());
        }
        else
            editor.remove(key).remove(since);
        editor.apply();
    }
    public static void sourceAvailable(Context c, Uri root, boolean available)
    {
        if (!retainsRecords(c) || root == null)
            return;
        SharedPreferences.Editor editor = c.getSharedPreferences(HEALTH, Context.MODE_PRIVATE).edit();
        if (available)
        {
            for (String key : c.getSharedPreferences(HEALTH, Context.MODE_PRIVATE).getAll().keySet())
                if (key.startsWith("offline:") && contains(canonical(root), key.substring(8)) ||
                    key.startsWith("problem:") && contains(canonical(root), key.substring(8)))
                    editor.remove(key);
        }
        else
            editor.putLong("offline:" + canonical(root), System.currentTimeMillis());
        editor.apply();
    }
    public static void sourceProblem(Context c, Uri uri)
    {
        if (retainsRecords(c) && uri != null)
            c.getSharedPreferences(HEALTH, Context.MODE_PRIVATE)
                .edit()
                .putLong("problem:" + canonical(uri), System.currentTimeMillis())
                .apply();
    }
    private SupernovaLibraryPolicy()
    {
    }
}
