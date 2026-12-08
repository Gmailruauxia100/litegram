package app.exteraless.settings;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;

final class BannerPlacement extends FrameLayout {
    private static final float DEFAULT_WIDTH = .94f;
    private static BannerPlacement active;
    private final BaseFragment fragment;
    private final boolean editing;
    private final LinearLayout card;
    private final Rect safe = new Rect();
    private final int[] location = new int[2];
    private final Runnable expire = this::dismiss;
    private LinearLayout controls;
    private SeekBar slider;
    private float x, y, width;
    private float downX, downY, startX, startY;
    private boolean dragged;

    static final class Editor extends BaseFragment {
        @Override public View createView(Context context) {
            actionBar.setAddToContainer(false);
            BannerPlacement panel = new BannerPlacement(this, true);
            int account = getCurrentAccount();
            panel.populate(getString(R.string.LgInAppBanners), getString(R.string.LgBannerPreviewText),
                    UserConfig.getInstance(account).getCurrentUser(), account, null, null);
            panel.addControls();
            return fragmentView = panel;
        }
        @Override public boolean isSupportEdgeToEdge() { return true; }
    }

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    static boolean show(BaseFragment fragment, String title, CharSequence body, TLObject peer,
                     int account, Runnable open, Runnable read) {
        FrameLayout host = fragment.getLayoutContainer();
        if (host == null || !host.isShown() || fragment instanceof Editor) return false;
        if (active != null) active.dismiss();
        BannerPlacement panel = new BannerPlacement(fragment, false);
        panel.populate(title, body, peer, account, open, read);
        active = panel;
        host.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        panel.postDelayed(panel.expire, 4500);
        return true;
    }

    private BannerPlacement(BaseFragment fragment, boolean editing) {
        super(fragment.getParentActivity());
        setFitsSystemWindows(true);
        this.fragment = fragment;
        this.editing = editing;
        x = prefs().getFloat("lg_banner_x", .5f);
        y = prefs().getFloat("lg_banner_y", LitegramSettingsActivity.bannerOption("bottom") ? 1f : 0f);
        width = prefs().getFloat("lg_banner_width", DEFAULT_WIDTH);
        if (editing) setBackgroundColor(color(Theme.key_windowBackgroundGray));
        card = new LinearLayout(getContext());
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        card.setMinimumHeight(dp(52));
        card.setElevation(dp(4));
        card.setBackground(Theme.createRoundRectDrawable(dp(18), color(Theme.key_dialogBackground)));
        addView(card);
    }

    private int color(int key) {
        return Theme.getColor(key, fragment.getResourceProvider());
    }

