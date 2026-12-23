package org.telegram.messenger;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicLong;

/** A bounded download through the account's existing MTProto transport. All state is owned by the UI thread. */
public final class TelegramSpeedProbe {

    private static final int SAMPLE_BYTES = 128 * 1024;
    private static final int BURST_SOURCES = 3;
    private static final int MIN_SAMPLE_BYTES = 16 * 1024;
    private static final long REQUEST_TIMEOUT_MS = 8_000;
    private static final long AUTO_INTERVAL_MS = 3 * 60_000;
    private static final long RECOVERY_INTERVAL_MS = 35_000;
    private static final long MIN_AUTO_INTERVAL_MS = 25_000;

    public enum Status { IDLE, RUNNING, READY, WAITING_FOR_TELEGRAM, SENDING_TEXT, NO_SAMPLE, UNAVAILABLE, TIMED_OUT }

    public record Result(Status status, long kbps) {}

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashSet<Long> undersizedPhotos = new HashSet<>();
    private Result result = new Result(Status.IDLE, 0);
    private Run active;
    private int generation = -1;
    private int account = -1;
    private boolean wasForeground;
    private long nextAutomaticAt;
    private long lastStartedAt = -MIN_AUTO_INTERVAL_MS;

    public Result getResult() {
        return result;
    }

    void scheduleConfirmation(long now) {
        nextAutomaticAt = Math.min(nextAutomaticAt, now + MIN_AUTO_INTERVAL_MS);
    }

    public void startManual() {
        NetworkProfiler profiler = NetworkProfiler.getInstance();
        updateRoute(profiler);
        if (active != null && active.automatic) {
            cancel(Status.IDLE);
        }
        if (active == null) {
            start(false, profiler.isConnected(), SystemClock.elapsedRealtime());
        }
    }

    void update(NetworkProfiler profiler, boolean automatic) {
        updateRoute(profiler);
        boolean foreground = !ApplicationLoader.mainInterfacePaused && ApplicationLoader.isScreenOn;
        Status block = foreground && (automatic || active != null) ? probeBlock(profiler.isConnected(), automatic) : null;
        if (active != null && (!foreground || block != null || (active.automatic && !automatic))) {
            cancel(!active.automatic && foreground && block != null ? block : Status.IDLE);
            nextAutomaticAt = 0;
        }
        if (foreground && !wasForeground) {
            nextAutomaticAt = Math.min(nextAutomaticAt, lastStartedAt + AUTO_INTERVAL_MS);
        }
        wasForeground = foreground;
        long now = SystemClock.elapsedRealtime();
        if (automatic && TrafficPolicy.getInstance().needsRecoveryProbe()) {
            nextAutomaticAt = Math.min(nextAutomaticAt, lastStartedAt + RECOVERY_INTERVAL_MS);
        }
        if (automatic && foreground && block == null && active == null && now >= nextAutomaticAt
                && now - lastStartedAt >= MIN_AUTO_INTERVAL_MS) {
            start(true, profiler.isConnected(), now);
        }
    }

    private void updateRoute(NetworkProfiler profiler) {
        int currentGeneration = profiler.getObservations().generation();
        int currentAccount = UserConfig.selectedAccount;
        if (currentAccount != account) {
            undersizedPhotos.clear();
        }
        if (currentGeneration != generation || currentAccount != account) {
            cancel(Status.IDLE);
            result = new Result(Status.IDLE, 0);
            generation = currentGeneration;
            account = currentAccount;
            nextAutomaticAt = 0;
        }
    }

    private void start(boolean automatic, boolean connected, long now) {
        nextAutomaticAt = now + AUTO_INTERVAL_MS;
        Status block = probeBlock(connected, automatic);
        if (block != null) {
            nextAutomaticAt = now + MIN_AUTO_INTERVAL_MS;
            if (!automatic) {
                result = new Result(block, 0);
            }
            return;
        }
        ArrayList<Source> sources = findSources(BURST_SOURCES);
        if (sources.isEmpty()) {
            nextAutomaticAt = now + MIN_AUTO_INTERVAL_MS;
            if (!automatic) {
                result = new Result(Status.NO_SAMPLE, 0);
            }
            return;
        }
        lastStartedAt = now;
        result = new Result(Status.RUNNING, 0);
        active = new Run(ConnectionsManager.getInstance(account), sources, automatic, !automatic);
        request(active);
    }

