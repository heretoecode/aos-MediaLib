package com.archos.medialib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** R318: logins in the app's settings are sealed under a key of the Android Keystore, as the network logins are. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SealedTextTest {
    private SecretKey key;

    @Before
    public void aKeyOfOurOwn() throws Exception {
        key = made();
        NetworkCredentialsDatabase.setKeysForTest(() -> key);
        SealedText.startedAgain();
    }

    @After
    public void noKeyOfOurOwn() {
        NetworkCredentialsDatabase.setKeysForTest(null);
        SealedText.startedAgain();
    }

    private static SecretKey made() throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return generator.generateKey();
    }

    @Test
    public void whatIsKeptCannotBeReadAndOpensAgain() {
        String kept = SealedText.seal("made-up-token");
        assertFalse(kept.contains("made-up-token"));
        SealedText.startedAgain();
        assertTrue(SealedText.there(kept));
        assertEquals("made-up-token", SealedText.open(kept));
        assertNull(SealedText.seal(null));
        assertNull(SealedText.open(null));
        assertFalse(SealedText.there(null));
    }

    @Test
    public void oneFromBeforeIsAsItIs() {
        assertEquals("made-up-token", SealedText.open("made-up-token"));
        assertTrue(SealedText.there("made-up-token"));
    }

    @Test
    public void aDeviceWithoutAKeyKeepsTheSignIn() {
        NetworkCredentialsDatabase.setKeysForTest(() -> {
            throw new java.security.KeyStoreException("made up");
        });
        assertEquals("made-up-token", SealedText.seal("made-up-token"));
    }

    @Test
    public void oneWhoseKeyHasGoneIsNoSignInUntilItOpens() throws Exception {
        String kept = SealedText.seal("made-up-token");
        SealedText.startedAgain();
        SecretKey first = key;
        key = made();
        assertNull(SealedText.open(kept));
        assertFalse(SealedText.there(kept));
        key = first;
        assertNull("not asked again at once", SealedText.open(kept));
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2));
        assertEquals("made-up-token", SealedText.open(kept));
        assertTrue(SealedText.there(kept));
    }
}
