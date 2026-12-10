package org.telegram.messenger;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * Collects everything one user posted across the groups you share with them.
 *
 * Telegram has no server-side equivalent: messages.searchGlobal carries no from_id, so the only
 * route is one messages.search per common group. Those run throttled, and their pages are merged
 * by date here so the caller sees a single chronological list.
 */
public class CommonPostsLoader implements NotificationCenter.NotificationCenterDelegate {

    public interface Callback {
        void onProgress(int scannedGroups, int totalGroups);
        void onResults(ArrayList<MessageObject> messages, boolean endReached);
    }

    private static final int MAX_GROUPS = 100;
    private static final int PAGE_LIMIT = 20;
    private static final int MAX_IN_FLIGHT = 3;
    private static final int EMIT_CHUNK = 30;
    private static final int MAX_FLOOD_RETRIES = 2;

    private final int currentAccount;
    private final long userId;
    private final Callback callback;

    private final MessagesController.CommonChatsList commonChats;
    private final ArrayList<GroupCursor> cursors = new ArrayList<>();
    private final ArrayList<MessageObject> results = new ArrayList<>();
    private final HashSet<String> seen = new HashSet<>();
    private final ArrayDeque<GroupCursor> queue = new ArrayDeque<>();

    private int inFlight;
    private int scannedGroups;
    private boolean groupsReady;
    private boolean destroyed;

    private static class GroupCursor {
        final long dialogId;
        final ArrayList<MessageObject> buffer = new ArrayList<>();
        int offsetId;
        boolean endReached;
        boolean busy;
        boolean firstPageDone;
        int floodRetries;

        GroupCursor(long dialogId) {
            this.dialogId = dialogId;
        }
    }

