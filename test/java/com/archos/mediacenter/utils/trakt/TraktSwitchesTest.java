package com.archos.mediacenter.utils.trakt;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import androidx.preference.PreferenceManager;

import com.archos.environment.ArchosUtils;
import com.archos.environment.NetworkState;
import com.archos.mediacenter.utils.videodb.PlaybackWatched;
import com.archos.mediaprovider.VideoDb;
import com.archos.mediaprovider.video.VideoProvider;
import com.archos.mediaprovider.video.VideoStore;
import com.uwetrottmann.trakt5.entities.BaseMovie;
import com.uwetrottmann.trakt5.entities.Movie;
import com.uwetrottmann.trakt5.entities.MovieIds;
import com.uwetrottmann.trakt5.entities.SyncItems;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/** R425: Trakt hears what was watched only once its switch is on, or when it is sent by hand. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class TraktSwitchesTest
{
    private SharedPreferences prefs;
    private Trakt trakt;
    private TraktService service;
    private SQLiteDatabase library;

    @Before
    public void aFilmWatchedHereAndAnAccount()
    {
        Application app = RuntimeEnvironment.getApplication();
        ArchosUtils.setGlobalContext(app);
        Robolectric.setupContentProvider(VideoProvider.class, VideoStore.AUTHORITY);
        library = VideoDb.get(app);
        library.execSQL("DELETE FROM files");
        library.execSQL("INSERT INTO files(_id,remote_id,_data,media_type,volume_hidden,duration,bookmark,Archos_traktSeen,"
                            + "Archos_lastTimePlayed) VALUES(71,71,'/movie.mp4',3,0,5400000,-2,0,1700000000)");
        library.execSQL("INSERT INTO movie(video_id,m_online_id) VALUES(71,42)");
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().putString(Trakt.KEY_TRAKT_ACCESS_TOKEN, "made-up").commit();
        trakt = spy(new Trakt(app, mock(Trakt.MyTraktV2.class, RETURNS_DEEP_STUBS)));
        doReturn(Trakt.Result.getSuccess()).when(trakt).getLastActivity();
        doReturn(Trakt.Result.getError()).when(trakt).getLists(anyInt());
        doReturn(Trakt.Result.getSuccess()).when(trakt).markAs(any(), any(SyncItems.class), anyBoolean());
        service = Robolectric.buildService(TraktService.class).get();
        NetworkState network = mock(NetworkState.class);
        when(network.isConnected()).thenReturn(true);
        ReflectionHelpers.setField(service, "mNetworkState", network);
        ReflectionHelpers.setField(service, "mTrakt", trakt);
        ReflectionHelpers.setField(service, "mPreferences", prefs);
        Trakt.setFirstSyncDone(prefs, true);
    }

    private void sync()
    {
        ReflectionHelpers.callInstanceMethod(service, "sync", ClassParameter.from(int.class,
            TraktService.FLAG_SYNC_TO_TRAKT_WATCHED | TraktService.FLAG_SYNC_LAST_ACTIVITY_VETO));
    }

    @Test
    public void signedInAndNoMore()
    {
        assertFalse(Trakt.isLiveScrobblingEnabled(prefs));
        assertFalse(Trakt.getSyncPlaybackPreference(prefs));
        sync();
        verify(trakt, never()).markAs(any(), any(SyncItems.class), anyBoolean());
        prefs.edit().putBoolean(Trakt.KEY_TRAKT_LIVE_SCROBBLING, true).commit();
        sync();
        verify(trakt, times(1)).markAs(eq(Trakt.ACTION_SEEN), any(SyncItems.class), anyBoolean());
    }

    /** R426: "Send everything to Trakt again" is a press of its own, whatever the switches say. */
    @Test
    public void sentByHand() throws Exception
    {
        library.execSQL("UPDATE files SET Archos_traktSeen=1");
        library.execSQL("INSERT INTO files(_id,remote_id,_data,media_type,volume_hidden,duration,Archos_traktSeen,"
                            + "Archos_lastTimePlayed) VALUES(72,72,'/there.mp4',3,0,5400000,1,1700000100),"
                            + "(73,73,'/copy.mp4',3,0,5400000,1,1700000200)");
        library.execSQL("INSERT INTO movie(video_id,m_online_id) VALUES(72,43),(73,42)");
        BaseMovie there = new BaseMovie();
        there.movie = new Movie();
        there.movie.ids = MovieIds.tmdb(43);
        doReturn(new Trakt.Result(Trakt.Status.SUCCESS, List.of(there), Trakt.Result.ObjectType.MOVIES))
            .when(trakt).getAllMovies(any(), anyBoolean());
        doReturn(new Trakt.Result(Trakt.Status.SUCCESS, List.of(), Trakt.Result.ObjectType.SHOWS_PER_SEASON))
            .when(trakt).getAllShows(any());
        ReflectionHelpers.setField(service, "mTrakt", trakt);
        Class<?> kind = Class.forName(TraktService.class.getName() + "$TraktHandler");
        Handler handler = (Handler) ReflectionHelpers.callConstructor(kind,
            ClassParameter.from(TraktService.class, service),
            ClassParameter.from(Looper.class, Looper.getMainLooper()),
            ClassParameter.from(Context.class, service));
        String send = ReflectionHelpers.getStaticField(TraktService.class, "INTENT_ACTION_FORCE_PUSH");
        handler.handleMessage(Message.obtain(handler, 1, new Intent(send)));
        ArgumentCaptor<SyncItems> sent = ArgumentCaptor.forClass(SyncItems.class);
        verify(trakt, times(1)).markAs(eq(Trakt.ACTION_SEEN), sent.capture(), anyBoolean());
        assertEquals("one film, once, and not what Trakt has", 1, sent.getValue().movies.size());
        assertEquals(Integer.valueOf(42), sent.getValue().movies.get(0).ids.tmdb);
        assertEquals("nothing is left waiting", 0, waiting());
    }

    /** R427: marked by hand, it waits for Trakt; unmarked again, Trakt never hears of it. */
    @Test
    public void whatIsMarkedWaitsForTrakt()
    {
        ContentResolver resolver = RuntimeEnvironment.getApplication().getContentResolver();
        doReturn(Trakt.Result.get(Trakt.Status.ERROR_NETWORK), Trakt.Result.getSuccess())
            .when(trakt).markAs(any(), any(SyncItems.class), anyBoolean());
        MarkedForTrakt.queue(resolver, "_id=?", new String[] {"71"}, "account");
        assertEquals(1, waiting());
        assertEquals(Trakt.Status.ERROR_NETWORK, MarkedForTrakt.send(resolver, trakt, "account"));
        assertEquals("kept for the next time", 1, waiting());
        doReturn(Trakt.Result.getSuccess()).when(trakt).findPlaybackWatch(any());
        doReturn(Trakt.Result.getSuccess()).when(trakt).postPlaybackWatch(any());
        doReturn(Trakt.Status.SUCCESS).when(trakt).clearWatchedPlayback(any());
        assertEquals(Trakt.Status.SUCCESS, TraktService.uploadPlaybackWatches(resolver, trakt, "account"));
        verify(trakt, times(1)).findPlaybackWatch(any());
        assertEquals(0, waiting());
        MarkedForTrakt.queue(resolver, "_id=?", new String[] {"71"}, "account");
        resolver.update(VideoStore.Video.Media.EXTERNAL_CONTENT_URI, PlaybackWatched.manualChange(false, true),
                        "_id=71", null);
        assertEquals(0, waiting());
    }

    private int waiting()
    {
        try (Cursor row = library.rawQuery("SELECT * FROM playback_watches", null))
        {
            return row.getCount();
        }
    }
}
