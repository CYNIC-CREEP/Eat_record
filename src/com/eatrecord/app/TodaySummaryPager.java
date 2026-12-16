package com.eatrecord.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/**
 * The center capsule is daily energy, with nutrients to its right and the week to its left.
 * Keep a continuous position while dragging. Only normalize the cyclic index at rest.
 */
final class TodaySummaryPager extends FrameLayout {
    private static final int DAILY = 1;
    private final TodayCalorieBar daily;
    private final NutritionCard nutrition;
    private final View[] cards;
    private final GestureSpring spring;
    private final int slop, maxFling, gap;
    private View pressedCard;
    private int target = DAILY, pointer = -1;
    private float position, startPosition, downX, downY;
    private boolean dragging, vertical;
    private VelocityTracker velocity;

    TodaySummaryPager(Context context, String dateLabel, boolean today, boolean night, int accent, int surface,
                      Runnable openDay, Runnable openNutrition, Runnable openWeek) {
        super(context);
        setTag("today_summary_pager");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewConfiguration config = ViewConfiguration.get(context);
        slop = config.getScaledTouchSlop();
        maxFling = config.getScaledMaximumFlingVelocity();

        // The gap clears the journal's side inset and shadow even on the widest margin setting.
        gap = PaperComponents.dp(context, 28);
        setClipChildren(false);

        TextView week = PaperComponents.text(context, "这一周的味道  ↗", 14, UiTokens.ink(night), true);
        week.setTag("today_week_report");
        week.setGravity(Gravity.CENTER_VERTICAL);
        week.setPadding(PaperComponents.dp(context, 20), 0, PaperComponents.dp(context, 20), 0);
        week.setContentDescription("这一周的味道，查看本周营养");
        week.setFocusable(true);
        week.setOnClickListener(v -> openWeek.run());
        daily = new TodayCalorieBar(context, dateLabel, today, night, accent, openDay);
        nutrition = new NutritionCard(context, today, night, openNutrition);
        cards = new View[]{week, daily, nutrition};
        for (View card : cards) {
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(surface);
            shape.setCornerRadius(PaperComponents.dp(context, UiTokens.CARD_RADIUS));
            shape.setStroke(Math.max(1, PaperComponents.dp(context, .75f)), UiTokens.line(night));
            card.setBackground(new RippleDrawable(ColorStateList.valueOf(night ? 0x18ffffff : 0x12000000),
                    shape, null));
            card.setClipToOutline(true);
            card.setElevation(PaperComponents.dp(context, 2));
            addView(card, new LayoutParams(-1, -1));
        }
        spring = new GestureSpring(new GestureSpring.Listener() {
            @Override public void onUpdate(float value) { place(value); }
            @Override public void onEnd() { finishSelection(); }
        }, UiTokens.NAV_GESTURE_RESPONSE_SECONDS);
        finishSelection();
    }

    void update(JSONObject day, int caloriesGoal) {
        daily.update(day, caloriesGoal);
        nutrition.update(NutritionStore.totals(day));
    }

    private int stride() {
        return getWidth() + gap;
    }

    @Override protected void onSizeChanged(int width, int height, int previousWidth, int previousHeight) {
        super.onSizeChanged(width, height, previousWidth, previousHeight);
        if (width != previousWidth) resetMotion();
    }

    private void place(float value) {
        position = value;
        int width = stride(), period = width * cards.length;
        for (int i = 0; i < cards.length; i++) {
            float x = i * width - value;
            x -= Math.round(x / period) * period;
            cards[i].setTranslationX(x);
            cards[i].setVisibility(Math.abs(x) < width ? VISIBLE : INVISIBLE);
        }
    }

