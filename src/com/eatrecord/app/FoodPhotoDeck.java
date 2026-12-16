package com.eatrecord.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Matrix;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.TextView;
import org.json.JSONObject;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reuses decoded neighboring cards through the entire swipe and changes their order at zero opacity. */
final class FoodPhotoDeck extends FrameLayout implements TodayPaperView.HitTestMedia, TodayPaperView.RotatableMedia {
    private static final float BACK_ALPHA = .65f;
    private final Activity activity;
    private final List<JSONObject> photos;
    private final int[] rotations;
    private final boolean night;
    private final int slop, peek;
    private final TextView counter;
    private final GestureSpring spring;
    private final Map<Integer, View> cards = new LinkedHashMap<>();
    private final Matrix inverse = new Matrix();
    private final float[] hit = new float[2];
    private int current, back, pointer = -1;
    private float downX, downY, downOffset, offset, goal, interruptedGoal;
    private boolean sliding, passToScroll, canceledPointers, holdingPreview;
    private VelocityTracker velocity;
    private Runnable changed = () -> {};

    FoodPhotoDeck(Activity activity,JSONObject food,boolean night,String initialFile) {
        super(activity);
        this.activity = activity;
        this.night = night;
        photos = FoodPhotos.all(food);
        rotations = new int[photos.size()];
        for (int i = 0; i < rotations.length; i++) rotations[i] = NutritionStore.displayRotation(photos.get(i));
        int selected=photos.indexOf(FoodPhotos.angle(food,initialFile));
        current=selected<0?Math.max(0,photos.indexOf(FoodPhotos.cover(food))):selected;
        back = current + 1 < photos.size() ? current + 1 : current - 1;
        slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        peek = PaperComponents.dp(activity, 14);
        setTag("day_food_photo_deck");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setClipChildren(false);
        counter = PaperComponents.text(activity, "", 11, UiTokens.secondary(night), false);
        counter.setGravity(Gravity.CENTER);
        counter.setPadding(PaperComponents.dp(activity, 5), 0, PaperComponents.dp(activity, 5), 0);
        android.graphics.drawable.GradientDrawable paper = new android.graphics.drawable.GradientDrawable();
        paper.setColor(UiTokens.paper(night));
        paper.setCornerRadius(PaperComponents.dp(activity, 9));
        counter.setBackground(paper);
        counter.setTranslationZ(3);
        addView(counter, new LayoutParams(-2, PaperComponents.dp(activity, 18), Gravity.END | Gravity.BOTTOM));
        spring = new GestureSpring(new GestureSpring.Listener() {
            @Override public void onUpdate(float value) { position(value); }
            @Override public void onEnd() { finishSlide(); }
        }, UiTokens.NAV_GESTURE_RESPONSE_SECONDS);
        prepareNeighbors();
        updateCounter();
        position(0);
    }

    private void prepareNeighbors() {
        for (Iterator<Map.Entry<Integer, View>> it = cards.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Integer, View> card = it.next();
            if (Math.abs(card.getKey() - current) > 1) {
                removeView(card.getValue());
                it.remove();
            }
        }
        for (int i = Math.max(0, current - 1); i <= Math.min(photos.size() - 1, current + 1); i++) {
            if (cards.containsKey(i)) continue;
            JSONObject photo = photos.get(i);
            String cutout = photo.optString("cutoutFile"), original = photo.optString("sourcePhoto");
            boolean sticker = NutritionStore.safeName(cutout);
            View card = TodayPaperView.mediaPreview(activity, sticker ? cutout : original, original,
                    sticker, night, rotations[i], 512);
            card.setAlpha(0);
            LayoutParams layout = new LayoutParams(-1, -1);
            layout.leftMargin = layout.rightMargin = peek / 2;
            cards.put(i, card);
            addView(card, 0, layout);
        }
    }

    private void updateCounter() {
        counter.setText((current + 1) + "/" + photos.size());
        changed.run();
    }

