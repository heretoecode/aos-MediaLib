// Copyright 2017 Archos SA
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.archos.mediascraper;

import android.content.ContentProviderOperation;
import android.content.ContentProviderOperation.Builder;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.OperationApplicationException;
import android.net.Uri;
import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.provider.BaseColumns;
import android.text.TextUtils;

import com.archos.mediaprovider.video.ScraperStore;
import com.archos.mediaprovider.video.VideoStore;
import com.archos.mediascraper.ScraperImage.Type;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

public class EpisodeTags extends BaseTags {
    private static final Logger log = LoggerFactory.getLogger(EpisodeTags.class);
    private ShowTags mShowTags;
    private String mShowTitle;
    private long mShowId;
    private int mSeason;
    private int mEpisode;
    private Date mAired;
    private final static SimpleDateFormat sDateFormatter = new SimpleDateFormat("yyyy-MM-dd");
    private final static Date DEFAULT_DATE = new Date(0);

    @SuppressWarnings("hiding") // this has to be defined for every parcelable this way
    public static final Parcelable.Creator<EpisodeTags> CREATOR = new Parcelable.Creator<EpisodeTags>() {

        public EpisodeTags createFromParcel(Parcel in) {
            return new EpisodeTags(in);
        }

        public EpisodeTags[] newArray(int size) {
            return new EpisodeTags[size];
        }
    };
    private ScraperImage mEpisodePicture;

    public EpisodeTags(Parcel in) {
        super(in);
        readFromParcel(in);
    }

    public EpisodeTags() {
        super();
    }

    public EpisodeTags(ShowTags showTags, int season, int episode) {
        super();
        mShowTags = showTags;
        mEpisode = episode;
        mSeason = season;
        mShowId = showTags.showId;
        mShowTitle = showTags.getTitle();
        mTitle = showTags.getTitle() + " S" + season + "E" + episode;
    }
    
    public Date getAired() { return mAired; }
    public int getEpisode() { return mEpisode; }
    public int getSeason() { return mSeason; }
    public long getShowId() { return mShowId; }
    public ShowTags getShowTags() { return mShowTags; }
    public String getShowTitle() {
        if (mShowTags != null)
            return mShowTags.getTitle();
        return mShowTitle;
    }

    @Override
    public ScraperImage getDefaultBackdrop() {
        return mShowTags == null ? null :
            mShowTags.getDefaultBackdrop();
    }
    @Override
    public List<ScraperImage> getBackdrops() {
        return mShowTags == null ? null :
            mShowTags.getBackdrops();
    }

    @Override
    public String getStorageName() {
        return mTitle + "S" + mSeason + "E" + mEpisode;
    }

    private static final String[] ID_PROJECTION = {
        BaseColumns._ID
    };
    private static final String WHERE_LARGEFILE =
            ScraperStore.ShowPosters.LARGE_FILE + "=?";
    @Override
    public long save(Context context, long videoId) {
        return saveInternal(context, videoId, null, null, null, null, null);
    }

    /** Compatible-parent restoration only. The caller must coordinate native originals/redo.
     * A different parent is deliberately refused: its shared pin and Collection need a separate policy.
     */
    public long savePreservingOwnedIdentity(Context context, long videoId, long metadataId,
            long expectedEpisodeProvider, long expectedShowId, long expectedShowProvider, Long expectedShowPin) {
        if (videoId <= 0 || metadataId <= 0 || expectedEpisodeProvider <= 0 || expectedShowId <= 0
                || expectedShowProvider <= 0 || mOnlineId <= 0 || mShowTags == null
                || mShowTags.getOnlineId() != expectedShowProvider)
            throw new IllegalArgumentException("Invalid or incompatible owned episode restoration");
        return saveInternal(context, videoId, metadataId, expectedEpisodeProvider,
                expectedShowId, expectedShowProvider, expectedShowPin);
    }