    private void finishSelection() {
        target = Math.floorMod(target, cards.length);
        place(target * stride());
        for (int i = 0; i < cards.length; i++) {
            cards[i].setImportantForAccessibility(i == target ? IMPORTANT_FOR_ACCESSIBILITY_YES
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    private void settle(int next, float speed) {
        target = next;
        float distance = target * stride() - position;
        // Keep release velocity without overshooting the destination or jumping on reversal.
        float limit = Math.min(stride() * 7f, Math.abs(distance) * 16f);
        float initial = distance * speed > 0 ? Math.copySign(Math.min(Math.abs(speed), limit), speed) : 0;
        spring.start(position, target * stride(), initial);
    }

    // The capsule owns the complete touch stream, including the final movement on UP.
    // Each visible child remains a normal clickable control for keyboard and TalkBack.
    @Override public boolean onInterceptTouchEvent(MotionEvent event) { return true; }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            endTouch();
            spring.cancel();
            pointer = event.getPointerId(0);
            downX = event.getX();
            downY = event.getY();
            startPosition = position;
            velocity = VelocityTracker.obtain();
            velocity.addMovement(event);
            getParent().requestDisallowInterceptTouchEvent(true);
            pressedCard = cards[Math.floorMod(Math.round(position / stride()), cards.length)];
            pressedCard.drawableHotspotChanged(downX - pressedCard.getTranslationX(), downY);
            pressedCard.setPressed(true);
            return true;
        }
        if (pointer < 0) return true;
        int index = event.findPointerIndex(pointer);
        if (index < 0 || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            endTouch();
            settle(target, 0);
            return true;
        }
        velocity.addMovement(event);
        float dx = event.getX(index) - downX, dy = event.getY(index) - downY;
        if (!dragging && !vertical) {
            if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) dragging = true;
            else if (Math.abs(dy) > slop * 2 && Math.abs(dy) > Math.abs(dx) * 1.5f) vertical = true;
            if (dragging || vertical) releasePress();
        }
        if (dragging) place(startPosition - Math.max(-stride(), Math.min(stride(), dx)));
        if (action == MotionEvent.ACTION_UP) {
            boolean tap = !dragging && !vertical && Math.abs(dx) <= slop && Math.abs(dy) <= slop;
            int next = tap ? Math.round(position / stride()) : target;
            float speed = 0;
            if (dragging) {
                velocity.computeCurrentVelocity(1000, maxFling);
                speed = -velocity.getXVelocity(pointer);
                float projected = -dx + Math.max(-stride() * .25f, Math.min(stride() * .25f, speed * .10f));
                int nearest = Math.round(startPosition / stride());
                // The space between cards adds travel, not required finger movement.
                float threshold = Math.max(2f * slop, getWidth() * .125f);
                if (Math.abs(projected) >= threshold) {
                    int step = projected > 0 ? 1 : -1;
                    // An early reversal cancels the pending step, even before crossing halfway.
                    next = nearest != target && (target - nearest) * step < 0 ? nearest : nearest + step;
                } else {
                    next = Math.round(position / stride());
                }
            }
            endTouch();
            settle(next, speed);
            if (tap) performClick();
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return cards[Math.floorMod(target, cards.length)].performClick();
    }

    private void endTouch() {
        if (velocity != null) velocity.recycle();
        velocity = null;
        if (pointer >= 0 && getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        pointer = -1;
        vertical = dragging = false;
        releasePress();
    }

    private void releasePress() {
        if (pressedCard != null) pressedCard.setPressed(false);
        pressedCard = null;
    }

    private void resetMotion() {
        endTouch();
        spring.cancel();
        finishSelection();
    }

    @Override protected void onDetachedFromWindow() {
        resetMotion();
        super.onDetachedFromWindow();
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(true);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            settle(Math.round(position / stride()) + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1 : -1), 0);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    private static final class NutritionCard extends LinearLayout {
        private final String name;
        private final TextView carbs, protein;

        NutritionCard(Context context, boolean today, boolean night, Runnable open) {
            super(context);
            name = today ? "今日营养" : "当日营养";
            setTag("today_nutrition_card");
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_VERTICAL);
            int horizontal = PaperComponents.dp(context, 20), vertical = PaperComponents.dp(context, 8);
            setPadding(horizontal, vertical, horizontal, vertical);
            setMinimumHeight(PaperComponents.dp(context, 56));

            TextView title = label(context, name, 14, UiTokens.ink(night), true);
            addView(title, new LayoutParams(-1, -2));

            LinearLayout values = new LinearLayout(context);
            carbs = label(context, "", 12, UiTokens.secondary(night), false);
            carbs.setTag("today_nutrition_carbs");
            protein = label(context, "", 12, UiTokens.secondary(night), false);
            protein.setTag("today_nutrition_protein");
            LayoutParams left = new LayoutParams(0, -2, 1);
            left.setMarginEnd(PaperComponents.dp(context, 8));
            values.addView(carbs, left);
            values.addView(protein, new LayoutParams(0, -2, 1));
            addView(values, new LayoutParams(-1, -2));
            setFocusable(true);
            setOnClickListener(v -> open.run());
        }

        private static TextView label(Context context, String value, int size, int color, boolean bold) {
            TextView text = PaperComponents.text(context, value, size, color, bold);
            text.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            text.setIncludeFontPadding(false);
            text.setMaxLines(1);
            text.setEllipsize(TextUtils.TruncateAt.END);
            return text;
        }

        void update(JSONObject totals) {
            FoodUi.Nutrient carbohydrate = FoodUi.Nutrient.CARBS;
            FoodUi.Nutrient proteinNutrient = FoodUi.Nutrient.PROTEIN;
            String carbsValue = carbohydrate.label + " " + carbohydrate.amount(totals);
            String proteinValue = proteinNutrient.label + " " + proteinNutrient.amount(totals);
            carbs.setText(carbsValue);
            protein.setText(proteinValue);
            setContentDescription(name + "，" + carbsValue + "，" + proteinValue + "，点击查看全部营养成分");
        }
    }
}