    public CommonPostsLoader(int currentAccount, long userId, Callback callback) {
        this.currentAccount = currentAccount;
        this.userId = userId;
        this.callback = callback;
        this.commonChats = new MessagesController.CommonChatsList(currentAccount, userId, false);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.commonChatsLoaded);
    }

    public void start() {
        commonChats.load();
    }

    public void destroy() {
        destroyed = true;
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.commonChatsLoaded);
        commonChats.cancel();
    }

    public boolean isScanningGroups() {
        return !groupsReady;
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (destroyed || id != NotificationCenter.commonChatsLoaded) {
            return;
        }
        if (args.length < 2 || args[1] != commonChats) {
            return;
        }
        for (TLRPC.Chat chat : commonChats.chats) {
            if (cursors.size() >= MAX_GROUPS) {
                break;
            }
            final long dialogId = -chat.id;
            boolean known = false;
            for (GroupCursor cursor : cursors) {
                if (cursor.dialogId == dialogId) {
                    known = true;
                    break;
                }
            }
            if (!known) {
                cursors.add(new GroupCursor(dialogId));
            }
        }
        if (!commonChats.endReached && cursors.size() < MAX_GROUPS) {
            commonChats.load();
            callback.onProgress(scannedGroups, cursors.size());
            return;
        }
        groupsReady = true;
        if (cursors.isEmpty()) {
            callback.onResults(results, true);
            return;
        }
        callback.onProgress(scannedGroups, cursors.size());
        pump();
    }

    public void loadMore() {
        if (destroyed) {
            return;
        }
        if (!groupsReady) {
            commonChats.load();
            return;
        }
        pump();
    }

    /**
     * A group whose buffer ran dry cannot be ordered against the others, so every such group is
     * refilled before anything else is emitted. Without that the list would reorder itself under
     * the reader as late pages arrive.
     */
    private void pump() {
        if (destroyed || !groupsReady) {
            return;
        }
        boolean needFetch = false;
        for (GroupCursor cursor : cursors) {
            if (cursor.buffer.isEmpty() && !cursor.endReached) {
                needFetch = true;
                enqueue(cursor);
            }
        }
        if (needFetch) {
            drainQueue();
            return;
        }
        emitChunk();
    }

    private void emitChunk() {
        int emitted = 0;
        while (emitted < EMIT_CHUNK) {
            GroupCursor best = null;
            for (GroupCursor cursor : cursors) {
                if (cursor.buffer.isEmpty()) {
                    continue;
                }
                if (best == null || cursor.buffer.get(0).messageOwner.date > best.buffer.get(0).messageOwner.date) {
                    best = cursor;
                }
            }
            if (best == null) {
                break;
            }
            results.add(best.buffer.remove(0));
            emitted++;
        }
        boolean endReached = true;
        for (GroupCursor cursor : cursors) {
            if (!cursor.endReached || !cursor.buffer.isEmpty()) {
                endReached = false;
                break;
            }
        }
        callback.onResults(results, endReached);
    }

    private void enqueue(GroupCursor cursor) {
        if (cursor.busy || queue.contains(cursor)) {
            return;
        }
        queue.add(cursor);
    }

    private void drainQueue() {
        while (inFlight < MAX_IN_FLIGHT && !queue.isEmpty()) {
            fetchPage(queue.poll());
        }
    }

    private void fetchPage(GroupCursor cursor) {
        cursor.busy = true;
        inFlight++;

        final TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = MessagesController.getInstance(currentAccount).getInputPeer(cursor.dialogId);
        req.q = "";
        req.from_id = MessagesController.getInstance(currentAccount).getInputPeer(userId);
        req.flags |= 1;
        req.filter = new TLRPC.TL_inputMessagesFilterEmpty();
        req.limit = PAGE_LIMIT;
        req.offset_id = cursor.offsetId;

        ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (destroyed) {
                return;
            }
            cursor.busy = false;
            inFlight--;

            if (error != null) {
                final int floodWait = parseFloodWait(error.text);
                if (floodWait > 0 && cursor.floodRetries < MAX_FLOOD_RETRIES) {
                    cursor.floodRetries++;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!destroyed) {
                            enqueue(cursor);
                            drainQueue();
                        }
                    }, floodWait * 1000L);
                    // The other groups must keep moving while this one waits out its penalty.
                    drainQueue();
                    return;
                }
                // One unreachable group must not stall the other thirty.
                cursor.endReached = true;
                onPageSettled(cursor);
                return;
            }

            if (response instanceof TLRPC.messages_Messages) {
                final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
                MessagesStorage.getInstance(currentAccount).putUsersAndChats(res.users, res.chats, true, true);
                MessagesController.getInstance(currentAccount).putUsers(res.users, false);
                MessagesController.getInstance(currentAccount).putChats(res.chats, false);

                for (TLRPC.Message message : res.messages) {
                    final String key = cursor.dialogId + ":" + message.id;
                    if (!seen.add(key)) {
                        continue;
                    }
                    // No bubble layout and no media-existence checks: the list only draws previews.
                    cursor.buffer.add(new MessageObject(currentAccount, message, false, false));
                }
                if (!res.messages.isEmpty()) {
                    cursor.offsetId = res.messages.get(res.messages.size() - 1).id;
                }
                cursor.endReached = res.messages.size() < PAGE_LIMIT;
            } else {
                cursor.endReached = true;
            }
            onPageSettled(cursor);
        }));
    }

    private void onPageSettled(GroupCursor cursor) {
        if (!cursor.firstPageDone) {
            cursor.firstPageDone = true;
            scannedGroups++;
            callback.onProgress(scannedGroups, cursors.size());
        }
        drainQueue();
        if (inFlight == 0 && queue.isEmpty()) {
            pump();
        }
    }

    private static int parseFloodWait(String errorText) {
        if (errorText == null || !errorText.startsWith("FLOOD_WAIT_")) {
            return 0;
        }
        final Integer seconds = Utilities.parseInt(errorText.substring("FLOOD_WAIT_".length()));
        return seconds == null ? 0 : seconds;
    }
}
