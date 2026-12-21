// Copyright 2026 Supernova contributors
// Licensed under the Apache License, Version 2.0.
package com.archos.mediascraper;

import android.content.ContentProviderOperation;
import android.content.ContentUris;
import android.content.ContentValues;
import com.archos.mediaprovider.video.*;
import java.util.ArrayList;

/** Guarded identification operations. Retained metadata is inert while the receiving file is unidentified. */
public final class MatchRestoreOperations {
    public static OwnedCanonicalBatch prepareClear(long videoId,long kind,long metadataId,Long providerId) {
        if(videoId<=0||metadataId<=0||kind!=BaseTags.MOVIE&&kind!=BaseTags.TV_SHOW||providerId!=null&&providerId< -1||kind==BaseTags.MOVIE&&(providerId==null||providerId<=0))throw new IllegalArgumentException("Invalid receiving identification clear");
        ArrayList<ContentProviderOperation> operations=new ArrayList<>();ContentValues file=new ContentValues();file.put("ArchosMediaScraper_type",kind);file.put("ArchosMediaScraper_id",metadataId);
        operations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(VideoStore.Video.Media.EXTERNAL_CONTENT_URI,videoId)).withValues(file).withExpectedCount(1).build());
        ContentValues owner=new ContentValues();owner.put("video_id",videoId);String identity=kind==BaseTags.MOVIE?ScraperStore.Movie.ONLINE_ID:ScraperStore.Episode.ONLINE_ID;if(providerId==null)owner.putNull(identity);else owner.put(identity,providerId);
        operations.add(ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(kind==BaseTags.MOVIE?ScraperStore.Movie.URI.ID:ScraperStore.Episode.URI.ID,metadataId)).withValues(owner).withExpectedCount(1).build());
        ContentValues clear=new ContentValues();clear.put("video_id",videoId);clear.put("expected_type",kind);clear.put("expected_id",metadataId);if(providerId==null)clear.putNull("expected_provider");else clear.put("expected_provider",providerId);
        operations.add(ContentProviderOperation.newInsert(ScraperStore.RESTORE_CLEAR_MATCH).withValues(clear).build());return new OwnedCanonicalBatch(operations,2);
    }
    private MatchRestoreOperations(){}
}
