package org.telegram.ui.Components;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dispatches multi-segment ("infinite") round videos strictly one by one,
 * waiting for Telegram server confirmation of segment N before uploading segment N+1
 * so shorter trailing segments cannot overtake longer earlier segments.
 */
public final class RoundVideoSequenceQueue {

    private static final long SEGMENT_WAIT_TIMEOUT_MS = 180_000L;
    private static final Map<String, ChannelQueue> QUEUES = new HashMap<>();

    private RoundVideoSequenceQueue() {
    }

    public static final class Segment {
        final MediaController.PhotoEntry entry;
        final VideoEditedInfo info;
        final boolean notify;
        final int scheduleDate;
        final int scheduleRepeatPeriod;
        final long stars;
        final Runnable delegateSender;

        public Segment(
                MediaController.PhotoEntry entry,
                VideoEditedInfo info,
                boolean notify,
                int scheduleDate,
                int scheduleRepeatPeriod,
                long stars,
                Runnable delegateSender
        ) {
            this.entry = entry;
            this.info = info;
            this.notify = notify;
            this.scheduleDate = scheduleDate;
            this.scheduleRepeatPeriod = scheduleRepeatPeriod;
            this.stars = stars;
            this.delegateSender = delegateSender;
        }
    }

    public static void enqueue(int account, long dialogId, List<Segment> segments) {
        if (segments == null || segments.isEmpty()) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            String key = account + ":" + dialogId;
            ChannelQueue existing = QUEUES.get(key);
            if (existing == null && segments.size() == 1 && segments.get(0).delegateSender != null) {
                segments.get(0).delegateSender.run();
                return;
            }
            if (existing == null) {
                existing = new ChannelQueue(account, dialogId, key);
                QUEUES.put(key, existing);
            }
            existing.addAll(segments);
        });
    }

    private static final class ChannelQueue implements NotificationCenter.NotificationCenterDelegate {
        private final int account;
        private final long dialogId;
        private final String key;
        private final ArrayDeque<Segment> pending = new ArrayDeque<>();
        private boolean waitingForServer;
        private boolean observing;
        private final Runnable timeoutRunnable = this::onSegmentSettled;

        ChannelQueue(int account, long dialogId, String key) {
            this.account = account;
            this.dialogId = dialogId;
            this.key = key;
        }

        void addAll(List<Segment> segments) {
            pending.addAll(segments);
            if (!waitingForServer) {
                dispatchNext();
            }
        }

        private void dispatchNext() {
            AndroidUtilities.cancelRunOnUIThread(timeoutRunnable);
            Segment next = pending.pollFirst();
            if (next == null) {
                waitingForServer = false;
                stopObserving();
                QUEUES.remove(key);
                return;
            }
            boolean hasMore = !pending.isEmpty();
            if (hasMore) {
                waitingForServer = true;
                startObserving();
                AndroidUtilities.runOnUIThread(timeoutRunnable, SEGMENT_WAIT_TIMEOUT_MS);
            } else {
                waitingForServer = false;
                stopObserving();
                QUEUES.remove(key);
            }

            if (next.delegateSender != null) {
                next.delegateSender.run();
            } else {
                SendMessagesHelper.prepareSendingVideo(
                        AccountInstance.getInstance(account),
                        next.entry.path,
                        next.info,
                        null,
                        null,
                        dialogId,
                        null,
                        null,
                        null,
                        null,
                        null,
                        next.entry.ttl,
                        null,
                        next.notify,
                        next.scheduleDate,
                        next.scheduleRepeatPeriod,
                        false,
                        false,
                        null,
                        null,
                        0,
                        next.entry.effectId,
                        next.stars
                );
            }
        }

        private void onSegmentSettled() {
            if (!waitingForServer) {
                return;
            }
            waitingForServer = false;
            dispatchNext();
        }

        private void startObserving() {
            if (observing) return;
            observing = true;
            NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.messageReceivedByServer);
        }

        private void stopObserving() {
            if (!observing) return;
            observing = false;
            NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.messageReceivedByServer);
        }

        @Override
        public void didReceivedNotification(int id, int account, Object... args) {
            if (id != NotificationCenter.messageReceivedByServer || !waitingForServer || args == null || args.length < 4) {
                return;
            }
            if (!(args[2] instanceof TLRPC.Message) || !(args[3] instanceof Long)) {
                return;
            }
            long msgDialogId = (Long) args[3];
            TLRPC.Message msg = (TLRPC.Message) args[2];
            if (msgDialogId == dialogId && MessageObject.isRoundVideoMessage(msg)) {
                onSegmentSettled();
            }
        }
    }
}
