package com.archos.mediaprovider.video;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import androidx.preference.PreferenceManager;
import com.archos.mediaprovider.ArchosMediaFile;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * R20 (owner, 6 Dec 2026: the app froze holding 1.2 GB after a start-up local scan). NOVA's local import copied
 * Android's whole file list (every type, 97,068 rows) from every storage, though only a few folders were added. The
 * import now asks Android only for files inside the added folders (a storage with none is not read at all), only
 * videos and the files that travel with them (subtitles, NFO, artwork), and never inside an excluded folder.
 */
public final class LocalImportScope
{
    /** Files that travel with a video besides subtitles: its NFO and its artwork. */
    static final String[] COMPANIONS = {"nfo", "jpg", "jpeg", "png", "tbn"};

    /** Added local folders as paths, or null when the library has no folder rule yet (the whole storage). */
    private final List<String> roots;
    private final List<String> excluded;
    /** R35: why this scope (shown in the import's diagnostics line). */
    private String reason = "added folders";

    LocalImportScope(Collection<String> roots, Collection<String> excluded)
    {
        this.roots = roots == null ? null : new ArrayList<>(roots);
        this.excluded = excluded == null ? new ArrayList<>() : new ArrayList<>(excluded);
    }

    /** Scanning rules (owner, 4 Dec): the smallest video kept and the ticked folder names. */
    private long minimumBytes;
    private java.util.Set<String> skippedNames = new java.util.HashSet<>();

    LocalImportScope withRules(long minimum, java.util.Set<String> names)
    {
        minimumBytes = minimum;
        skippedNames = names == null ? new java.util.HashSet<>() : new java.util.HashSet<>(names);
        return this;
    }

    /**
     * Scanning rules for the device's own list of files: small videos and ticked folders are left out, so they never
     * enter the library and leave it if they were in it.
     */
    String ruleClause(String dataColumn, String sizeColumn)
    {
        return ScanRules.sizeClause(sizeColumn, dataColumn, minimumBytes)
            + ScanRules.folderClause(dataColumn, skippedNames);
    }

    /** The whole of every storage: the type rule only (no folder rule set yet, or not Supernova). */
    static LocalImportScope everything()
    {
        return new LocalImportScope(null, null);
    }

    /** The owner's added local folders and excluded folders, from Supernova's library settings. */
    public static LocalImportScope of(Context context)
    {
        if (context == null || !SupernovaLibraryPolicy.retainsRecords(context))
            return everything().because("whole storage: not Supernova's library rules");
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        List<String> excluded = localPaths(prefs.getStringSet("supernova_library_exclusions", Collections.emptySet()));
        long minimum = ScanRules.minimumBytes(prefs);
        Set<String> names = ScanRules.skippedNames(prefs);
        if (!prefs.getBoolean("supernova_library_policy_initialized", false))
            return new LocalImportScope(null, excluded).withRules(minimum, names)
                .because("whole storage: library folders not set up yet");
        List<String> roots = localPaths(prefs.getStringSet("supernova_library_roots", Collections.emptySet()));
        return new LocalImportScope(roots, excluded).withRules(minimum, names)
            .because(roots.isEmpty() ? "no local folder added" : "added folders");
    }

    LocalImportScope because(String why)
    {
        reason = why;
        return this;
    }

    String reason()
    {
        return reason;
    }

    /**
     * R35 (owner's report, 10 Dec: the start-up import still checked 97,068 rows on the Shield). Rows the import
     * wrote before R20 stay in the library's own file list, and NOVA's metadata pass re-checked every one of them on
     * every import (a skipped row keeps its scan state, so it is never "done"). The pass now obeys the same rule as
     * the import for local files: inside the added folders, videos and companions only, never an excluded folder.
     * Network rows are not local paths and pass untouched.
     */
    String scanClause(String column)
    {
        StringBuilder local = new StringBuilder("1");
        if (roots != null)
        {
            if (roots.isEmpty())
                local.append(" AND 0");
            else
            {
                local.append(" AND (");
                boolean first = true;
                for (String root : roots)
                {
                    String literal = VideoStoreImportImpl.literalPrefix(root + "/").replace("'", "''");
                    if (!first)
                        local.append(" OR ");
                    first = false;
                    local.append(column).append(" LIKE '").append(literal).append("%' ESCAPE '\\' OR ")
                        .append(column).append(" LIKE 'file://").append(literal).append("%' ESCAPE '\\'");
                }
                local.append(")");
            }
        }
        local.append(typeClause(column));
        local.append(exclusionClause(column));
        return " AND ((" + column + " NOT LIKE '/%' AND " + column + " NOT LIKE 'file://%') OR (" + local + "))";
    }

