package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;

import org.telegram.messenger.AndroidUtilities;

/** Draws the segment multiplier pill ("x2", "x3", ...) at the top of the round-video progress ring. */
public final class RoundVideoMultiplierBadge {
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();

    public RoundVideoMultiplierBadge() {
        pillPaint.setColor(Color.WHITE);
        pillPaint.setShadowLayer(dp(2.5f), 0f, dp(1f), 0x44000000);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(1f));
        borderPaint.setColor(0x22000000);

        textPaint.setColor(0xFF141517);
        textPaint.setTextSize(dp(10.5f));
        textPaint.setTypeface(AndroidUtilities.bold());
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void draw(Canvas canvas, RectF arcBounds, int segmentCount, int alpha) {
        if (segmentCount < 2 || alpha <= 0 || arcBounds.isEmpty()) {
            return;
        }
        String label = "×" + segmentCount;
        float textWidth = textPaint.measureText(label);
        float pillWidth = Math.max(dp(22f), textWidth + dp(11f));
        float pillHeight = dp(16f);
        float cx = arcBounds.centerX();
        float cy = arcBounds.top;
        pillRect.set(cx - pillWidth * 0.5f, cy - pillHeight * 0.5f,
                cx + pillWidth * 0.5f, cy + pillHeight * 0.5f);

        pillPaint.setAlpha(alpha);
        borderPaint.setAlpha(Math.round(alpha * 0.14f));
        textPaint.setAlpha(alpha);

        float radius = pillHeight * 0.5f;
        canvas.drawRoundRect(pillRect, radius, radius, pillPaint);
        canvas.drawRoundRect(pillRect, radius, radius, borderPaint);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(label, cx, textY, textPaint);
    }
}
