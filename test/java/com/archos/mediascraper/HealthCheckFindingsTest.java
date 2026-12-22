// Copyright 2026 Supernova contributors
// SPDX-License-Identifier: Apache-2.0
package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.archos.environment.ArchosUtils;
import com.archos.filecorelibrary.FileUtilsQ;
import com.archos.filecorelibrary.ListingEngine;
import com.archos.filecorelibrary.MetaFile2;
import com.archos.mediacenter.filecoreextension.upnp2.UpnpListingEngine;
import com.archos.mediacenter.filecoreextension.upnp2.UpnpRawLister;
import com.archos.mediacenter.filecoreextension.upnp2.UpnpServiceManager;
import com.archos.mediacenter.utils.ISO639codes;
import com.archos.mediacenter.utils.trakt.Trakt;
import com.archos.mediacenter.utils.trakt.TraktService;
import com.archos.mediaprovider.video.ScraperStore;
import com.archos.mediaprovider.video.VideoStore;
import com.uwetrottmann.trakt5.entities.LastActivities2;
import com.uwetrottmann.trakt5.entities.LastActivityEpisodes;
import com.uwetrottmann.trakt5.entities.LastActivityMovies;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.jupnp.controlpoint.ActionCallback;
import org.jupnp.model.meta.Device;
import org.jupnp.model.meta.Service;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** 0.160.3: faults the code scanners found in the media library. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HealthCheckFindingsTest {
    private Context context;

    @Before public void context() {
        context = ApplicationProvider.getApplicationContext();
        ArchosUtils.setGlobalContext(context);
        FileUtilsQ.getInstance(context);
    }

    /** A media server that answers at once answered before the wait began, and the wait then never ended. */
    @Test(timeout = 20000) public void anAnswerBeforeTheWaitIsNotMissed() throws Exception {
        Device device = mock(Device.class);
        when(device.findService(any(org.jupnp.model.types.ServiceId.class)))
            .thenReturn(mock(Service.class, RETURNS_DEEP_STUBS));
        UpnpServiceManager manager = mock(UpnpServiceManager.class, call -> {
            if (call.getMethod().getName().equals("getDeviceByKey_blocking"))
                return device;
            if (call.getMethod().getName().equals("execute"))
                ((ActionCallback) call.getArgument(0)).failure(null, null, "refused");
            return RETURNS_DEFAULTS.answer(call);
        });
        try (MockedStatic<UpnpServiceManager> shared = mockStatic(UpnpServiceManager.class)) {
            shared.when(() -> UpnpServiceManager.getSingleton(any())).thenReturn(manager);
            List<MetaFile2> files = new UpnpRawLister(Uri.parse("upnp://42/0")).getFileList();
            assertNull(files);
        }
    }

    @Test public void aMediaServerThatHasGoneSaysSo() {
        AtomicReference<ListingEngine.ErrorEnum> told = new AtomicReference<>();
        UpnpListingEngine engine = new UpnpListingEngine(context, Uri.parse("upnp://42/0"));
        ListingEngine.Listener listener = mock(ListingEngine.Listener.class, call -> {
            if (call.getMethod().getName().equals("onListingFatalError"))
                told.set(call.getArgument(1));
            return null;
        });
        engine.setListener(listener);
        engine.listFiles(null, "0");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(ListingEngine.ErrorEnum.ERROR_UPNP_BROWSE_ERROR, told.get());
    }

    @Test public void aLanguageCodeNobodyKnowsIsShownAsItIs() {
        assertEquals("qq", ISO639codes.getLanguageNameFor2LetterCode("qq"));
    }

    @Test public void aCollectionSeenForTheFirstTimeIsAdded() {
        Collections stored = Robolectric.setupContentProvider(Collections.class, ScraperStore.AUTHORITY);
        CollectionTags tags = new CollectionTags();
        tags.setId(7);
        tags.setTitle("The Harbour Collection");
        tags.save(context, false);
        assertEquals(1, stored.applied.size());
        assertTrue("an update of a row that is not there", stored.applied.get(0).isInsert());
    }

    @Config(sdk = 28)
    @Test public void aPictureNeverDownloadedDoesNotStopAnNfoExport() {
        ScraperImage picture = new ScraperImage(ScraperImage.Type.MOVIE_POSTER, "Harbour");
        ReflectionHelpers.callStaticMethod(NfoWriter.class, "exportImage",
            ClassParameter.from(ScraperImage.class, picture),
            ClassParameter.from(Uri.class, Uri.fromFile(context.getFilesDir())),
            ClassParameter.from(String.class, "Harbour-poster.jpg"));
    }

    @Test public void indexingAFileWhenTheStoreDoesNotAnswer() {
        Collections silent = Robolectric.setupContentProvider(Collections.class,
            VideoStore.Video.Media.EXTERNAL_CONTENT_URI.getAuthority());
        VideoStore.requestIndexing(Uri.parse("file:///films/Harbour.mkv"), context, true);
        assertTrue(silent.asked > 0);
    }

    /** A new Trakt account has never watched or paused anything: those dates are missing. */
    @Test public void aTraktAccountWithNoHistoryIsRead() {
        LastActivities2 activity = new LastActivities2();
        activity.movies = new LastActivityMovies();
        activity.episodes = new LastActivityEpisodes();
        Trakt.Result answer = new Trakt.Result(Trakt.Status.SUCCESS, activity, Trakt.Result.ObjectType.LAST_ACTIVITY);
        TraktService service = Robolectric.buildService(TraktService.class).create().get();
        int flags = ReflectionHelpers.callInstanceMethod(TraktService.class, service, "getFlagsFromTraktLastActivity",
            ClassParameter.from(Trakt.Result.class, answer), ClassParameter.from(long.class, 1L),
            ClassParameter.from(long.class, 1L));
        assertEquals(0, flags);
        service.onDestroy();
    }

    public static class Collections extends ContentProvider {
        final List<ContentProviderOperation> applied = new ArrayList<>();
        int asked;

        @Override public boolean onCreate() {
            return true;
        }

        @Override public Cursor query(Uri uri, String[] columns, String where, String[] values, String order) {
            asked++;
            return columns != null && ScraperStore.AUTHORITY.equals(uri.getAuthority())
                ? new android.database.MatrixCursor(columns) : null;
        }

        @Override public ContentProviderResult[] applyBatch(ArrayList<ContentProviderOperation> operations) {
            applied.addAll(operations);
            return new ContentProviderResult[] { new ContentProviderResult(1) };
        }

        @Override public String getType(Uri uri) {
            return null;
        }

        @Override public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override public int delete(Uri uri, String where, String[] values) {
            return 0;
        }

        @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
            return 0;
        }
    }
}