    private TextView label(CharSequence text, int sp, int key) {
        TextView view = new TextView(getContext());
        view.setTextColor(color(key));
        view.setTextSize(sp);
        view.setText(text);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private void populate(String title, CharSequence body, TLObject peer, int account, Runnable open, Runnable read) {
        BackupImageView avatar = new BackupImageView(getContext());
        AvatarDrawable placeholder = new AvatarDrawable();
        if (peer instanceof TLRPC.Chat chat) placeholder.setInfo(account, chat);
        if (peer instanceof TLRPC.User user) placeholder.setInfo(account, user);
        avatar.getImageReceiver().setCurrentAccount(account);
        avatar.setRoundRadius(dp(18));
        avatar.setForUserOrChat(peer, placeholder);
        card.addView(avatar, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout lines = new LinearLayout(getContext());
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.setPaddingRelative(dp(8), 0, dp(4), 0);
        card.addView(lines, new LinearLayout.LayoutParams(0, -2, 1));
        TextView heading = label(title, 15, Theme.key_dialogTextBlack);
        heading.setSingleLine();
        lines.addView(heading);
        TextView text = label(body, 14, Theme.key_dialogTextGray);
        text.setMaxLines(2);
        lines.addView(text);
        var action = LitegramSettingsActivity.bannerAction();
        if (action != LitegramSettingsActivity.BannerAction.NONE) {
            boolean opens = action == LitegramSettingsActivity.BannerAction.OPEN;
            TextView button = label(opens ? LitegramSettingsActivity.openLabel() : getString(action.label),
                    14, Theme.key_dialogTextBlue);
            button.setGravity(Gravity.CENTER);
            button.setSingleLine();
            button.setMaxWidth(dp(96));
            button.setMinHeight(dp(44));
            card.addView(button);
            if (!editing) button.setOnClickListener(v -> {
                dismiss();
                (opens ? open : read).run();
            });
        }
        if (!editing) card.setOnClickListener(v -> { dismiss(); open.run(); });
        card.setOnTouchListener((v, event) -> touch(event));
    }

    private boolean touch(MotionEvent event) {
        float rawX = event.getRawX(), rawY = event.getRawY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = rawX;
                downY = rawY;
                startX = card.getLeft();
                startY = card.getTop();
                dragged = false;
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                float dx = rawX - downX, dy = rawY - downY;
                dragged |= Math.hypot(dx, dy) > ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (editing && dragged) {
                    x = fraction(startX + dx - safe.left, safe.width() - card.getWidth(), x);
                    y = fraction(startY + dy - safe.top, safe.height() - card.getHeight(), y);
                    requestLayout();
                } else if (!editing && event.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (dragged) dismiss();
                    else card.performClick();
                }
                return true;
            default:
                return true;
        }
    }

    private static float fraction(float value, int range, float fallback) {
        return range <= 0 ? fallback : Math.max(0, Math.min(1, value / range));
    }

    private void addControls() {
        controls = new LinearLayout(getContext());
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(10), dp(4), dp(10), dp(4));
        controls.addView(label(getString(R.string.LgPlacementHelp), 15, Theme.key_dialogTextBlack));
        slider = new SeekBar(getContext());
        slider.setContentDescription(getString(R.string.LgBannerWidth));
        slider.setMax(45);
        slider.setProgress(Math.round(width * 100) - 55);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                width = (55 + progress) / 100f;
                requestLayout();
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        controls.addView(slider, new LinearLayout.LayoutParams(-1, dp(44)));
        LinearLayout buttons = new LinearLayout(getContext());
        controls.addView(buttons);
        addButton(buttons, R.string.Cancel, fragment::finishFragment);
        addButton(buttons, R.string.Reset, () -> {
            x = .5f;
            y = 0;
            slider.setProgress(Math.round(DEFAULT_WIDTH * 100) - 55);
            requestLayout();
        });
        addButton(buttons, R.string.Save, () -> {
            prefs().edit().putFloat("lg_banner_x", x).putFloat("lg_banner_y", y)
                    .putFloat("lg_banner_width", width).apply();
            fragment.finishFragment();
        });
        addView(controls);
    }

    private void addButton(LinearLayout row, int label, Runnable action) {
        Button button = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(color(Theme.key_dialogTextBlue));
        button.setOnClickListener(v -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(w, h);
        getWindowVisibleDisplayFrame(safe);
        getLocationOnScreen(location);
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(this);
        if (insets != null) {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            View root = getRootView();
            safe.intersect(bars.left, bars.top, root.getWidth() - bars.right, root.getHeight() - bars.bottom);
        }
        safe.offset(-location[0], -location[1]);
        if (!safe.intersect(0, 0, w, h)) safe.set(0, 0, w, h);
        safe.inset(dp(6), dp(6));
        int available = Math.max(0, safe.width());
        int cardWidth = Math.min(available, Math.max(dp(210), Math.round(available * width)));
        card.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, safe.height()), MeasureSpec.AT_MOST));
        if (controls != null) controls.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, safe.height()), MeasureSpec.AT_MOST));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int left = safe.left + Math.round((safe.width() - card.getMeasuredWidth()) * x);
        int top = safe.top + Math.round((safe.height() - card.getMeasuredHeight()) * y);
        card.layout(left, top, left + card.getMeasuredWidth(), top + card.getMeasuredHeight());
        if (controls != null) {
            int height = controls.getMeasuredHeight();
            int panelTop = y < .5f ? safe.bottom - height : safe.top;
            controls.layout(safe.left, panelTop, safe.right, panelTop + height);
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Window coordinates are final after the host has positioned this overlay.
        post(this::requestLayout);
        if (!editing && active != this) post(this::dismiss);
    }

    private void dismiss() {
        if (getParent() instanceof FrameLayout host) host.removeView(this);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(expire);
        if (active == this) active = null;
        super.onDetachedFromWindow();
    }
}
