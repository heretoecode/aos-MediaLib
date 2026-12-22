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

package com.archos.mediacenter.filecoreextension.upnp2;

import android.net.Uri;
import android.os.SystemClock;

import com.archos.filecorelibrary.FileUtils;
import com.archos.filecorelibrary.MetaFile2;
import com.archos.filecorelibrary.RawLister;
import com.archos.filecorelibrary.AuthenticationException;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpException;

import org.jupnp.model.action.ActionInvocation;
import org.jupnp.model.message.UpnpResponse;
import org.jupnp.model.meta.Device;
import org.jupnp.model.meta.Service;
import org.jupnp.model.types.UDAServiceId;
import org.jupnp.support.contentdirectory.callback.Browse;
import org.jupnp.support.model.BrowseFlag;
import org.jupnp.support.model.DIDLContent;
import org.jupnp.support.model.DIDLObject;
import org.jupnp.support.model.ProtocolInfo;
import org.jupnp.support.model.Res;
import org.jupnp.support.model.container.Container;
import org.jupnp.support.model.item.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Created by vapillon on 06/05/15.
 */
public class UpnpRawLister extends RawLister  {

    private static final Logger log = LoggerFactory.getLogger(UpnpRawLister.class);
    static final long ANSWER_TIMEOUT_MS = 30000;
    private final Object mLock;
    private boolean mAnswered;

    /**
     * The static part of our Upnp stuff
     */
    private UpnpServiceManager mUpnpServiceManager;


    /**
     * The Cling device to browser
     */
    final private Uri mUri;

    /**
     * The Cling device to browser
     */
    final private Device mDevice;

    /**
     * The container ID to browse, default is "0"
     */
    private String mContainerId = "0";


    private ArrayList<MetaFile2> mFiles;


    public UpnpRawLister(Uri uri) {
        super(uri);
        UpnpServiceManager.restartUpnpServiceIfWasStartedBefore();
        mUpnpServiceManager = UpnpServiceManager.getSingleton(null); //won't create, so we need to be sure it has already been created before
        mUri = uri;
        mLock = new Object();
        if (log.isDebugEnabled()) log.debug("UpnpRawLister() uri={} lastPath={}", mUri,  FileUtils.getName(mUri));
        // Get Device from its hash key that is in the Uri
        mDevice = mUpnpServiceManager.getDeviceByKey_blocking(Integer.parseInt(mUri.getHost()), 500); // NPE on subs listing

        // Container ID is encoded at the end of the Uri, need to decode it here
        String lastPathSegment = FileUtils.getName(mUri);
        if (lastPathSegment != null) {
            mContainerId = Uri.decode(lastPathSegment);
        }
    }

    //some device specific restrictions
    public boolean shouldIAddContainer(Container container, Device device, String parentID){

        if(device.getDetails().getManufacturerDetails().getManufacturer().equals("Plex, Inc.")){
            return !container.getId().startsWith(parentID+"_");
        }
        return true;
    }

    public void listFiles(final Device device, final String containerId) {
        synchronized (mLock) {
            mAnswered = false;
        }
        if (log.isDebugEnabled()) log.debug("listFiles {}  containerId={}", device, containerId);
        Service service = device.findService(new UDAServiceId("ContentDirectory"));
        int ready = mUpnpServiceManager.execute(new Browse(service, containerId, BrowseFlag.DIRECT_CHILDREN) {
            @Override
            public void failure(ActionInvocation arg0, UpnpResponse arg1, String arg2) {
                log.warn("failure on {} response {}, {}", arg0, arg1, arg2);
                answered();
            }
            @Override
            public void updateStatus(Status status) {}

            @Override
            public void received(ActionInvocation action, final DIDLContent content) {
                ArrayList<MetaFile2> files = new ArrayList<>();

                // Add all the directories
                for (Container container : content.getContainers()){
                    if(shouldIAddContainer(container, device, containerId)) {
                        String encodedId = null;
                        try {
                            encodedId = URLEncoder.encode(container.getId(), "UTF-8");
                        } catch (UnsupportedEncodingException e) {/* does not happen, UTF-8 always available... */}
                        files.add(new UpnpFile2(container.getTitle(), encodedId, mUri));
                    }
                }

                // All files matching the filter
                for (Item item : content.getItems()){
                    boolean match = true;
                    Res res = item.getFirstResource();
                    if (res == null) {
                        log.warn("received: item has no resource, skipping: {}", item.getTitle());
                        continue;
                    }
                    ProtocolInfo protocolInfo = res.getProtocolInfo();
                    String mimeType = (protocolInfo != null && protocolInfo.getContentFormatMimeType() != null)
                            ? protocolInfo.getContentFormatMimeType().toString() : null;
                    String path = res.getValue();
                    if (match){
                        Uri thumbUri = null;
                        DIDLObject.Property<URI> albumArtURI = item.getFirstProperty(DIDLObject.Property.UPNP.ALBUM_ART_URI.class);
                        if (albumArtURI!=null) {
                            thumbUri = Uri.parse(albumArtURI.getValue().toString());
                        }
                        files.add(new  UpnpFile2(item, mimeType, mUri, path, thumbUri));
                    }

                }
                mFiles = files;
                answered();
            }
        });
        if (ready == -1)
            answered();
    }

    private void answered() {
        synchronized (mLock) {
            mAnswered = true;
            mLock.notifyAll();
        }
    }

    /**
     * Waits for the server's answer. The answer can come before the wait starts, and a server that is switched off
     * half-way never answers at all: either used to leave the waiting thread stuck for good.
     */
    private void awaitAnswer() {
        final long deadline = SystemClock.elapsedRealtime() + ANSWER_TIMEOUT_MS;
        synchronized (mLock) {
            while (!mAnswered) {
                long left = deadline - SystemClock.elapsedRealtime();
                if (left <= 0) {
                    log.warn("getFileList: no answer from the media server after {} ms", ANSWER_TIMEOUT_MS);
                    return;
                }
                try {
                    mLock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    @Override
    public List<MetaFile2> getFileList() throws IOException, AuthenticationException, SftpException, JSchException {
        if(mDevice!=null) {
            listFiles(mDevice, mContainerId);
            awaitAnswer();
        }
        return mFiles;
    }
}
