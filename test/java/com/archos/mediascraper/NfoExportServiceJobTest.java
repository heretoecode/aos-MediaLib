package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class NfoExportServiceJobTest
{
    @Test public void legacyServiceRouteUsesCountedJobAndSkipsPutioWithoutMetadataOrNetwork() throws Exception
    {
        NfoExportService service = new NfoExportService();
        ReflectionHelpers.callInstanceMethod(service, "attachBaseContext",
                                             ClassParameter.from(Context.class, RuntimeEnvironment.getApplication()));
        MatrixCursor cursor = new MatrixCursor(NfoExportJob.PROJECTION);
        cursor.addRow(new Object[] {44, "webdavs://webdav.put.io/Films/One.mkv", "One", 0, 0, 0, 0, 0, 0});
        ReflectionHelpers.callInstanceMethod(service, "handleCursor", ClassParameter.from(Cursor.class, cursor));
        assertTrue(cursor.isClosed());
        assertTrue(NfoExportProgress.current().finished);
        assertEquals(1, NfoExportProgress.current().total);
        assertEquals(1, NfoExportProgress.current().skippedReadOnly);
        assertEquals(0, NfoExportProgress.current().failed);
    }
}
