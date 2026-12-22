package com.archos.mediacenter.utils.introdb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import java.io.File;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** R292: opening the player only tells IntroDB which app it is in; nothing is made or read until a worker asks. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 28)
public class IntroDbFirstRequestTest
{
    @Before @After public void afresh() throws Exception
    {
        forget(IntroDbApiHelper.class, "sInstance");
        forget(IntroDbAppApiHelper.class, "sInstance");
        forget(com.archos.mediascraper.ScraperCache.class, "cache");
    }

    @Test public void openingThePlayerTouchesNoDisk()
    {
        AtomicInteger asked = new AtomicInteger();
        Context app = new ContextWrapper(RuntimeEnvironment.getApplication())
        {
            @Override public Context getApplicationContext()
            {
                return this;
            }

            @Override public File getCacheDir()
            {
                asked.incrementAndGet();
                return super.getCacheDir();
            }
        };
        IntroDbManager.init(app);
        assertEquals("nothing is looked for as the player opens", 0, asked.get());
        IntroDbApiHelper first = IntroDbApiHelper.getInstance();
        assertTrue("the first request finds the shared cache", asked.get() > 0);
        IntroDbManager.init(app);
        assertSame("the next film uses the same client", first, IntroDbApiHelper.getInstance());
    }

    private static void forget(Class<?> type, String name) throws Exception
    {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, null);
    }
}
