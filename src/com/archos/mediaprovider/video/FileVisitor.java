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

package com.archos.mediaprovider.video;

import com.archos.filecorelibrary.MetaFile2;
import com.archos.filecorelibrary.RawLister;
import com.archos.filecorelibrary.AuthenticationException;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CancellationException;

public class FileVisitor
{

    private static final Logger log = LoggerFactory.getLogger(FileVisitor.class);

    public interface Listener
    {
        /** called when visiting started */
        void onStart(MetaFile2 root);
        /** called for every directory, return true if this directory should be visited */
        boolean onDirectory(MetaFile2 directory);
        /** called for every file */
        void onFile(MetaFile2 file);
        /** called for every directory with a list of children files, return true if this directory should be indexed */
        boolean onFilesList(List<MetaFile2> files);
        /** called for everyhing not file or directory */
        void onOtherType(MetaFile2 file);
        /** called when visiting finished */
        void onStop(MetaFile2 root);

        /** A skipped scope is incomplete unless the consumer explicitly protects its records. */
        default void onDirectorySkipped(MetaFile2 directory)
        {
            onListingError(directory, new IOException("Directory traversal incomplete"));
        }

        /** called when directory listing fails; default no-op */
        default void onListingError(MetaFile2 directory, Exception exception)
        {
            /* optional override */
        }
    }

    private FileVisitor()
    {
        /* empty */
    }

    public static void visit(MetaFile2 root, int recursionLimit, Listener listener)
    {
        if (listener != null)
        {
            listener.onStart(root);
            /*
                before starting to visit, we should check if a parent of this file is within a folder with a .nomedia
             */
            recurse(root, listener, recursionLimit);
            listener.onStop(root);
        }
    }

    /** An answer the lister cannot read is that folder's failure, never the whole scan's. */
    private static List<MetaFile2> list(RawLister lister)
        throws IOException, AuthenticationException, SftpException, JSchException
    {
        try
        {
            return lister.getFileList();
        }
        catch (CancellationException stopped)
        {
            throw stopped;
        }
        catch (RuntimeException unreadable)
        {
            throw new IOException("Unreadable listing", unreadable);
        }
    }

    private static void recurse(MetaFile2 file, Listener listener, int recursionLimit)
    {
        if (Thread.currentThread().isInterrupted())
        {
            listener.onListingError(file, new IOException("Scan interrupted"));
            return;
        }
        if (recursionLimit < 0)
        {
            listener.onListingError(file, new IOException("Scan depth limit"));
            return;
        }
        if (file != null)
        {
            if (file.isDirectory())
            {
                if (!listener.onDirectory(file))
                {
                    listener.onDirectorySkipped(file);
                }
                else if (recursionLimit > 0)
                {
                    try
                    {
                        RawLister lister = file.getRawListerInstance();
                        List<MetaFile2> files = list(lister);
                        if (log.isDebugEnabled())
                        {
                            log.debug("Directory listing for {} via {}: entries={}", file.getUri().getEncodedPath(),
                                      lister.getClass().getSimpleName(), files == null ? "null" : files.size());
                        }
                        if (files != null)
                        {
                            if (listener.onFilesList(files))
                                for (MetaFile2 subFile : files)
                                {
                                    recurse(subFile, listener, recursionLimit - 1);
                                }
                            else
                                listener.onDirectorySkipped(file);
                        }
                        else
                            listener.onListingError(file, new IOException("Incomplete listing"));
                    }
                    catch (IOException e)
                    {
                        if (log.isTraceEnabled())
                            log.error("recurse: IOException for {}", file.getName(), e);
                        else
                            log.error("recurse: IOException for {}", file.getName());
                        ScanFailure.record("directory_listing", e);
                        listener.onListingError(file, e);
                    }
                    catch (AuthenticationException e)
                    {
                        if (log.isTraceEnabled())
                            log.error("recurse: AuthenticationException for {}", file.getName(), e);
                        else
                            log.error("recurse: AuthenticationException for {}", file.getName());
                        ScanFailure.record("directory_listing", e);
                        listener.onListingError(file, e);
                    }
                    catch (SftpException e)
                    {
                        if (log.isTraceEnabled())
                            log.error("recurse: SftpException for {}", file.getName(), e);
                        else
                            log.error("recurse: SftpException for {}", file.getName());
                        ScanFailure.record("directory_listing", e);
                        listener.onListingError(file, e);
                    }
                    catch (JSchException e)
                    {
                        if (log.isTraceEnabled())
                            log.error("recurse: JSchException for {}", file.getName(), e);
                        else
                            log.error("recurse: JSchException for {}", file.getName());
                        ScanFailure.record("directory_listing", e);
                        listener.onListingError(file, e);
                    }
                }
                else
                    listener.onListingError(file, new IOException("Directory traversal incomplete"));
            }
            else if (file.isFile())
            {
                listener.onFile(file);
            }
            else
            {
                listener.onOtherType(file);
                listener.onListingError(file, new IOException("Unresolved entry"));
            }
        }
    }
}
