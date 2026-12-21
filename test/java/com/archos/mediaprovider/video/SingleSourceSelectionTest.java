package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import android.app.Application;
import android.net.Uri;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class SingleSourceSelectionTest
{
    @Test public void selectsOnlyTheRegisteredRootWithoutChangingTheOriginalSelection()
    {
        List<Uri> roots = List.of(Uri.parse("smb://nas/Films"), Uri.parse("smb://nas/Shows"));
        assertEquals(List.of(roots.get(0)), NetworkAutoRefresh.selectSource(roots, Uri.parse("smb://nas/Films/")));
        assertEquals(2, roots.size());
        assertTrue(NetworkAutoRefresh.selectSource(roots, Uri.parse("smb://nas")).isEmpty());
        assertTrue(NetworkAutoRefresh.selectSource(roots, Uri.parse("smb://other/Films")).isEmpty());
    }
}