    /** R35: which storages and folders the import reads, and why, for its diagnostics line. No file names. */
    String describe(List<String> storages)
    {
        StringBuilder words = new StringBuilder(reason);
        int read = 0;
        for (String storage : storages)
        {
            int folders = foldersOn(storage).size();
            if (folders > 0)
                read++;
            words.append("; ").append(storage).append(": ")
                .append(folders == 0 ? "not read" : folders + (folders == 1 ? " folder" : " folders"));
        }
        words.append("; ").append(read).append(" of ").append(storages.size()).append(" storages read");
        if (!excluded.isEmpty())
            words.append("; ").append(excluded.size()).append(" excluded");
        return words.toString();
    }

    /** "file:///storage/X/NVIDIA" and "/storage/X/NVIDIA" both give "/storage/X/NVIDIA"; network places none. */
    static List<String> localPaths(Set<String> places)
    {
        List<String> paths = new ArrayList<>();
        if (places == null)
            return paths;
        for (String place : places)
        {
            if (place == null || place.isEmpty())
                continue;
            String path;
            if (place.startsWith("/"))
                path = place;
            else
            {
                Uri uri = Uri.parse(place);
                if (!"file".equalsIgnoreCase(uri.getScheme()))
                    continue;
                path = uri.getPath();
            }
            if (path == null || path.isEmpty())
                continue;
            while (path.length() > 1 && path.endsWith("/"))
                path = path.substring(0, path.length() - 1);
            paths.add(path);
        }
        return paths;
    }

    /**
     * The folders to read on one storage: the storage itself when there is no folder rule; otherwise each added
     * folder inside it (or the storage, when an added folder holds the whole storage). Empty: nothing to read there.
     */
    List<String> foldersOn(String storage)
    {
        List<String> folders = new ArrayList<>();
        if (storage == null || storage.isEmpty())
            return folders;
        String base = storage.endsWith("/") && storage.length() > 1 ? storage.substring(0, storage.length() - 1)
                                                                      : storage;
        if (roots == null)
        {
            folders.add(base);
            return folders;
        }
        for (String root : roots)
        {
            if (root.equals(base) || base.startsWith(root + "/"))
            {
                folders.clear();
                folders.add(base);
                return folders;
            }
            if (root.startsWith(base + "/") && !insideAny(root, folders))
                folders.add(root);
        }
        return folders;
    }

    private static boolean insideAny(String path, List<String> folders)
    {
        for (String folder : folders)
            if (path.equals(folder) || path.startsWith(folder + "/"))
                return true;
        return false;
    }

    /** " AND (_data LIKE '%.mkv' OR …)": videos, subtitles and companions only. */
    static String typeClause(String column)
    {
        StringBuilder clause = new StringBuilder(" AND (");
        boolean first = true;
        List<String> extensions = new ArrayList<>(ArchosMediaFile.videoAndSubtitleExtensions());
        Collections.addAll(extensions, COMPANIONS);
        for (String extension : extensions)
        {
            if (!extension.matches("[a-z0-9]+"))
                continue;
            if (!first)
                clause.append(" OR ");
            clause.append(column).append(" LIKE '%.").append(extension).append("'");
            first = false;
        }
        if (first)
            return "";
        return clause.append(")").toString();
    }

    /** "(_data LIKE '%.mkv' OR …)" for the video extensions alone (scanning rules: Skip small files). */
    static String typeClauseVideos(String column)
    {
        StringBuilder clause = new StringBuilder("(");
        boolean first = true;
        for (String extension : ArchosMediaFile.videoExtensions())
        {
            if (!extension.matches("[a-z0-9]+"))
                continue;
            if (!first)
                clause.append(" OR ");
            clause.append(column).append(" LIKE '%.").append(extension).append("'");
            first = false;
        }
        if (first)
            return "0";
        return clause.append(")").toString();
    }

    /** " AND _data NOT LIKE '/excluded/%' ESCAPE '\'" for every excluded local folder. */
    String exclusionClause(String column)
    {
        StringBuilder clause = new StringBuilder();
        for (String folder : excluded)
        {
            String literal = VideoStoreImportImpl.literalPrefix(folder + "/").replace("'", "''");
            clause.append(" AND ").append(column).append(" NOT LIKE '").append(literal).append("%' ESCAPE '\\'");
        }
        return clause.toString();
    }

    /** For the tests and the import trace: whether a folder rule is in force. */
    boolean hasFolderRule()
    {
        return roots != null;
    }
}
