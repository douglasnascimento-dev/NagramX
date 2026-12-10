package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.CommonPostsLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.Components.FlickerLoadingView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;

/**
 * Every message a given user posted in the groups you share with them, newest first.
 */
public class CommonPostsActivity extends BaseFragment {

    private final long userId;

    private CommonPostsLoader loader;
    private RecyclerListView listView;
    private PostsAdapter adapter;
    private LinearLayoutManager layoutManager;
    private FlickerLoadingView loadingView;
    private LinearLayout emptyView;

    private final ArrayList<MessageObject> messages = new ArrayList<>();
    private boolean endReached;
    private CharSequence subtitle;
    private int requestedAtCount = -1;

    public CommonPostsActivity(long userId) {
        this.userId = userId;
    }

    @Override
    public boolean onFragmentCreate() {
        loader = new CommonPostsLoader(currentAccount, userId, new CommonPostsLoader.Callback() {
            @Override
            public void onProgress(int scannedGroups, int totalGroups) {
                if (totalGroups > 0 && scannedGroups < totalGroups) {
                    subtitle = LocaleController.formatString("CommonPostsScanning", R.string.CommonPostsScanning, scannedGroups, totalGroups);
                } else {
                    subtitle = LocaleController.formatString("CommonPostsGroups", R.string.CommonPostsGroups, totalGroups);
                }
                if (actionBar != null && fragmentView != null) {
                    actionBar.setSubtitle(subtitle);
                }
            }

            @Override
            public void onResults(ArrayList<MessageObject> results, boolean finished) {
                messages.clear();
                messages.addAll(results);
                endReached = finished;
                updateViews();
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
            }
        });
        loader.start();
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        if (loader != null) {
            loader.destroy();
            loader = null;
        }
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setCastShadows(true);

        final TLRPC.User user = getMessagesController().getUser(userId);
        actionBar.setTitle(user != null ? UserObject.getFirstName(user) : LocaleController.getString(R.string.CommonPosts));
        if (subtitle != null) {
            actionBar.setSubtitle(subtitle);
        }
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        final FrameLayout frameLayout = new FrameLayout(context);
        frameLayout.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        fragmentView = frameLayout;

        loadingView = new FlickerLoadingView(context, getResourceProvider());
        loadingView.setViewType(FlickerLoadingView.DIALOG_CELL_TYPE);
        loadingView.showDate(false);
        frameLayout.addView(loadingView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyView = new LinearLayout(context);
        emptyView.setOrientation(LinearLayout.VERTICAL);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        final TextView emptyTitle = new TextView(context);
        emptyTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        emptyTitle.setTypeface(AndroidUtilities.bold());
        emptyTitle.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        emptyTitle.setGravity(Gravity.CENTER);
        emptyTitle.setText(LocaleController.getString(R.string.CommonPostsEmptyTitle));
        emptyView.addView(emptyTitle, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 24, 0, 24, 6));
        final TextView emptySubtitle = new TextView(context);
        emptySubtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        emptySubtitle.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        emptySubtitle.setGravity(Gravity.CENTER);
        emptySubtitle.setText(LocaleController.getString(R.string.CommonPostsEmptyText));
        emptyView.addView(emptySubtitle, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 24, 0, 24, 0));
        frameLayout.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        adapter = new PostsAdapter(context);
        listView = new RecyclerListView(context, getResourceProvider());
        listView.setLayoutManager(layoutManager = new LinearLayoutManager(context));
        listView.setAdapter(adapter);
        listView.setVisibility(View.GONE);
        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= messages.size()) {
                return;
            }
            final MessageObject messageObject = messages.get(position);
            final Bundle args = new Bundle();
            args.putLong("chat_id", -messageObject.getDialogId());
            args.putInt("message_id", messageObject.getId());
            presentFragment(new ChatActivity(args));
        });
        listView.setOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                if (endReached || loader == null) {
                    return;
                }
                final int visible = layoutManager.findLastVisibleItemPosition();
                // onScrolled fires on every frame, so one request per list length.
                if (visible >= messages.size() - 5 && requestedAtCount != messages.size()) {
                    requestedAtCount = messages.size();
                    loader.loadMore();
                }
            }
        });
        frameLayout.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        updateViews();
        return fragmentView;
    }

    private void updateViews() {
        if (listView == null) {
            return;
        }
        final boolean scanning = loader != null && loader.isScanningGroups();
        final boolean empty = messages.isEmpty() && endReached && !scanning;
        final boolean loading = messages.isEmpty() && !empty;
        loadingView.setVisibility(loading ? View.VISIBLE : View.GONE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(messages.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private class PostsAdapter extends RecyclerListView.SelectionAdapter {

        private static final int VIEW_TYPE_MESSAGE = 0;
        private static final int VIEW_TYPE_FOOTER = 1;

        private final Context context;

        PostsAdapter(Context context) {
            this.context = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return holder.getItemViewType() == VIEW_TYPE_MESSAGE;
        }

        @Override
        public int getItemCount() {
            if (messages.isEmpty()) {
                return 0;
            }
            return endReached ? messages.size() + 1 : messages.size();
        }

        @Override
        public int getItemViewType(int position) {
            return position < messages.size() ? VIEW_TYPE_MESSAGE : VIEW_TYPE_FOOTER;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            final View view;
            if (viewType == VIEW_TYPE_MESSAGE) {
                view = new DialogCell(null, context, false, true, currentAccount, getResourceProvider());
            } else {
                final TextView footer = new TextView(context);
                footer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
                footer.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
                footer.setGravity(Gravity.CENTER);
                footer.setPadding(dp(24), dp(14), dp(24), dp(18));
                footer.setText(LocaleController.getString(R.string.CommonPostsFooter));
                view = footer;
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            if (holder.getItemViewType() != VIEW_TYPE_MESSAGE) {
                return;
            }
            final DialogCell cell = (DialogCell) holder.itemView;
            final MessageObject messageObject = messages.get(position);
            cell.useSeparator = true;
            cell.useFromUserAsAvatar = false;
            cell.setDialog(messageObject.getDialogId(), messageObject, messageObject.messageOwner.date, false, false);
        }
    }
}