    /** Prepare a compatible-parent guarded batch; never saves a show or poster. */
    public OwnedCanonicalBatch prepareOwnedRestore(Context context, long videoId, long metadataId,
            long expectedEpisodeProvider, long expectedShowId, long expectedShowProvider, Long expectedShowPin) {
        if (videoId <= 0 || metadataId <= 0 || expectedEpisodeProvider <= 0 || expectedShowId <= 0
                || expectedShowProvider <= 0 || mOnlineId <= 0 || mShowTags == null
                || mShowTags.getOnlineId() != expectedShowProvider)
            throw new IllegalArgumentException("Invalid or incompatible owned episode restoration");
        return prepareSaveInternal(context, videoId, metadataId, expectedEpisodeProvider,
                expectedShowId, expectedShowProvider, expectedShowPin, null, null, (long)BaseTags.TV_SHOW, metadataId, false);
    }

    /** Reparent an owned episode to an existing receiving show, retaining both logical shows and their pins. */
    public OwnedCanonicalBatch prepareOwnedRestoreToExistingParent(Context context, long videoId, long metadataId,
            long expectedEpisodeProvider, long expectedShowId, long expectedShowProvider, Long expectedShowPin,
            long targetShowId, Long targetShowPin) {
        if (videoId <= 0 || metadataId <= 0 || expectedEpisodeProvider <= 0 || expectedShowId <= 0
                || expectedShowProvider <= 0 || targetShowId <= 0 || mOnlineId <= 0 || mShowTags == null || mShowTags.getOnlineId() <= 0)
            throw new IllegalArgumentException("Invalid owned episode parent replacement");
        return prepareSaveInternal(context, videoId, metadataId, expectedEpisodeProvider,
                expectedShowId, expectedShowProvider, expectedShowPin, targetShowId, targetShowPin, (long)BaseTags.TV_SHOW, metadataId, false);
    }

    /** Guarded indexed-file episode creation or reuse, including a change from another media kind. */
    public OwnedCanonicalBatch prepareCanonicalRestore(Context context,long videoId,long fileType,long fileMetadataId,
            long metadataId,Long oldEpisodeProvider,Long oldShowId,Long oldShowProvider,Long oldShowPin,
            long targetShowId,Long targetShowPin,boolean createNew) {
        if(videoId<=0||metadataId<=0||targetShowId<=0||mOnlineId<=0||mShowTags==null||mShowTags.getOnlineId()<=0||fileMetadataId< -1
                ||fileType!= -1&&fileType!=0&&fileType!=BaseTags.MOVIE&&fileType!=BaseTags.TV_SHOW
                ||!createNew&&(oldShowId==null||oldShowId<=0||oldShowProvider==null||oldShowProvider<=0)
                ||oldEpisodeProvider!=null&&oldEpisodeProvider< -1)throw new IllegalArgumentException("Invalid canonical episode restoration");
        return prepareSaveInternal(context,videoId,metadataId,oldEpisodeProvider,oldShowId,oldShowProvider,oldShowPin,
                targetShowId,targetShowPin,fileType,fileMetadataId,createNew);
    }

    private long saveInternal(Context context, long videoId, Long metadataId, Long expectedEpisodeProvider,
            Long expectedShowId, Long expectedShowProvider, Long expectedShowPin) {
        try {
            OwnedCanonicalBatch batch = prepareSaveInternal(context, videoId, metadataId, expectedEpisodeProvider, expectedShowId, expectedShowProvider, expectedShowPin, null, null, metadataId == null ? null : (long)BaseTags.TV_SHOW, metadataId, false);
            return batch == null ? -1 : batch.apply(context.getContentResolver());
        } catch (RemoteException | OperationApplicationException e) { log.error("Exception", e); return -1; }
    }

