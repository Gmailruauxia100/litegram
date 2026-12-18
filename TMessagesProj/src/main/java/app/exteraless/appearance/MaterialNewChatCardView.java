package app.exteraless.appearance;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

/** Material Design empty-chat profile card showing avatar and user bio ("About"). */
public class MaterialNewChatCardView extends LinearLayout implements Theme.Colorable {
    private final Theme.ResourcesProvider resourcesProvider;
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();

    private final BackupImageView avatarView;
    private final AvatarDrawable avatarDrawable = new AvatarDrawable();
    private final TextView titleView;
    private final TextView bodyView;

    public MaterialNewChatCardView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setPadding(dp(24), dp(22), dp(24), dp(22));
        setWillNotDraw(false);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1));

        avatarView = new BackupImageView(context);
        avatarView.setRoundRadius(dp(42));
        addView(avatarView, LayoutHelper.createLinear(84, 84, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 14));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 6));

        bodyView = new TextView(context);
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        bodyView.setGravity(Gravity.CENTER);
        bodyView.setLineSpacing(dp(2), 1f);
        bodyView.setMaxWidth(dp(230));
        bodyView.setMaxLines(6);
        bodyView.setEllipsize(TextUtils.TruncateAt.END);
        addView(bodyView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        updateColors();
    }

    public void setUser(TLRPC.User user, TLRPC.UserFull userInfo) {
        if (user == null) {
            return;
        }
        avatarDrawable.setInfo(user);
        avatarView.setForUserOrChat(user, avatarDrawable);

        String about = userInfo != null && !TextUtils.isEmpty(userInfo.about) ? userInfo.about.trim() : null;
        if (!TextUtils.isEmpty(about)) {
            titleView.setText(LocaleController.getString(R.string.UserBio));
            bodyView.setText(about);
        } else {
            titleView.setText(UserObject.getUserName(user));
            bodyView.setText(LocaleController.getString(R.string.NoMessages));
        }
    }

    @Override
    public void updateColors() {
        int bg = MaterialYouColors.surfaceContainer(resourcesProvider);
        cardPaint.setColor(ColorUtils.setAlphaComponent(bg, 240));
        int onSurface = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        strokePaint.setColor(ColorUtils.setAlphaComponent(onSurface, 18));
        titleView.setTextColor(onSurface);
        bodyView.setTextColor(ColorUtils.setAlphaComponent(onSurface, 195));
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxWidth = dp(276);
        int specSize = MeasureSpec.getSize(widthMeasureSpec);
        int width = Math.min(maxWidth, Math.max(dp(200), specSize - dp(48)));
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        float r = dp(22);
        cardRect.set(0.5f, 0.5f, getWidth() - 0.5f, getHeight() - 0.5f);
        canvas.drawRoundRect(cardRect, r, r, cardPaint);
        canvas.drawRoundRect(cardRect, r, r, strokePaint);
        super.onDraw(canvas);
    }
}
