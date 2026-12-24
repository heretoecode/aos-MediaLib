package com.archos.mediacenter.utils.trakt;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.provider.BaseColumns;

import com.archos.mediacenter.utils.trakt.Trakt.Status;
import com.archos.mediacenter.utils.videodb.PlaybackWatched;
import com.archos.mediaprovider.video.VideoStore;
import com.archos.mediaprovider.video.VideoStore.Video.VideoColumns;
import com.uwetrottmann.trakt5.entities.BaseEpisode;
import com.uwetrottmann.trakt5.entities.BaseMovie;
import com.uwetrottmann.trakt5.entities.BaseSeason;
import com.uwetrottmann.trakt5.entities.BaseShow;
import com.uwetrottmann.trakt5.entities.EpisodeIds;
import com.uwetrottmann.trakt5.entities.MovieIds;
import com.uwetrottmann.trakt5.entities.SyncEpisode;
import com.uwetrottmann.trakt5.entities.SyncItems;
import com.uwetrottmann.trakt5.entities.SyncMovie;

import org.threeten.bp.Instant;
import org.threeten.bp.OffsetDateTime;
import org.threeten.bp.ZoneOffset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What was marked as watched by hand. It counts here at once; it waits in the queue of watched titles until Trakt has
 * taken it, a hundred at a time.
 */
public final class MarkedForTrakt
{
    private static final Uri VIDEOS = VideoStore.Video.Media.EXTERNAL_CONTENT_URI;
    private static final String MARKED = "marked-";
    private static final int AT_ONCE = 100;
    private static final String[] TITLE =
    {
        BaseColumns._ID, VideoColumns.SCRAPER_M_ONLINE_ID, VideoColumns.SCRAPER_E_ONLINE_ID,
        VideoColumns.SCRAPER_S_ONLINE_ID, VideoColumns.SCRAPER_E_SEASON, VideoColumns.SCRAPER_E_EPISODE,
        VideoColumns.ARCHOS_LAST_TIME_PLAYED
    };

    private MarkedForTrakt()
    {
    }

    /** These videos, watched as of now. A video Trakt has no name for stays between us. */
    public static void queue(ContentResolver resolver, String where, String[] which, String account)
    {
        queue(resolver, where, which, account, null);
    }

    /** Everything watched here that Trakt doesn't have, as of when it was watched. */
    @SuppressWarnings("unchecked")
    static Status queueMissing(ContentResolver resolver, Trakt trakt, String account)
    {
        Trakt.Result films = trakt.getAllMovies(Trakt.LIBRARY_WATCHED, true);
        if (films.status != Status.SUCCESS)
        {
            return films.status;
        }
        Trakt.Result shows = trakt.getAllShows(Trakt.LIBRARY_WATCHED);
        if (shows.status != Status.SUCCESS)
        {
            return shows.status;
        }
        Set<String> there = new HashSet<>();
        for (BaseMovie film : (List<BaseMovie>) films.obj)
        {
            if (film.movie != null && film.movie.ids != null)
            {
                there.add(film(String.valueOf(film.movie.ids.tmdb)));
            }
        }
        for (BaseShow show : (List<BaseShow>) shows.obj)
        {
            if (show.show != null && show.show.ids != null && show.seasons != null)
            {
                String tmdb = String.valueOf(show.show.ids.tmdb);
                show.seasons.forEach(season -> addEpisodes(there, tmdb, season));
            }
        }
        queue(resolver, VideoColumns.ARCHOS_TRAKT_SEEN + "=1", null, account, there);
        return Status.SUCCESS;
    }

    private static void addEpisodes(Set<String> there, String show, BaseSeason season)
    {
        if (season.episodes != null)
        {
            for (BaseEpisode episode : season.episodes)
            {
                there.add(episode(show, String.valueOf(season.number), String.valueOf(episode.number)));
            }
        }
    }

    private static String film(String tmdb)
    {
        return "film " + tmdb;
    }

    private static String episode(String show, String season, String number)
    {
        return show + " " + season + " " + number;
    }

    private static void queue(ContentResolver resolver, String where, String[] which, String account,
                              Set<String> there)
    {
        if (account == null)
        {
            return;
        }
        long now = System.currentTimeMillis();
        List<ContentValues> waiting = new ArrayList<>();
        Set<String> had = there == null ? new HashSet<>() : there;
        try (Cursor row = resolver.query(VIDEOS, TITLE, where, which, null))
        {
            while (row != null && row.moveToNext())
            {
                boolean episode = row.getInt(2) > 0;
                int tmdb = episode ? row.getInt(2) : row.getInt(1);
                String name = episode ? episode(row.getString(3), row.getString(4), row.getString(5))
                                      : film(row.getString(1));
                // Two copies of a film were watched once
                if (tmdb > 0 && had.add(name))
                {
                    long played = there == null ? 0 : row.getLong(6);
                    ContentValues one = new ContentValues();
                    one.put("session", MARKED + row.getLong(0) + "-" + now);
                    one.put("file_id", row.getLong(0));
                    one.put("account", account);
                    one.put("watched_at", played > 0 ? played : now / 1000);
                    one.put("tmdb_id", tmdb);
                    one.put("episode", episode ? 1 : 0);
                    waiting.add(one);
                }
            }
        }
        for (ContentValues one : waiting)
        {
            resolver.insert(PlaybackWatched.PENDING, one);
        }
    }

    /**
     * Sends them together. When no answer comes, each goes on its own later, and asks first whether Trakt has it
     * after all (TraktService's uploadPlaybackWatches).
     */
    static Status send(ContentResolver resolver, Trakt trakt, String account)
    {
        while (true)
        {
            List<String> sessions = new ArrayList<>();
            List<SyncMovie> films = new ArrayList<>();
            List<SyncEpisode> episodes = new ArrayList<>();
            try (Cursor row = resolver.query(PlaybackWatched.PENDING,
                                             new String[] {"session", "tmdb_id", "episode", "watched_at"},
                                             "account=? AND attempted=0 AND session LIKE '" + MARKED + "%'",
                                             new String[] {account}, "watched_at, session"))
            {
                while (row != null && row.moveToNext() && sessions.size() < AT_ONCE)
                {
                    sessions.add("'" + row.getString(0) + "'");
                    OffsetDateTime at = Instant.ofEpochSecond(row.getLong(3)).atOffset(ZoneOffset.UTC);
                    if (row.getInt(2) != 0)
                    {
                        episodes.add(new SyncEpisode().id(EpisodeIds.tmdb(row.getInt(1))).watchedAt(at));
                    }
                    else
                    {
                        films.add(new SyncMovie().id(MovieIds.tmdb(row.getInt(1))).watchedAt(at));
                    }
                }
            }
            if (sessions.isEmpty())
            {
                return Status.SUCCESS;
            }
            String these = "session IN (" + String.join(",", sessions) + ")";
            ContentValues tried = new ContentValues();
            tried.put("attempted", 1);
            resolver.update(PlaybackWatched.PENDING, tried, these, null);
            SyncItems items = new SyncItems();
            if (!films.isEmpty())
            {
                items.movies(films);
            }
            if (!episodes.isEmpty())
            {
                items.episodes(episodes);
            }
            Status status = trakt.markAs(Trakt.ACTION_SEEN, items, false).status;
            if (status != Status.SUCCESS && status != Status.SUCCESS_ALREADY)
            {
                return status;
            }
            resolver.delete(PlaybackWatched.PENDING, these, null);
        }
    }
}
