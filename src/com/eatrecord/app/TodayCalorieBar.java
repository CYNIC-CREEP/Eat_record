package com.eatrecord.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** The selected date's energy summary sits above the independently scrolling food paper. */
final class TodayCalorieBar extends LinearLayout {
    private final String dateLabel;
    private final boolean today;
    private final TextView title, amount, detail, face;
    private final LinearLayout values, meter;
    private final Rect ink = new Rect();
    private final Track track;

    TodayCalorieBar(Context context, String dateLabel, boolean today, boolean night, int accent, Runnable open) {
        super(context);
        this.dateLabel = dateLabel;
        this.today = today;
        setTag("today_calorie_bar");
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(20), dp(8), dp(20), dp(8));
        setMinimumHeight(dp(56));

        values = new LinearLayout(context);
        values.setGravity(Gravity.CENTER_VERTICAL);
        title = label(14, UiTokens.ink(night), true);
        title.setTag("today_calorie_title");
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        fitSingleLine(title);
        values.addView(title, new LayoutParams(0, -2, 1.1f));
        amount = label(16, UiTokens.ink(night), true);
        amount.setTag("today_energy");
        fitSingleLine(amount);
        amount.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LayoutParams amountParams = new LayoutParams(0, -2, 1);
        amountParams.setMarginStart(dp(8));
        values.addView(amount, amountParams);
        addView(values, new LayoutParams(-1, -2));

        meter = new LinearLayout(context);
        meter.setGravity(Gravity.CENTER_VERTICAL);
        track = new Track(context, night ? 0x33ffffff : 0x26000000, accent);
        track.setTag("today_calorie_progress");
        meter.addView(track, new LayoutParams(0, dp(4), 1));
        face = label(12, UiTokens.secondary(night), false);
        face.setTypeface(Typeface.DEFAULT);
        face.setText("(^‿^)");
        LayoutParams faceParams = new LayoutParams(-2, -2);
        faceParams.setMarginStart(dp(8));
        meter.addView(face, faceParams);
        LayoutParams meterParams = new LayoutParams(-1, -2);
        meterParams.topMargin = dp(6);
        addView(meter, meterParams);

        detail = label(12, UiTokens.secondary(night), false);
        addView(detail, new LayoutParams(-1, -2));
        setFocusable(true);
        setOnClickListener(v -> open.run());
    }

    void update(JSONObject day, int goal) {
        TodayCalories state = TodayCalories.from(day, goal);
        String name = today ? "今日热量" : dateLabel + "热量";
        title.setText(state.reached() ? (today ? "今日热量已达标～" : "当日热量已达标～") : name);
        amount.setText(state.amount());
        // Share the full line in proportion to its natural widths before shrinking either label.
        ((LayoutParams) title.getLayoutParams()).weight = preferredWidth(title);
        ((LayoutParams) amount.getLayoutParams()).weight = preferredWidth(amount);
        meter.setVisibility(state.goal > 0 && !state.pending ? VISIBLE : GONE);
        ((LayoutParams) meter.getLayoutParams()).topMargin = dp(state.reached() ? 1 : 6);
        face.setVisibility(state.reached() ? VISIBLE : GONE);
        track.setProgress(state.progress());
        String hint = state.pending ? "热量待补充" : state.goal == 0 ? "设置每日热量目标  ›" : "";
        detail.setText(hint);
        detail.setVisibility(hint.isEmpty() ? GONE : VISIBLE);
        String value = state.pending ? "热量待补充" : state.calories + " 千卡";
        setContentDescription(name + "，" + value + (state.goal > 0 ? "，目标 " + state.goal + " 千卡" : "")
                + (state.reached() ? "，已达标" : "") + "，点击查看热量或设置目标");
    }

    private void fitSingleLine(TextView view) {
        view.setMaxLines(1);
        int maximum = Math.max(2, Math.round(view.getTextSize()));
        int minimum = Math.min(maximum - 1, Math.max(1, dp(10)));
        view.setAutoSizeTextTypeUniformWithConfiguration(minimum, maximum, 1, TypedValue.COMPLEX_UNIT_PX);
    }

    private float preferredWidth(TextView view) {
        return view.getPaint().measureText(view.getText().toString())
                * view.getAutoSizeMaxTextSize() / view.getTextSize() + dp(2);
    }

    private TextView label(float size, int color, boolean bold) {
        TextView view = PaperComponents.text(getContext(), "", size, color, bold);
        view.setIncludeFontPadding(false);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private int dp(float value) {
        return PaperComponents.dp(getContext(), value);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (meter.getVisibility() != VISIBLE) return;
        // Balance the visible glyphs against the actual stroke, including font-specific leading.
        String label = title.getText().toString();
        title.getPaint().getTextBounds(label, 0, label.length(), ink);
        int top = values.getTop() + title.getTop() + title.getBaseline() + ink.top;
        int bottom = getHeight() - meter.getTop() - track.getBottom();
        int shift = Math.round((bottom - top) / 2f);
        values.offsetTopAndBottom(shift);
        meter.offsetTopAndBottom(shift);
    }

    private static final class Track extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int background, fill;
        private final float thickness;
        private float fraction;

        Track(Context context, int background, int fill) {
            super(context);
            this.background = background;
            this.fill = fill;
            thickness = PaperComponents.dp(context, 4);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setProgress(float fraction) {
            this.fraction = fraction;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float top = (getHeight() - thickness) * .5f;
            float radius = thickness * .5f;
            paint.setColor(background);
            canvas.drawRoundRect(0, top, getWidth(), top + thickness, radius, radius, paint);
            if (fraction > 0f) {
                float width = getWidth() * fraction;
                boolean reversed = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                paint.setColor(fill);
                canvas.drawRoundRect(reversed ? getWidth() - width : 0, top,
                        reversed ? getWidth() : width, top + thickness, radius, radius, paint);
            }
        }
    }
}