    private Status probeBlock(boolean connected, boolean automatic) {
        if (!connected || !UserConfig.getInstance(account).isClientActivated()) {
            return Status.WAITING_FOR_TELEGRAM;
        }
        if (SendMessagesHelper.getInstance(account).hasPendingTextMessages()) {
            return Status.SENDING_TEXT;
        }
        if (automatic && TrafficPolicy.getInstance().isAutomaticProbeSuppressed()) {
            return Status.IDLE;
        }
        int state = ConnectionsManager.getInstance(account).getConnectionState();
        return state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating
                ? null : Status.WAITING_FOR_TELEGRAM;
    }

    private ArrayList<Source> findSources(int maxCount) {
        ArrayList<Source> list = new ArrayList<>(maxCount);
        HashSet<Long> seen = new HashSet<>();
        int targetDcId = 0;

        TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        if (user != null && user.photo != null && user.photo.photo_big != null && user.photo.photo_id != 0
                && !undersizedPhotos.contains(user.photo.photo_id)) {
            int dcId = user.photo.dc_id != 0 ? user.photo.dc_id : user.photo.photo_big.dc_id;
            if (dcId > 0) {
                targetDcId = dcId;
                seen.add(user.photo.photo_id);
                list.add(new Source(new TLRPC.TL_inputPeerSelf(), user.photo.photo_id, dcId));
            }
        }
        MessagesController controller = MessagesController.getInstance(account);
        ArrayList<TLRPC.Dialog> dialogs = controller.getAllDialogs();
        for (int i = 0, limit = Math.min(dialogs.size(), 24); i < limit && list.size() < maxCount; i++) {
            long dialogId = dialogs.get(i).id;
            if (dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
                continue;
            }
            ImageLocation photo = ImageLocation.getForUserOrChat(account, controller.getUserOrChat(dialogId), ImageLocation.TYPE_BIG);
            if (photo != null && photo.photoPeer != null && photo.photoId != 0 && photo.dc_id > 0
                    && !undersizedPhotos.contains(photo.photoId) && !seen.contains(photo.photoId)) {
                if (targetDcId == 0) {
                    targetDcId = photo.dc_id;
                }
                if (photo.dc_id == targetDcId) {
                    seen.add(photo.photoId);
                    list.add(new Source(photo.photoPeer, photo.photoId, photo.dc_id));
                }
            }
        }
        return list;
    }

    private void request(Run run) {
        long startedAt = SystemClock.elapsedRealtime();
        AtomicLong firstSentAt = new AtomicLong(-1);
        run.startedAt = startedAt;
        run.firstSentAt = firstSentAt;
        run.remaining = run.sources.size();
        run.timeout = () -> {
            if (active == run) {
                cancelTokens(run);
                finish(run, Status.TIMED_OUT, 0);
            }
        };
        for (int i = 0; i < run.sources.size(); i++) {
            Source source = run.sources.get(i);
            TLRPC.TL_inputPeerPhotoFileLocation location = new TLRPC.TL_inputPeerPhotoFileLocation();
            location.peer = source.peer();
            location.photo_id = source.photoId();
            location.big = true;
            TLRPC.TL_upload_getFile request = new TLRPC.TL_upload_getFile();
            request.location = location;
            request.limit = SAMPLE_BYTES;
            run.tokens[i] = run.manager.sendRequest(request, (response, error) -> {
                long completedAt = SystemClock.elapsedRealtime();
                int bytes = response instanceof TLRPC.TL_upload_file file && file.bytes != null ? file.bytes.limit() : -1;
                handler.post(() -> onPartResponse(run, source, bytes, completedAt));
            }, null, () -> firstSentAt.compareAndSet(-1, SystemClock.elapsedRealtime()),
                    ConnectionsManager.RequestFlagFailOnServerErrors | ConnectionsManager.RequestFlagDoNotWaitFloodWait,
                    source.dcId(), ConnectionsManager.ConnectionTypeDownload, true);
        }
        handler.postDelayed(run.timeout, REQUEST_TIMEOUT_MS);
    }