    String selectedFile() { return FoodPhotos.address(photos.get(current)); }
    String photoDescription() { return "第 " + (current + 1) + " 张，共 " + photos.size() + " 张"; }
    void onPhotoChanged(Runnable listener) { changed = listener; }

    boolean canStep(int direction) {
        return direction != 0 && TodayPaperView.previewReady(cards.get(current + direction));
    }

    boolean step(int direction) {
        if (!canStep(direction)) return false;
        spring.cancel();
        goal = -direction * stride();
        finishSlide();
        announceForAccessibility(photoDescription());
        return true;
    }

    void holdPreview(boolean hold) {
        holdingPreview = hold;
        for (View card : cards.values()) TodayPaperView.holdPreview(card, hold);
    }

    TodayPaperView.Preview previewSnapshot(String file) {
        for (Map.Entry<Integer, View> entry : cards.entrySet()) {
            if (file.equals(FoodPhotos.address(photos.get(entry.getKey())))) {
                return TodayPaperView.previewSnapshot(entry.getValue(),file);
            }
        }
        return null;
    }

    void seedPreview(String file, TodayPaperView.Preview snapshot) {
        for (Map.Entry<Integer, View> entry : cards.entrySet()) {
            if (file.equals(FoodPhotos.address(photos.get(entry.getKey())))) {
                TodayPaperView.seedPreview(entry.getValue(),file,snapshot);
            }
        }
    }

    @Override public void setMediaRotation(int degrees) {
        rotations[current] = degrees;
        ((TodayPaperView.RotatableMedia) cards.get(current)).setMediaRotation(degrees);
    }

    @Override public boolean containsMediaPoint(float x, float y) {
        if (contains(cards.get(current), x, y)) return true;
        return offset != 0 && contains(cards.get(current + direction(offset)), x, y);
    }

    private boolean contains(View card, float x, float y) {
        if (card == null || card.getAlpha() < .15f || !card.getMatrix().invert(inverse)) return false;
        hit[0] = x - card.getLeft();
        hit[1] = y - card.getTop();
        inverse.mapPoints(hit);
        return ((TodayPaperView.HitTestMedia) card).containsMediaPoint(hit[0], hit[1]);
    }

