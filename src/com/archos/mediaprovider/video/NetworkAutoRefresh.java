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

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;
import androidx.preference.PreferenceManager;

import com.archos.environment.ArchosUtils;
import com.archos.filecorelibrary.FileUtils;
import com.archos.filecorelibrary.ftp.Session;
import com.archos.filecorelibrary.sftp.SFTPSession;
import com.archos.mediacenter.filecoreextension.upnp2.UpnpServiceManager;
import com.archos.mediacenter.utils.ShortcutDbAdapter;
import com.archos.mediaprovider.ArchosMediaIntent;
import com.archos.mediaprovider.video.VideoStore;
import com.archos.mediaprovider.video.VideoStore.MediaColumns;
import com.archos.mediascraper.AutoScrapeService;
import com.archos.environment.NetworkState;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Created by alexandre on 26/06/15.
 */
public class NetworkAutoRefresh extends BroadcastReceiver implements DefaultLifecycleObserver
{

    private static final Logger log = LoggerFactory.getLogger(NetworkAutoRefresh.class);

    private static volatile boolean isForeground = true;
    // Prevents two background threads from executing doRescan() concurrently.
    // Note: cleared as soon as delayed scan broadcasts are queued, not when the scans complete,
    // so it does not protect against overlapping scan batches — that is pre-existing behaviour.
    private static final AtomicBoolean sRescanInProgress = new AtomicBoolean(false);
    private static final String REQUEST_SOURCE = "supernova_scan_single_source";
    private static final String REQUEST_GENERATION = "supernova_scan_request_generation";
    private static final java.util.concurrent.ExecutorService PREPARATION =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "NetworkScanPreparation");
            thread.setDaemon(true);
            return thread;
        });
    private static Application mApplication;

    public static final String ACTION_RESCAN_INDEXED_FOLDERS = "com.archos.mediaprovider.video.NetworkAutoRefresh";
    public static final String ACTION_FORCE_RESCAN_INDEXED_FOLDERS =
        "com.archos.mediaprovider.video.NetworkAutoRefresh_force";

    private static final String AUTO_RESCAN_ON_APP_RESTART = "auto_rescan_on_app_restart";

    public static final String AUTO_RESCAN_STARTING_TIME_PREF = "auto_rescan_starting_time";
    public static final String AUTO_RESCAN_PERIOD = "auto_rescan_period";
    public static final String AUTO_RESCAN_LAST_SCAN = "auto_rescan_last_scan";
    public static final String AUTO_RESCAN_ERROR = "auto_rescan_error";
    /** P96: a forced rescan the app asked for by itself (start, return, timer), held back by ScanRest. */
    public static final String EXTRA_AUTOMATIC = "supernova_automatic";
    public static final int AUTO_RESCAN_ERROR_UNABLE_TO_REACH_HOST = -1;
    public static final int AUTO_RESCAN_ERROR_NO_WIFI = -2;

    @Override public void onReceive(Context context, Intent intent)
    {

        if (intent.getAction().equals(Intent.ACTION_BOOT_COMPLETED))
        {
            //reset alarm on boot
            int startingTime =
                PreferenceManager.getDefaultSharedPreferences(context).getInt(AUTO_RESCAN_STARTING_TIME_PREF, 0);
            int periode = PreferenceManager.getDefaultSharedPreferences(context).getInt(AUTO_RESCAN_PERIOD,
                                                                                        ScanSchedulePolicy.HOUR_MS);
            if (startingTime != -1 && periode > 0)
            {
                NetworkScannerUtil.scheduleNewRescan(context, startingTime, periode, false);
            }
            //start rescan if lastscan + period < current time (when has booted after scheduled time)
        }
        else if (intent.getAction().equals(ACTION_RESCAN_INDEXED_FOLDERS) ||
                 intent.getAction().equals(ACTION_FORCE_RESCAN_INDEXED_FOLDERS))
        {
            // goAsync keeps the BroadcastReceiver context alive until finish() is called,
            // allowing the DB queries inside handleRescan to run on a background thread.
            final PendingResult pendingResult = goAsync();
            final Intent request = new Intent(intent);
            if (!request.hasExtra(REQUEST_GENERATION))
                request.putExtra(REQUEST_GENERATION, NetworkScanLedger.generation());
            PREPARATION.execute(() -> {
                try
                {
                    handleRescan(context, request);
                }
                finally
                {
                    pendingResult.finish();
                }
            });
        }
    }

    private void handleRescan(Context context, Intent intent)
    {
        if (!sRescanInProgress.compareAndSet(false, true))
        {
            if (log.isDebugEnabled())
                log.debug("handleRescan: rescan already in progress, skipping duplicate intent");
            return;
        }
        try
        {
            // P96 (0.158.20): one scanner: the app and the scanner process never both start a scan.
            if (!ScanRest.alone(context, () -> doRescan(context, intent)))
            {
                if (log.isDebugEnabled())
                    log.debug("handleRescan: another process is starting a scan, skipping");
            }
        }
        finally
        {
            sRescanInProgress.set(false);
        }
    }

    private void doRescan(Context context, Intent intent)
    {
        long requestGeneration = intent.getLongExtra(REQUEST_GENERATION, NetworkScanLedger.generation());
        SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(context);
        /*
            do not scan if auto scan and already scan lately (for example on restart of device) or if already scanning
         */
        if (((pref.getInt(AUTO_RESCAN_PERIOD, ScanSchedulePolicy.HOUR_MS) <= 0) &&
             !intent.getAction().equals(ACTION_FORCE_RESCAN_INDEXED_FOLDERS)) ||
            com.archos.mediaprovider.video.NetworkScannerServiceVideo.isScannerAlive()
            // A batch may be counted but not yet "alive" during the initial delayed-broadcast
            // window; skip so an overlapping refresh cannot reset a valid active batch.
            || AutoScrapeService.getNetworkScanCount() > 0)
        {
            SimpleDateFormat sdf = new SimpleDateFormat("MM/dd/yyyy HH:mm:ss.SSS");
            Date dt = new Date();
            String S = sdf.format(dt);
            if (log.isDebugEnabled())
                log.debug("onReceive: skipping rescan : {} period = {} is scanning ? {}", S,
                          pref.getInt(AUTO_RESCAN_PERIOD, ScanSchedulePolicy.HOUR_MS),
                          String.valueOf(com.archos.mediaprovider.video.NetworkScannerReceiver.isScannerWorking()));
            return;
        }
        // P96 (0.158.20): an automatic scan rests six hours after the last scan started, and never runs while a
        // video plays; Scan library and Scan one source always scan.
        boolean automatic = !ACTION_FORCE_RESCAN_INDEXED_FOLDERS.equals(intent.getAction())
            || intent.getBooleanExtra(EXTRA_AUTOMATIC, false);
        if (automatic && ScanRest.holdsAutomatic(context))
        {
            if (log.isDebugEnabled())
                log.debug("doRescan: resting (scanned lately, or a video is playing)");
            return;
        }
        // Scans only run while the app is open (VideoStoreImportReceiver refuses them otherwise). Registering sources
        // here and having each refused was recorded as a failed scan every time the background timer fired.
        if (!ProcessLifecycleOwner.get().getLifecycle().getCurrentState().isAtLeast(
                androidx.lifecycle.Lifecycle.State.STARTED))
        {
            if (log.isDebugEnabled())
                log.debug("onReceive: app is not open, leaving the rescan for the next launch");
            return;
        }
        ScanRest.started(context);
        if (log.isDebugEnabled())
            log.debug("onReceive: received rescan intent");
        // Use getRescanUris() which opens a local DatabaseHelper, copies results, and closes:
        // avoids touching the singleton ShortcutDbAdapter.VIDEO mDb from a background thread.
        List<Uri> toUpdate = traversalRoots(context, ShortcutDbAdapter.VIDEO.getRescanUris(context));
        String selected = intent.getStringExtra(REQUEST_SOURCE);
        if (selected != null)
            toUpdate = selectSource(toUpdate, Uri.parse(selected));
        for (Uri uri : toUpdate)
        {
            if (log.isDebugEnabled())
                log.debug("onReceive: add to scan list {}", uri);
        }
        if (NetworkState.isLocalNetworkConnectedOrVpnMobileEnabled(context) || NetworkState.isNetworkConnected(context))
        {
            PreferenceManager.getDefaultSharedPreferences(context)
                .edit()
                .putInt(AUTO_RESCAN_ERROR, 0)
                .commit(); //reset error
            // Resolve the eligible folders AND run their (potentially failing) protocol setup
            // up front, before the batch is started. This way the whole batch membership is
            // known and fully prepared before any member is registered, so a registered member
            // can never be left without a scheduled request (which would strand the batch).
            List<Uri> eligible = new ArrayList<>();
            for (Uri uri : toUpdate)
            {
                String protocol = uri.getScheme();
                boolean webdav = "webdav".equalsIgnoreCase(protocol) || "webdavs".equalsIgnoreCase(protocol) ||
                                 "dav".equalsIgnoreCase(protocol) || "davs".equalsIgnoreCase(protocol) ||
                                 "http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol);
                if (!NetworkState.isLocalNetworkConnectedOrVpnMobileEnabled(context) && !webdav)
                    continue;
                if (!webdav && !ACTION_FORCE_RESCAN_INDEXED_FOLDERS.equals(intent.getAction()) &&
                    shouldSkipScanForInactiveServer(context, uri))
                {
                    if (log.isDebugEnabled())
                        log.debug("onReceive: skip scan for inactive server {}", uri);
                    continue;
                }
                // Scanning rules (owner, 4 Dec): each connection's Look for videos; Scan library and Scan one source
                // always look.
                String ruleRoot = SupernovaLibraryPolicy.canonical(uri);
                if (automatic && selected == null && ruleRoot != null && !ScanRules.connectionDue(
                        PreferenceManager.getDefaultSharedPreferences(context), ruleRoot, System.currentTimeMillis()))
                {
                    continue;
                }
                try
                {
                    if ("upnp".equals(uri.getScheme()))
                    { //start upnp service
                        UpnpServiceManager.startServiceIfNeeded(context);
                    }
                    else if ("ftp".equalsIgnoreCase(uri.getScheme()) || "ftps".equals(uri.getScheme()))
                    {
                        Session.getInstance().removeFTPClient(uri);
                    }
                    else if ("sftp".equalsIgnoreCase(uri.getScheme()))
                    {
                        SFTPSession.getInstance().removeSession(uri);
                    }
                }
                catch (Exception e)
                {
                    log.warn("onReceive: skipping {} due to protocol setup failure", uri, e);
                    continue;
                }
                eligible.add(uri);
                if (ruleRoot != null)
                    ScanRules.scanned(context, ruleRoot, System.currentTimeMillis());
            }
            if (eligible.isEmpty())
            {
                if (log.isDebugEnabled())
                    log.debug("onReceive: no eligible folders to scan");
            }
            else
            {
                // Begin a new network scan batch with all members registered atomically;
                // every scan queued below carries this id so only these folders count toward
                // (and can complete) this batch. A sentinel id means a batch is already active
                // and this request was rejected, so nothing must be scheduled.
                final Context appContext = context.getApplicationContext();
                Handler handler = new Handler(Looper.getMainLooper());
                final java.util.List<NetworkScanLedger.Member> members =
                    NetworkScanLedger.register(appContext, eligible, requestGeneration);
                if (!members.isEmpty())
                {
                    int scanCount = 0;
                    for (NetworkScanLedger.Member member : members)
                    {
                        final long delayMs = 100L + (scanCount * 2000L);
                        try
                        {
                            boolean scheduled = handler.postDelayed(() -> {
                                if (!NetworkScanLedger.pending(member))
                                    return;
                                Intent refreshIntent =
                                    new Intent(ArchosMediaIntent.ACTION_VIDEO_SCANNER_SCAN_FILE, member.uri);
                                refreshIntent.putExtra(NetworkScannerServiceVideo.RECORD_ON_FAIL_PREFERENCE,
                                                       AUTO_RESCAN_ERROR);
                                refreshIntent.putExtra(NetworkScannerServiceVideo.RECORD_END_OF_SCAN_PREFERENCE,
                                                       AUTO_RESCAN_LAST_SCAN);
                                refreshIntent.putExtra(NetworkScannerServiceVideo.EXTRA_SCAN_BATCH_ID, member.batch);
                                refreshIntent.putExtra(NetworkScanLedger.EXTRA_MEMBER, member.id);
                                refreshIntent.setPackage(appContext.getPackageName());
                                try
                                {
                                    appContext.sendBroadcast(refreshIntent);
                                }
                                catch (RuntimeException failure)
                                {
                                    NetworkScanLedger.reject(member);
                                }
                            }, delayMs);
                            if (!scheduled)
                                NetworkScanLedger.reject(member);
                            else
                                scanCount++;
                        }
                        catch (RuntimeException failure)
                        {
                            NetworkScanLedger.reject(member);
                        }
                    }

                    // Do not start AutoScrapeService here: the scans were only just queued and
                    // have not run yet. Starting now scrapes against the not-yet-updated database
                    // and runs in parallel with scanning, which also defeats the full-disk
                    // suppression. NetworkScannerServiceVideo starts scraping once, when the last
                    // scan in the batch actually completes (and skips it if the batch failed).
                    if (log.isDebugEnabled())
                        log.debug("onReceive: queued {} scan(s); AutoScrapeService will start on batch completion",
                                  scanCount);
                }
            }
        }
        else
        {
            PreferenceManager.getDefaultSharedPreferences(context)
                .edit()
                .putInt(AUTO_RESCAN_ERROR, AUTO_RESCAN_ERROR_NO_WIFI)
                .commit(); //reset error
            NetworkScannerServiceVideo.notifyListeners();
        }
        if (log.isDebugEnabled())
            log.debug("onReceive: received rescan intent end");
    }

    private static boolean shouldSkipScanForInactiveServer(Context context, Uri uri)
    {
        if (uri == null)
        {
            return false;
        }
        if (!FileUtils.isNetworkShare(uri))
        {
            return false;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host == null || host.isEmpty())
        {
            return false;
        }
        int port = uri.getPort();
        StringBuilder whereBuilder = new StringBuilder();
        whereBuilder.append(MediaColumns.DATA).append(" LIKE '").append(scheme).append("://").append(host);
        if (port != -1)
        {
            whereBuilder.append(":").append(port);
        }
        whereBuilder.append("/%'");
        String selection = whereBuilder.toString();

        ContentResolver cr = context.getContentResolver();
        Cursor c = null;
        boolean hasRow = false;
        boolean active = false;
        try
        {
            c = cr.query(VideoStore.SmbServer.getContentUri(),
                         new String[] {"_id", VideoStore.SmbServer.SmbServerColumns.ACTIVE}, selection, null, null);
            if (c != null)
            {
                while (c.moveToNext())
                {
                    hasRow = true;
                    if (c.getInt(1) == 1)
                    {
                        active = true;
                        break;
                    }
                }
            }
        }
        catch (Exception e)
        {
            log.error("shouldSkipScanForInactiveServer: query failed for {}", uri, e);
            return false;
        }
        finally
        {
            if (c != null)
                c.close();
        }
        // If we have no row we cannot decide, so allow scan.
        return hasRow && !active;
    }

    public static void init(Application application)
    {
        mApplication = application;
        ProcessLifecycleOwner.get().getLifecycle().addObserver(new NetworkAutoRefresh());
    }

    static List<Uri> traversalRoots(Context context, List<Uri> roots)
    {
        List<Uri> result = new ArrayList<>();
        for (Uri root : roots)
        {
            if (!ProviderDiscoveryGate.excludes(context, root) && !SavedConnectionRemoval.pending(context, root))
                result.add(root);
        }
        return result;
    }

    public static void forceRescan(Context context)
    {
        forceRescan(context, false);
    }

    /** P96: {@code automatic} for a scan nobody pressed for; it rests as ScanRest says. */
    public static void forceRescan(Context context, boolean automatic)
    {
        if (!SupernovaLibraryPolicy.configured(context))
            return;
        Intent intent = new Intent(context, NetworkAutoRefresh.class);
        intent.setAction(ACTION_FORCE_RESCAN_INDEXED_FOLDERS);
        intent.putExtra(EXTRA_AUTOMATIC, automatic);
        intent.putExtra(REQUEST_GENERATION, NetworkScanLedger.generation());
        intent.setPackage(ArchosUtils.getGlobalContext().getPackageName());
        context.sendBroadcast(intent);
    }

    /** Main-thread safe: selects one registered network source without changing the saved source list. */
    public static void forceRescan(Context context, Uri source)
    {
        if (source == null || !SupernovaLibraryPolicy.configured(context))
            return;
        Intent request = new Intent(context, NetworkAutoRefresh.class)
            .setAction(ACTION_FORCE_RESCAN_INDEXED_FOLDERS)
            .setPackage(context.getPackageName())
            .putExtra(REQUEST_GENERATION, NetworkScanLedger.generation())
            .putExtra(REQUEST_SOURCE, source.toString());
        context.sendBroadcast(request);
    }

    static List<Uri> selectSource(List<Uri> registered, Uri selected)
    {
        String key = SupernovaLibraryPolicy.canonical(selected);
        List<Uri> result = new ArrayList<>();
        for (Uri root : registered)
        {
            if (SupernovaLibraryPolicy.canonical(root).equals(key))
                result.add(root);
        }
        return result;
    }

    public static int getLastError(Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context).getInt(AUTO_RESCAN_ERROR, 0);
    }
    public static boolean autoRescanAtStart(Context context)
    {
        return ScanSchedulePolicy.dueOnOpen(PreferenceManager.getDefaultSharedPreferences(context),
                                            System.currentTimeMillis());
    }
    public static void setAutoRescanAtStart(Context context, boolean autoRescanAtStart)
    {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(AUTO_RESCAN_ON_APP_RESTART, autoRescanAtStart)
            .apply();
    }

    public static int getRescanPeriod(Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context).getInt(AUTO_RESCAN_PERIOD,
                                                                             ScanSchedulePolicy.HOUR_MS);
    }

    @Override public void onStart(@NonNull LifecycleOwner owner)
    {
        if (log.isDebugEnabled())
            log.debug("onStop: lifecycle foreground");
        isForeground = true;
        // D10 (0.158.8): the timer only runs while the app is open (scans never run in the background), so it is
        // set again here, and a rescan that fell due while the app was away runs now instead.
        boolean due = NetworkScannerUtil.rescanDue(mApplication);
        NetworkScannerUtil.scheduleJob(mApplication);
        if (autoRescanAtStart(mApplication))
        {
            forceRescan(mApplication, true);
        }
        else if (due && SupernovaLibraryPolicy.configured(mApplication))
        {
            Intent intent = new Intent(mApplication, NetworkAutoRefresh.class);
            intent.setAction(ACTION_RESCAN_INDEXED_FOLDERS);
            intent.setPackage(mApplication.getPackageName());
            mApplication.sendBroadcast(intent);
        }
    }

    @Override public void onStop(@NonNull LifecycleOwner owner)
    {
        isForeground = false;
        if (log.isDebugEnabled())
            log.debug("onStop: lifecycle background");
        // D10 (0.158.8): no hourly wake-ups while the app is away; the app started on the hour 31 times in a week
        // only to find it could not scan.
        NetworkScannerUtil.pauseJob(mApplication);
    }
}