    private OwnedCanonicalBatch prepareSaveInternal(Context context, long videoId, Long metadataId, Long expectedEpisodeProvider,
            Long expectedShowId, Long expectedShowProvider, Long expectedShowPin, Long targetShowId, Long targetShowPin,
            Long expectedFileType, Long expectedFileMetadataId, boolean createNew) {
        // save the video id in this tag
        setVideoId(videoId);

        ContentResolver cr = context.getContentResolver();

        //---------------------------------------------------
        // Save or update the data for the TV show if needed
        //---------------------------------------------------
        long showId = metadataId == null ? mShowTags.save(context, videoId) : targetShowId == null ? expectedShowId : targetShowId;

        if (showId < 0) {
            log.error("Save aborted for episode {}: parent show could not be persisted", mTitle);
            return null;
        }

        if (log.isDebugEnabled()) log.debug("Save called for episode {} showId {} onlineId {}", mTitle, showId, mOnlineId);

        //---------------------------------------------------------------------------------------
        // Create a new entry for this episode in the database.
        //---------------------------------------------------------------------------------------
        ContentValues values = new ContentValues();
        values.put(ScraperStore.Episode.VIDEO_ID, Long.valueOf(videoId));
        if (metadataId != null) {
            values.put(ScraperStore.Episode.ID, metadataId);
            values.put(ScraperStore.Episode.RESTORE_EXPECTED_PARENT, expectedShowId);
            values.put(ScraperStore.Episode.RESTORE_FILE_TYPE, expectedFileType);values.put(ScraperStore.Episode.RESTORE_FILE_ID, expectedFileMetadataId);values.put(ScraperStore.Episode.RESTORE_CREATE_NEW, createNew);
            values.putNull(ScraperStore.Episode.AIRED);
            values.putNull(ScraperStore.Episode.COVER);
            values.putNull(ScraperStore.Episode.PICTURE);
            values.putNull(ScraperStore.Episode.POSTER_ID);
        }
        values.put(ScraperStore.Episode.NAME, mTitle);
        if(mAired != null) {
            values.put(ScraperStore.Episode.AIRED, Long.valueOf(mAired.getTime()));
        }
        values.put(ScraperStore.Episode.RATING, Float.valueOf(mRating));
        values.put(ScraperStore.Episode.PLOT, mPlot);
        values.put(ScraperStore.Episode.SEASON, Integer.valueOf(mSeason));
        values.put(ScraperStore.Episode.NUMBER, Integer.valueOf(mEpisode));
        values.put(ScraperStore.Episode.SHOW, Long.valueOf(showId));
        values.put(ScraperStore.Episode.IMDB_ID, mImdbId);
        values.put(ScraperStore.Episode.ONLINE_ID, Long.valueOf(mOnlineId));

        values.put(ScraperStore.Episode.ACTORS_FORMATTED, getActorsFormatted());
        values.put(ScraperStore.Episode.DIRECTORS_FORMATTED, getDirectorsFormatted());
        values.put(ScraperStore.Episode.WRITERS_FORMATTED, getWritersFormatted());

        File cover = getCover();
        String coverPath = (cover != null) ? cover.getPath() : null;
        if (coverPath != null && !coverPath.isEmpty())
            values.put(ScraperStore.Episode.COVER, coverPath);
        ScraperImage pic = getEpisodePicture();
        if(pic!=null && pic.getLargeFile()!=null)
            values.put(ScraperStore.Episode.PICTURE, pic.getLargeFile());

        // need to find the poster id in the database
        ScraperImage poster = getDefaultPoster();
        long posterId = -1;

        if (poster != null && metadataId == null) {
            // get or save this poster
            posterId = poster.save(context, showId);
        }
        if (posterId != -1) {
            values.put(ScraperStore.Episode.POSTER_ID, posterId);
        }

        // build list of operations
        Builder cop = null;
        ArrayList<ContentProviderOperation> allOperations = new ArrayList<ContentProviderOperation>();

        if (metadataId != null) {
            ContentValues file = new ContentValues();
            file.put(VideoStore.Video.VideoColumns.ARCHOS_MEDIA_SCRAPER_TYPE, expectedFileType);
            file.put(VideoStore.Video.VideoColumns.ARCHOS_MEDIA_SCRAPER_ID, expectedFileMetadataId);
            allOperations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(
                    VideoStore.Video.Media.EXTERNAL_CONTENT_URI, videoId)).withValues(file).withExpectedCount(1).build());
            if(createNew){allOperations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(ScraperStore.Episode.URI.ID,metadataId)).withExpectedCount(0).build());}
            else{
            ContentValues episode = new ContentValues();
            episode.put(ScraperStore.Episode.VIDEO_ID, videoId);
            episode.put(ScraperStore.Episode.SHOW, expectedShowId);
            episode.put(ScraperStore.Episode.ONLINE_ID, expectedEpisodeProvider);
            allOperations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(
                    ScraperStore.Episode.URI.ID, metadataId)).withValues(episode).withExpectedCount(1).build());
            ContentValues show = new ContentValues();
            show.put(ScraperStore.Show.ONLINE_ID, expectedShowProvider);
            if (expectedShowPin == null) show.putNull(VideoStore.Video.VideoColumns.NOVA_PINNED);
            else show.put(VideoStore.Video.VideoColumns.NOVA_PINNED, expectedShowPin);
            allOperations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(
                    ScraperStore.Show.URI.ID, expectedShowId)).withValues(show).withExpectedCount(1).build());
            }
            if (targetShowId != null) {
                ContentValues target = new ContentValues();target.put(ScraperStore.Show.ONLINE_ID, mShowTags.getOnlineId());
                if (targetShowPin == null) target.putNull(VideoStore.Video.VideoColumns.NOVA_PINNED);
                else target.put(VideoStore.Video.VideoColumns.NOVA_PINNED, targetShowPin);
                allOperations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(
                        ScraperStore.Show.URI.ID, targetShowId)).withValues(target).withExpectedCount(1).build());
            }
        }
        final int primaryOperation = allOperations.size();
        cop = ContentProviderOperation.newInsert(metadataId == null ? ScraperStore.Episode.URI.BASE : ScraperStore.Episode.URI.RESTORE_OWNED);
        cop.withValues(values);
        allOperations.add(cop.build());

        // then directors etc
        for(String director: mDirectors) {
            cop = ContentProviderOperation.newInsert(ScraperStore.Director.URI.EPISODE);
            cop.withValue(ScraperStore.Episode.Director.NAME, director);
            cop.withValueBackReference(ScraperStore.Episode.Director.EPISODE, primaryOperation);
            allOperations.add(cop.build());
        }

        // then writers etc
        for(String writer: mWriters) {
            cop = ContentProviderOperation.newInsert(ScraperStore.Writer.URI.EPISODE);
            cop.withValue(ScraperStore.Episode.Writer.NAME, writer);
            cop.withValueBackReference(ScraperStore.Episode.Writer.EPISODE, primaryOperation);
            allOperations.add(cop.build());
        }

        for(String actorName: mActors.keySet()) {
            cop = ContentProviderOperation.newInsert(ScraperStore.Actor.URI.EPISODE);
            cop.withValue(ScraperStore.Episode.Actor.NAME, actorName);
            cop.withValueBackReference(ScraperStore.Episode.Actor.EPISODE, primaryOperation);
            cop.withValue(ScraperStore.Episode.Actor.ROLE, mActors.get(actorName));
            allOperations.add(cop.build());
        }

        // update runtime in video db, it's not part of the scraper db part
        if (metadataId == null && mRuntimeMs > 0) {
            allOperations.add(
                    ContentProviderOperation.newUpdate(VideoStore.Video.Media.EXTERNAL_CONTENT_URI)
                    .withSelection(
                            BaseColumns._ID + "=? AND IFNULL(" + VideoStore.Video.VideoColumns.DURATION + ", 0) <= 0",
                            new String[] { String.valueOf(videoId) }
                            )
                    .withValue(VideoStore.Video.VideoColumns.DURATION, Long.valueOf(mRuntimeMs))
                    .build()
                    );
        }

        return new OwnedCanonicalBatch(allOperations, primaryOperation);
    }

    public void addSaveOperation(ArrayList<ContentProviderOperation> list, Map<String, Long> poster2IdMap) {
        if (list == null) return;

        // create ContentValues for this episode
        ContentValues values = new ContentValues();
        values.put(ScraperStore.Episode.VIDEO_ID, Long.valueOf(mVideoId));
        values.put(ScraperStore.Episode.NAME, mTitle);
        if(mAired != null) {
            values.put(ScraperStore.Episode.AIRED, Long.valueOf(mAired.getTime()));
        }
        values.put(ScraperStore.Episode.RATING, Float.valueOf(mRating));
        values.put(ScraperStore.Episode.PLOT, mPlot);
        values.put(ScraperStore.Episode.SEASON, Integer.valueOf(mSeason));
        values.put(ScraperStore.Episode.NUMBER, Integer.valueOf(mEpisode));
        values.put(ScraperStore.Episode.SHOW, Long.valueOf(mShowId));
        values.put(ScraperStore.Episode.IMDB_ID, mImdbId);
        values.put(ScraperStore.Episode.ONLINE_ID, Long.valueOf(mOnlineId));

        values.put(ScraperStore.Episode.ACTORS_FORMATTED, getActorsFormatted());
        values.put(ScraperStore.Episode.DIRECTORS_FORMATTED, getDirectorsFormatted());
        values.put(ScraperStore.Episode.WRITERS_FORMATTED, getWritersFormatted());

        ScraperImage pic = getEpisodePicture();
        if(pic!=null && pic.getLargeFile()!=null)
            values.put(ScraperStore.Episode.PICTURE, pic.getLargeFile());
        
        File cover = getCover();
        String coverPath = (cover != null) ? cover.getPath() : null;
        if (coverPath != null && !coverPath.isEmpty())
            values.put(ScraperStore.Episode.COVER, coverPath);

        // need to find the poster id in the database
        ScraperImage poster = getDefaultPoster();

        if (poster != null) {
            Long posterId = poster2IdMap.get(poster.getLargeFile());
            values.put(ScraperStore.Episode.POSTER_ID, posterId);
        }

        // build list of operations
        Builder cop = null;

        int firstIndex = list.size();
        // first insert the episode base info - item 0 for backreferences
        cop = ContentProviderOperation.newInsert(ScraperStore.Episode.URI.BASE);
        cop.withValues(values);
        list.add(cop.build());

        // then directors etc
        for(String director: mDirectors) {
            cop = ContentProviderOperation.newInsert(ScraperStore.Director.URI.EPISODE);
            cop.withValue(ScraperStore.Episode.Director.NAME, director);
            cop.withValueBackReference(ScraperStore.Episode.Director.EPISODE, firstIndex);
            list.add(cop.build());
        }

        // then writers etc
        for(String writer: mWriters) {
            cop = ContentProviderOperation.newInsert(ScraperStore.Writer.URI.EPISODE);
            cop.withValue(ScraperStore.Episode.Writer.NAME, writer);
            cop.withValueBackReference(ScraperStore.Episode.Writer.EPISODE, firstIndex);
            list.add(cop.build());
        }

        for(String actorName: mActors.keySet()) {
            cop = ContentProviderOperation.newInsert(ScraperStore.Actor.URI.EPISODE);
            cop.withValue(ScraperStore.Episode.Actor.NAME, actorName);
            cop.withValueBackReference(ScraperStore.Episode.Actor.EPISODE, firstIndex);
            cop.withValue(ScraperStore.Episode.Actor.ROLE, mActors.get(actorName));
            list.add(cop.build());
        }
    }

    public void setAired(Date aired) { mAired = aired; }
    public void setAired(long aired) { mAired = new Date(aired); }
    public void setEpisode(int ep) { mEpisode = ep; }
    public void setSeason(int season) { mSeason = season; }
    public void setShowId(long show) { mShowId = show; }
    public void setShowTags(ShowTags show) { mShowTags = show; }
    /** Does NOT set the title in ShowTags, just locally */
    public void setShowTitle(String title) { mShowTitle = title; }

    @Override
    public String toString() {
        return super.toString() + " / SEASON=" + mSeason + " / EPISODE=" + mEpisode + " / AIRED=" +
            mAired + " / SHOW ID=" + mShowId + " / SHOW TAGS=" + mShowTags;
    }

    @SuppressWarnings("deprecation") // readParcelable: API 33+ branch uses typed form; else branch suppressed
    public void readFromParcel(Parcel in) {
        if (Build.VERSION.SDK_INT >= 33) {
            mShowTags = in.readParcelable(ShowTags.class.getClassLoader(), ShowTags.class);
        } else {
            mShowTags = in.readParcelable(ShowTags.class.getClassLoader());
        }
        mShowId = in.readLong();
        mSeason = in.readInt();
        mEpisode = in.readInt();
        mAired = readDate(in.readLong());
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        super.writeToParcel(out, flags);
        out.writeParcelable(mShowTags, flags);
        out.writeLong(mShowId);
        out.writeInt(mSeason);
        out.writeInt(mEpisode);
        out.writeLong(nonNull(mAired));
    }

    public void setAired(String string) {
        if (TextUtils.isEmpty(string)) {
            mAired = DEFAULT_DATE;
            return;
        }
        try {
            mAired = sDateFormatter.parse(string);
        } catch (ParseException e) {
            log.error("Illegal Date format [{}]", string);
            mAired = DEFAULT_DATE;
        }
    }

    @Override
    public File downloadGetDefaultBackdropFile(Context context) {
        if (mShowTags != null)
            return mShowTags.downloadGetDefaultBackdropFile(context);
        return null;
    }

    @Override
    public void downloadPoster(Context context) {
        // downloads the episode cover
        super.downloadPoster(context);
        // also download the showtags cover
        if (mShowTags != null) {
            mShowTags.downloadPoster(context);
        } else log.warn("downloadPoster: showTags is null for {}", mShowTitle);
    }

    @Override
    public final void downloadBackdrop(Context context) {
        // downloads the episode backdrop
        // (which does not exist but maybe in future)
        super.downloadBackdrop(context);
        // also download the showtags backdrop
        if (mShowTags != null)
            mShowTags.downloadBackdrop(context);
    }

    @Override
    public void setCover(File file) {
        if (file == null) return;
        if (getPosters() == null) {
            setPosters(ScraperImage.fromExistingCover(file.getPath(), Type.EPISODE_POSTER).asList());
        }
    }

    @Override
    public void setBackdrop(File file) {
        if (file == null) return;
        if (mShowTags != null) {
            mShowTags.setBackdrop(file);
        } else if (getBackdrops() == null || getBackdrops().isEmpty()) {
            setBackdrops(ScraperImage.fromExistingCover(file.getPath(), Type.SHOW_BACKDROP).asList());
        }
    }

    @Override
    public File getCover() {
        File cover = super.getCover();
        if (cover != null && cover.exists())
            return cover;

        // fallback to show cover
        if (mShowTags != null) {
            cover  = mShowTags.getCover();
            if (cover != null && cover.exists()) {
                return cover;
            }
        }
        return null;
    }

    @Override
    public File getBackdrop() {
        // backdrops are per show
        if (mShowTags != null) {
            File backdrop = mShowTags.getBackdrop();
            if (backdrop != null && backdrop.exists()) {
                return backdrop;
            }
        }
        return null;
    }

    @Override
    public List<ScraperImage> getAllPostersInDb(Context context) {
        if (mShowTags != null)
            return mShowTags.getAllPostersInDb(context, mSeason, false);
        return null;
    }

    @Override
    public List<ScraperTrailer> getAllTrailersInDb(Context context) {
        return new ArrayList<>();
    }

    @Override
    public List<ScraperImage> getAllBackdropsInDb(Context context) {
        if (mShowTags != null)
            return mShowTags.getAllBackdropsInDb(context);
        return null;
    }

    /** Add this (local) image as the default season poster */
    public void addDefaultPoster(Context context, Uri localImage, String showTitle) {
        ScraperImage image = new ScraperImage(ScraperImage.Type.EPISODE_POSTER, showTitle);
        String imageUrl = localImage.toString();
        image.setSeason(mSeason);
        image.setLargeUrl(imageUrl);
        image.setThumbUrl(imageUrl);
        image.generateFileNames(context);
        addDefaultPoster(image);
    }

    public ScraperImage getEpisodePicture() {
        return mEpisodePicture;
    }

    public void setEpisodePicture(String string, Context ct, boolean isPoster) {
        if (log.isDebugEnabled()) log.debug("setEpisodePicture: {} isPoster={}", string, isPoster);
        ScraperImage image;
        if (isPoster)
            image = new ScraperImage(Type.EPISODE_POSTER, "");
        else
            image = new ScraperImage(Type.EPISODE_PICTURE, "");
        String baseLargeUrl, baseThumbUrl;
        if (! isPoster) {
            baseLargeUrl = ScraperImage.TMSL;
            baseThumbUrl = ScraperImage.TMST;
        } else { // when this is a poster it is the full url already
            baseLargeUrl = "";
            baseThumbUrl = "";
        }
        image.setLargeUrl(baseLargeUrl + string);
        image.setThumbUrl(baseThumbUrl + string);
        image.setLanguage("en");
        image.setSeason(-1);
        image.generateFileNames(ct);
        mEpisodePicture = image;
    }

    public void downloadPicture(Context mContext) {
        if(mEpisodePicture!=null)
            mEpisodePicture.download(mContext);
    }
}
