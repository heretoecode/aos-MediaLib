package com.archos.medialib;

import android.content.SharedPreferences;
import android.os.SystemClock;

import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase;

import java.util.HashMap;
import java.util.Map;

/**
 * Supernova 0.161 (R318): logins kept in the app's settings (Trakt, OpenSubtitles) are sealed as the network logins
 * are, under a key held in the Android Keystore: the settings hold nothing that could be used elsewhere.
 */
public final class SealedText {
    /** Asking the Keystore takes a while and pages ask often: what it said is kept while the app runs. */
    private static final Map<String, String> OPENED = new HashMap<>();
    private static final int MOST_OPENED = 8;
    /** One it wouldn't open is tried again after this; meanwhile there is no login. */
    private static final long REFUSED_MS = 60_000;
    private static final Map<String, Long> REFUSED = new HashMap<>();

    private SealedText() {
    }

    /** Sealed; as it is where this device has no key to seal with, so that a sign-in isn't lost over it. */
    public static String seal(String plain) {
        String sealed = plain == null ? null : NetworkCredentialsDatabase.encrypt(plain);
        if (sealed == null) {
            return plain;
        }
        synchronized (OPENED) {
            remember(sealed, plain);
        }
        return sealed;
    }

    /** Whether there is a login, without opening it: any thread may ask. One that wouldn't open doesn't count. */
    public static boolean there(String kept) {
        synchronized (OPENED) {
            return kept != null && !REFUSED.containsKey(kept);
        }
    }

    /** What was sealed; one kept before 0.161 is as it is; null for one sealed under a key that has gone. */
    public static String open(String kept) {
        if (!sealed(kept)) {
            return kept;
        }
        synchronized (OPENED) {
            String plain = OPENED.get(kept);
            Long refused = REFUSED.get(kept);
            if (plain != null || refused != null && SystemClock.elapsedRealtime() - refused < REFUSED_MS) {
                return plain;
            }
            plain = NetworkCredentialsDatabase.decrypt(kept);
            if (plain == null) {
                REFUSED.put(kept, SystemClock.elapsedRealtime());
            } else {
                REFUSED.remove(kept);
                remember(kept, plain);
            }
            return plain;
        }
    }

    private static void remember(String sealed, String plain) {
        if (OPENED.size() >= MOST_OPENED) {
            OPENED.clear();
        }
        OPENED.put(sealed, plain);
    }

    private static boolean sealed(String kept) {
        return kept != null && kept.startsWith(NetworkCredentialsDatabase.SEALED_PREFIX);
    }

    /** Those kept before 0.161 are sealed. Off the main thread. */
    public static void sealOld(SharedPreferences pref, String... keys) {
        SharedPreferences.Editor edit = null;
        for (String key : keys) {
            String kept = pref.getString(key, null);
            if (kept == null || kept.isEmpty() || sealed(kept)) {
                continue;
            }
            String sealed = seal(kept);
            if (sealed(sealed)) {
                edit = (edit == null ? pref.edit() : edit).putString(key, sealed);
            }
        }
        if (edit != null) {
            edit.apply();
        }
    }

    /** Tests only: as after the app starts again. */
    public static void startedAgain() {
        synchronized (OPENED) {
            OPENED.clear();
            REFUSED.clear();
        }
    }
}