    private void onPartResponse(Run run, Source source, int bytes, long completedAt) {
        if (active != run) {
            return;
        }
        if (bytes > 0 && bytes <= SAMPLE_BYTES) {
            run.totalBytes += bytes;
            run.succeeded++;
            if (bytes < MIN_SAMPLE_BYTES) {
                markUndersized(source.photoId());
            }
        }
        if (completedAt > run.lastCompletedAt) {
            run.lastCompletedAt = completedAt;
        }
        run.remaining--;
        if (run.remaining > 0) {
            return;
        }
        long begin = run.firstSentAt.get();
        long elapsed = run.lastCompletedAt - (begin >= 0 ? begin : run.startedAt);
        onResponse(run, run.succeeded > 0 ? run.totalBytes : -1, elapsed);
    }

    private void markUndersized(long photoId) {
        if (undersizedPhotos.size() >= 32) {
            undersizedPhotos.clear();
        }
        undersizedPhotos.add(photoId);
    }

    private void onResponse(Run run, int bytes, long elapsed) {
        if (active != run) {
            return;
        }
        handler.removeCallbacks(run.timeout);
        NetworkProfiler profiler = NetworkProfiler.getInstance();
        Status block = probeBlock(profiler.isConnected(), run.automatic);
        if (generation != profiler.getObservations().generation() || account != UserConfig.selectedAccount) {
            finish(run, Status.IDLE, 0);
        } else if (block != null) {
            finish(run, run.automatic ? Status.IDLE : block, 0);
        } else if (bytes < 0 || bytes > SAMPLE_BYTES * BURST_SOURCES || elapsed <= 0) {
            finish(run, Status.UNAVAILABLE, 0);
        } else if (bytes >= MIN_SAMPLE_BYTES) {
            long kbps = Math.max(1, Math.round(profiler.estimateThroughputKbps(bytes, elapsed)));
            TrafficPolicy.getInstance().logDiagnostic("telegram-file count=" + run.succeeded + " bytes=" + bytes + " elapsed_ms=" + elapsed);
            finish(run, Status.READY, kbps);
        } else {
            nextAutomaticAt = lastStartedAt + MIN_AUTO_INTERVAL_MS;
            ArrayList<Source> alternate = run.allowAlternateSource ? findSources(BURST_SOURCES) : new ArrayList<>();
            if (!alternate.isEmpty()) {
                // Manual tests can try one more batch. Automatic tests keep a single-batch budget.
                active = new Run(run.manager, alternate, false, false);
                request(active);
            } else {
                finish(run, Status.NO_SAMPLE, 0);
            }
        }
    }

    private void cancelTokens(Run run) {
        for (int token : run.tokens) {
            if (token != 0) {
                run.manager.cancelRequest(token, true);
            }
        }
    }

    private void cancel(Status status) {
        if (active != null) {
            Run run = active;
            cancelTokens(run);
            finish(run, status, 0);
        }
    }

    private void finish(Run run, Status status, long kbps) {
        handler.removeCallbacks(run.timeout);
        active = null;
        result = new Result(status, kbps);
    }

    private record Source(TLRPC.InputPeer peer, long photoId, int dcId) {}

    private static final class Run {
        final ConnectionsManager manager;
        final ArrayList<Source> sources;
        final int[] tokens;
        final boolean automatic;
        final boolean allowAlternateSource;
        long startedAt;
        AtomicLong firstSentAt;
        int remaining;
        int succeeded;
        int totalBytes;
        long lastCompletedAt;
        Runnable timeout;

        Run(ConnectionsManager manager, ArrayList<Source> sources, boolean automatic, boolean allowAlternateSource) {
            this.manager = manager;
            this.sources = sources;
            this.tokens = new int[sources.size()];
            this.automatic = automatic;
            this.allowAlternateSource = allowAlternateSource;
        }
    }
}