    /** A down on a photo goes to its deck. Empty space still goes to the date pager. */
    boolean dispatchSwipe(MotionEvent event, Runnable cancelClick) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            interruptedGoal = spring.isRunning() ? goal : 0;
            spring.cancel();
            pointer = event.getPointerId(0);
            downX = event.getX();
            downY = event.getY();
            downOffset = offset;
            sliding = passToScroll = canceledPointers = false;
            releaseVelocity();
            velocity = VelocityTracker.obtain();
            velocity.addMovement(event);
            return false;
        }
        if (pointer < 0) return canceledPointers;
        int index = event.findPointerIndex(pointer);
        if (index < 0 || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            boolean consumed = sliding || passToScroll;
            if (action == MotionEvent.ACTION_POINTER_DOWN && !consumed) cancelClick.run();
            cancelSwipe();
            canceledPointers = action == MotionEvent.ACTION_POINTER_DOWN;
            return consumed || canceledPointers;
        }
        if (velocity != null) velocity.addMovement(event);
        float dx = event.getX(index) - downX, dy = event.getY(index) - downY;
        if (action == MotionEvent.ACTION_MOVE && !passToScroll) {
            if (!sliding && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                cancelClick.run();
                sliding = true;
                interceptParent(true);
            } else if (!sliding && Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                cancelClick.run();
                passToScroll = true;
                if (offset != 0) settle(0, 0);
            }
            if (sliding && ValueAnimator.areAnimatorsEnabled()) {
                float next = downOffset + dx;
                position(canStep(direction(next)) ? clamp(next, -stride(), stride())
                        : clamp(next * .16f, -peek, peek));
            }
        }
        if (action == MotionEvent.ACTION_UP) {
            boolean horizontal = sliding, consumed = sliding || passToScroll || downOffset != 0;
            float speed = 0;
            if (horizontal && velocity != null) {
                velocity.computeCurrentVelocity(1000, ViewConfiguration.get(activity).getScaledMaximumFlingVelocity());
                speed = velocity.getXVelocity(pointer);
            }
            releaseVelocity();
            pointer = -1;
            sliding = passToScroll = false;
            interceptParent(false);
            if (horizontal) {
                float distance = downOffset + dx;
                float threshold = Math.max(slop * 2f, stride() * .40f);
                float projected = distance + clamp(speed * .045f, -threshold, threshold);
                int dir = direction(projected);
                settle(canStep(dir) && Math.abs(projected) >= threshold ? -dir * stride() : 0, speed);
            } else if (downOffset != 0 && !spring.isRunning()) {
                cancelClick.run();
                settle(interruptedGoal, 0);
            }
            return consumed;
        }
        return sliding || passToScroll;
    }

    void cancelSwipe() {
        pointer = -1;
        sliding = passToScroll = canceledPointers = false;
        releaseVelocity();
        interceptParent(false);
        settle(0, 0);
    }

    private void releaseVelocity() {
        if (velocity != null) { velocity.recycle(); velocity = null; }
    }

    private void interceptParent(boolean active) {
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(active);
    }

    private float stride() { return Math.max(1f, getWidth() * .54f); }
    private static int direction(float value) { return value < 0 ? 1 : value > 0 ? -1 : 0; }
    private static float clamp(float x, float lo, float hi) { return Math.max(lo, Math.min(hi, x)); }
    private static float ramp(float x, float lo, float hi) { return clamp((x - lo) / (hi - lo), 0, 1); }

    private void settle(float destination, float speed) {
        goal = destination;
        if (destination != 0 && Math.signum(destination - offset) != Math.signum(speed)) speed = 0;
        spring.start(offset, destination, clamp(speed, -stride() * 8, stride() * 8));
    }

    private void position(float value) {
        offset = clamp(value, -stride(), stride());
        int direction = direction(offset);
        int next = current + direction;
        boolean switching = canStep(direction);
        float t = switching ? Math.abs(offset) / stride() : 0;
        for (Map.Entry<Integer, View> entry : cards.entrySet()) {
            int index = entry.getKey();
            View card = entry.getValue();
            if (index == current) {
                float excursion = switching ? peek * t + getWidth() * .22f * (float) Math.sin(Math.PI * t) : 0;
                float alpha = t < .50f ? 1 - ramp(t, .18f, .47f) : BACK_ALPHA * ramp(t, .54f, 1);
                place(card, switching ? -direction * excursion : offset, -peek * .27f * t,
                        1 - .06f * t, -direction * 6f * t, alpha, t < .5f ? 2 : 0);
            } else {
                float side = Math.signum(index - current);
                boolean incoming = switching && index == next;
                float lift = incoming ? t : 0;
                float alpha = index == back ? BACK_ALPHA : 0;
                if (incoming) alpha = Math.max(alpha, BACK_ALPHA * ramp(t, 0, .25f)) + (1 - BACK_ALPHA) * t;
                else alpha *= 1 - ramp(t, 0, .3f);
                place(card, side * peek * (1 - lift), -peek * .27f * (1 - lift),
                        .94f + .06f * lift, side * 6f * (1 - lift), alpha, incoming && t >= .5f ? 2 : 1);
            }
        }
    }

    private static void place(View card, float x, float y, float scale, float rotation, float alpha, float layer) {
        card.setTranslationX(x); card.setTranslationY(y);
        card.setScaleX(scale); card.setScaleY(scale);
        card.setRotation(rotation); card.setAlpha(alpha);
        card.setTranslationZ(layer);
    }

    private void finishSlide() {
        int direction = direction(goal);
        goal = 0;
        if (canStep(direction)) {
            back = current;
            current += direction;
            prepareNeighbors();
            updateCounter();
        }
        position(0);
    }

    @Override protected void onDetachedFromWindow() {
        spring.cancel();
        goal = 0;
        pointer = -1;
        sliding = passToScroll = canceledPointers = false;
        releaseVelocity();
        if (!holdingPreview) position(0);
        super.onDetachedFromWindow();
    }
}
