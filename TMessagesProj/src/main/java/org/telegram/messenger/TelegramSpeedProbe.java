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

    private static final int BASELINE_BYTES = 4 * 1024;
    private static final int SAMPLE_BYTES = 64 * 1024;
    private static final int MIN_SAMPLE_DIFFERENCE = 12 * 1024;
    private static final long REQUEST_TIMEOUT_MS = 8_000;
    private static final long AUTO_INTERVAL_MS = 3 * 60_000;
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
        if (active == null) {
            start(false, profiler.isConnected(), SystemClock.elapsedRealtime());
        }
    }

    void update(NetworkProfiler profiler, boolean automatic) {
        updateRoute(profiler);
        boolean foreground = !ApplicationLoader.mainInterfacePaused && ApplicationLoader.isScreenOn;
        Status block = foreground && (automatic || active != null) ? probeBlock(profiler.isConnected()) : null;
        if (active != null && (!foreground || block != null || (active.automatic && !automatic))) {
            cancel(!active.automatic && foreground && block != null ? block : Status.IDLE);
            nextAutomaticAt = 0;
        }
        if (foreground && !wasForeground) {
            nextAutomaticAt = 0;
        }
        wasForeground = foreground;
        long now = SystemClock.elapsedRealtime();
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
        Status block = probeBlock(connected);
        if (block != null) {
            nextAutomaticAt = now + MIN_AUTO_INTERVAL_MS;
            if (!automatic) {
                result = new Result(block, 0);
            }
            return;
        }
        Source source = findSource();
        if (source == null) {
            nextAutomaticAt = now + MIN_AUTO_INTERVAL_MS;
            if (!automatic) {
                result = new Result(Status.NO_SAMPLE, 0);
            }
            return;
        }
        lastStartedAt = now;
        result = new Result(Status.RUNNING, 0);
        active = new Run(ConnectionsManager.getInstance(account), source, automatic, !automatic);
        request(active, BASELINE_BYTES);
    }

    private Status probeBlock(boolean connected) {
        if (!connected || !UserConfig.getInstance(account).isClientActivated()) {
            return Status.WAITING_FOR_TELEGRAM;
        }
        if (SendMessagesHelper.getInstance(account).hasPendingTextMessages()) {
            return Status.SENDING_TEXT;
        }
        int state = ConnectionsManager.getInstance(account).getConnectionState();
        return state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating
                ? null : Status.WAITING_FOR_TELEGRAM;
    }

    private Source findSource() {
        TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        if (user != null && user.photo != null && user.photo.photo_big != null && user.photo.photo_id != 0
                && !undersizedPhotos.contains(user.photo.photo_id)) {
            int dcId = user.photo.dc_id != 0 ? user.photo.dc_id : user.photo.photo_big.dc_id;
            if (dcId > 0) {
                return new Source(new TLRPC.TL_inputPeerSelf(), user.photo.photo_id, dcId);
            }
        }
        MessagesController controller = MessagesController.getInstance(account);
        ArrayList<TLRPC.Dialog> dialogs = controller.getAllDialogs();
        for (int i = 0, limit = Math.min(dialogs.size(), 16); i < limit; i++) {
            long dialogId = dialogs.get(i).id;
            if (dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
                continue;
            }
            ImageLocation photo = ImageLocation.getForUserOrChat(account, controller.getUserOrChat(dialogId), ImageLocation.TYPE_BIG);
            if (photo != null && photo.photoPeer != null && photo.photoId != 0 && photo.dc_id > 0
                    && !undersizedPhotos.contains(photo.photoId)) {
                return new Source(photo.photoPeer, photo.photoId, photo.dc_id);
            }
        }
        return null;
    }

    private void request(Run run, int limit) {
        TLRPC.TL_inputPeerPhotoFileLocation location = new TLRPC.TL_inputPeerPhotoFileLocation();
        location.peer = run.source.peer();
        location.photo_id = run.source.photoId();
        location.big = true;
        TLRPC.TL_upload_getFile request = new TLRPC.TL_upload_getFile();
        request.location = location;
        request.limit = limit;
        AtomicLong sentAt = new AtomicLong(-1);
        run.timeout = () -> {
            if (active == run) {
                run.manager.cancelRequest(run.token, true);
                finish(run, sentAt.get() >= 0 ? Status.TIMED_OUT : Status.WAITING_FOR_TELEGRAM, 0);
            }
        };
        run.token = run.manager.sendRequest(request, (response, error) -> {
            long sent = sentAt.get();
            long elapsed = sent < 0 ? 0 : Math.max(1, SystemClock.elapsedRealtime() - sent);
            int bytes = response instanceof TLRPC.TL_upload_file file && file.bytes != null ? file.bytes.limit() : -1;
            handler.post(() -> onResponse(run, limit, bytes, elapsed));
        }, null, () -> sentAt.set(SystemClock.elapsedRealtime()),
                ConnectionsManager.RequestFlagFailOnServerErrors | ConnectionsManager.RequestFlagDoNotWaitFloodWait,
                run.source.dcId(), ConnectionsManager.ConnectionTypeDownload, true);
        handler.postDelayed(run.timeout, REQUEST_TIMEOUT_MS);
    }

    private void onResponse(Run run, int limit, int bytes, long elapsed) {
        if (active != run) {
            return;
        }
        handler.removeCallbacks(run.timeout);
        NetworkProfiler profiler = NetworkProfiler.getInstance();
        Status block = probeBlock(profiler.isConnected());
        if (generation != profiler.getObservations().generation() || account != UserConfig.selectedAccount) {
            finish(run, Status.IDLE, 0);
        } else if (block != null) {
            finish(run, run.automatic ? Status.IDLE : block, 0);
        } else if (bytes < 0 || bytes > limit || elapsed <= 0) {
            finish(run, Status.UNAVAILABLE, 0);
        } else if (limit == BASELINE_BYTES && bytes == BASELINE_BYTES) {
            run.baselineMs = elapsed;
            request(run, SAMPLE_BYTES);
        } else if (limit == SAMPLE_BYTES && bytes >= BASELINE_BYTES + MIN_SAMPLE_DIFFERENCE) {
            long transferMs = Math.max(1, elapsed - Math.min(run.baselineMs, 1_000));
            long kbps = Math.max(1, Math.round((bytes - BASELINE_BYTES) * 8.0 / transferMs));
            finish(run, Status.READY, kbps);
        } else {
            if (undersizedPhotos.size() == 16) {
                undersizedPhotos.clear();
            }
            undersizedPhotos.add(run.source.photoId());
            nextAutomaticAt = lastStartedAt + MIN_AUTO_INTERVAL_MS;
            Source alternate = run.allowAlternateSource ? findSource() : null;
            if (alternate != null) {
                // Manual tests can try one more photo. Automatic tests keep a single-source budget.
                active = new Run(run.manager, alternate, false, false);
                request(active, BASELINE_BYTES);
            } else {
                finish(run, Status.NO_SAMPLE, 0);
            }
        }
    }

    private void cancel(Status status) {
        if (active != null) {
            Run run = active;
            run.manager.cancelRequest(run.token, true);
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
        final Source source;
        final boolean automatic;
        final boolean allowAlternateSource;
        long baselineMs;
        int token;
        Runnable timeout;

        Run(ConnectionsManager manager, Source source, boolean automatic, boolean allowAlternateSource) {
            this.manager = manager;
            this.source = source;
            this.automatic = automatic;
            this.allowAlternateSource = allowAlternateSource;
        }
    }
}
