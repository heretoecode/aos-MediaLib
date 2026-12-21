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

package com.archos.medialib;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** Platform sync-frame extraction through the existing per-retriever FileCore/UPnP stream proxy. */
public class AndroidMediaMetadataRetriever implements IMediaMetadataRetriever
{
    private final MediaMetadataRetriever mRetriever = new MediaMetadataRetriever();
    private final Object sourceLock = new Object();
    private final Object proxyLock = new Object();
    private Proxy mFileProxy;
    private boolean released;

    private void ensureOpen()
    {
        synchronized (proxyLock)
        {
            if (released)
                throw new IllegalStateException("Retriever released");
        }
    }

    private void replaceProxy(Proxy replacement)
    {
        Proxy previous;
        boolean closed;
        synchronized (proxyLock)
        {
            closed = released;
            previous = mFileProxy;
            if (!closed)
                mFileProxy = replacement;
        }
        if (closed)
        {
            if (replacement != null)
                replacement.stop();
            throw new IllegalStateException("Retriever released while opening source");
        }
        if (previous != null && previous != replacement)
            previous.stop();
    }

    public MediaMetadata getMediaMetadata()
    {
        return null;
    }

    public int getType()
    {
        return IMediaMetadataRetriever.TYPE_ANDROID;
    }

    public void setDataSource(Context context, Uri uri)
    {
        synchronized (sourceLock)
        {
            ensureOpen();
            if (Proxy.needToStream(uri.getScheme()))
                replaceProxy(Proxy.setDataSource(uri, this, null));
            else
            {
                mRetriever.setDataSource(context, uri);
                replaceProxy(null);
            }
        }
    }

    public void setDataSource(String path)
    {
        setDataSource(path, null);
    }

    public void setDataSource(String uri, Map<String, String> headers)
    {
        synchronized (sourceLock)
        {
            ensureOpen();
            if (Proxy.needToStream(Uri.parse(uri).getScheme()))
                replaceProxy(Proxy.setDataSource(Uri.parse(uri), this, headers));
            else
            {
                setPlatformSource(uri, headers);
                replaceProxy(null);
            }
        }
    }

    /**
     * Android's URL form dereferences the headers map, and its path form is the only one that opens a plain file.
     * Callers (the streaming proxies, the path overload) pass no headers, which made every seek preview fail with
     * "Map.size() on a null object reference".
     */
    private void setPlatformSource(String uri, Map<String, String> headers)
    {
        if (headers != null)
        {
            mRetriever.setDataSource(uri, headers);
            return;
        }
        String scheme = Uri.parse(uri).getScheme();
        if (scheme == null || "file".equalsIgnoreCase(scheme))
        {
            mRetriever.setDataSource("file".equalsIgnoreCase(scheme) ? Uri.parse(uri).getPath() : uri);
            return;
        }
        mRetriever.setDataSource(uri, Collections.<String, String>emptyMap());
    }

    public void setDataSource(FileDescriptor descriptor, long offset, long length)
    {
        synchronized (sourceLock)
        {
            ensureOpen();
            mRetriever.setDataSource(descriptor, offset, length);
            replaceProxy(null);
        }
    }

    public void setDataSource(FileDescriptor descriptor)
    {
        synchronized (sourceLock)
        {
            ensureOpen();
            mRetriever.setDataSource(descriptor);
            replaceProxy(null);
        }
    }

    public String extractMetadata(int key)
    {
        ensureOpen();
        return mRetriever.extractMetadata(key);
    }

    public Bitmap getFrameAtTime(long timeUs, int option)
    {
        ensureOpen();
        return mRetriever.getFrameAtTime(timeUs, option);
    }

    public Bitmap getScaledSyncFrame(long timeUs, int width, int height)
    {
        ensureOpen();
        if (Build.VERSION.SDK_INT < 27)
            return getFrameAtTime(timeUs, OPTION_CLOSEST_SYNC);
        return mRetriever.getScaledFrameAtTime(timeUs, OPTION_CLOSEST_SYNC, width, height);
    }

    public Bitmap getFrameAtTime(long timeUs)
    {
        return getFrameAtTime(timeUs, OPTION_CLOSEST_SYNC);
    }

    public Bitmap getFrameAtTime()
    {
        return getFrameAtTime(-1, OPTION_CLOSEST_SYNC);
    }

    public byte[] getEmbeddedPicture()
    {
        ensureOpen();
        return mRetriever.getEmbeddedPicture();
    }

    public void release() throws IOException
    {
        Proxy proxy;
        synchronized (proxyLock)
        {
            if (released)
                return;
            released = true;
            proxy = mFileProxy;
            mFileProxy = null;
        }
        try
        {
            if (proxy != null)
                proxy.stop();
        }
        finally
        {
            mRetriever.release();
        }
    }
}
