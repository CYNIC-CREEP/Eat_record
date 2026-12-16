package com.eatrecord.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Collections;
import java.util.function.Consumer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One paper for the whole day. Meal boundaries are labels, never nested cards or inline editors. */
public final class TodayPaperView extends LinearLayout {
    static final int CONTENT_INSET=22, RULE_INSET=18;
    private static final int GRID_ROW_GAP_DP = 4;
    private static final int FOLD_DP = 48, FLAP_RADIUS_DP = 16;
    public interface Listener {
        void onFood(String mealKey, JSONObject item);
        void onLegacy(String mealKey);
        View editableMedia(DayFoodEntries.Entry entry, View image);
        default View editableMedia(DayFoodEntries.Entry entry, View image, TodayFoodDrag drag) {
            return editableMedia(entry, image);
        }
        default View editableText(DayFoodEntries.Entry entry, View text) { return text; }
        default void placeFood(TodayPaperView paper, TodayFoodDrag.Drop drop, Consumer<JSONObject> saved) {
            saved.accept(null);
        }
        default void foodPlacementSettled(TodayPaperView paper) { }
    }
    public interface RotatableMedia { void setMediaRotation(int degrees); }
    /** Coordinates are local to the image View, not its padded editing wrapper. */
    public interface HitTestMedia { boolean containsMediaPoint(float x, float y); }
    public static View mediaPreview(Activity activity, String file, String fallback, boolean sticker, boolean night, int rotation) {
        return mediaPreview(activity,file,fallback,sticker,night,rotation,512);
    }
    static View mediaPreview(Activity activity,String file,String fallback,boolean sticker,boolean night,int rotation,int edge) {
        FoodImage image = new FoodImage(activity, file, fallback, sticker, night,edge);
        image.setMediaRotation(rotation); return image;
    }
    static boolean previewReady(View view) {
        return view instanceof FoodImage && ((FoodImage)view).bitmap != null;
    }
    static void holdPreview(View view, boolean hold) {
        if (view instanceof FoodImage) ((FoodImage)view).hold = hold;
        if (view instanceof FoodPhotoDeck) ((FoodPhotoDeck)view).holdPreview(hold);
    }
    static final class Preview {
        final File file;
        final boolean sticker;
        Bitmap bitmap;
        Preview(File file, boolean sticker, Bitmap bitmap) {
            this.file=file;this.sticker=sticker;this.bitmap=bitmap;
        }
        void release() {
            if(bitmap!=null){bitmap.recycle();bitmap=null;}
        }
    }
    static Preview previewSnapshot(View view, String file) {
        if(view instanceof FoodPhotoDeck)return ((FoodPhotoDeck)view).previewSnapshot(file);
        if(!(view instanceof FoodImage))return null;
        FoodImage image=(FoodImage)view;
        if(!image.matches(file)||image.bitmap==null)return null;
        try { return new Preview(image.primary,image.renderedSticker,image.bitmap.copy(Bitmap.Config.ARGB_8888,false)); }
        catch(RuntimeException|OutOfMemoryError unavailable){return null;}
    }
    static void seedPreview(View view,String file,Preview preview) {
        if(view instanceof FoodPhotoDeck){((FoodPhotoDeck)view).seedPreview(file,preview);return;}
        if(!(view instanceof FoodImage)||preview.bitmap==null)return;
        FoodImage image=(FoodImage)view;
        if(!image.matches(file)||!image.primary.equals(preview.file))return;
        image.bitmap=preview.bitmap;
        image.renderedSticker=preview.sticker;
        preview.bitmap=null;
    }
    static final String MULTIPLE_HOME_FOODS = "todayMultipleFoods";
    private final Activity activity;
    private final boolean night;
    private final Listener listener;
    private final boolean compact;
    private final TodayFoodDrag foodDrag;
    private final List<ViewGroup> mediaCells = new ArrayList<>();
    private TodayEmptyGreeting greeting;
    private TextView emptyMessage;
    private int viewportHeight;

    public TodayPaperView(Activity activity, boolean night, JSONObject day, Listener listener) {
        this(activity, night, day, listener, false, TodayEmptyGreeting.at(0));
    }

    TodayPaperView(Activity activity, boolean night, JSONObject day, Listener listener, boolean compact,
                   TodayEmptyGreeting greeting) {
        super(activity);
        this.activity = activity;
        this.night = night;
        this.listener = listener;
        this.compact = compact;
        this.greeting = greeting;
        foodDrag = new TodayFoodDrag(this,compact,night);
        setOrientation(VERTICAL);
        setTag("today_paper");
        setClipToPadding(false);
        setClipChildren(false);
        setBackground(new JournalPaper());
        setClipToOutline(true);
        addEntries(DayFoodEntries.collect(day),Collections.emptyMap(),Collections.emptyMap());
    }

    private void addEntries(List<DayFoodEntries.Entry> entries,Map<String,TodayFoodDrag.Card> reusable,
                            Map<String,Preview> previews) {
        // Leave extra clearance for the flap above the second column.
        if (compact && !entries.isEmpty()) addGrid(entries,reusable,previews);
        int bottom = dp(compact ? 10 : 12);
        int top = entries.isEmpty() ? bottom : dp(compact && mediaCells.size() < 2 ? 24 : 36);
        setPadding(dp(CONTENT_INSET), top, dp(CONTENT_INSET), bottom);
        if (entries.isEmpty()) addEmptyGuide();
        if (compact || entries.isEmpty()) return;
        for (int i = 0; i < entries.size(); i++) {
            View row=entryView(entries.get(i),i,reusable,previews);
            LayoutParams params=new LayoutParams(-1,-2);
            params.topMargin=dp(i==0?4:14);
            addView(row,params);
        }
    }

    void replaceFoodEntries(JSONObject day,Map<String,Preview> previews) {
        List<DayFoodEntries.Entry> entries=DayFoodEntries.collect(day);
        Map<String,TodayFoodDrag.Card> reusable=new java.util.LinkedHashMap<>();
        for(DayFoodEntries.Entry entry:entries){
            if(!entry.isFood())continue;
            String id=entry.item.optString("id");
            TodayFoodDrag.Card card=foodDrag.card(id);
            if(card!=null&&card.entry.mealKey.equals(entry.mealKey)&&card.entry.item.toString().equals(entry.item.toString())){
                holdPreview(card.image,true);
                reusable.put(id,card);
            }
        }
        try{
            removeAllViews();
            foodDrag.clearCards();
            mediaCells.clear();
            emptyMessage = null;
            addEntries(entries,reusable,previews);
        }finally{
            for(TodayFoodDrag.Card card:reusable.values())holdPreview(card.image,false);
            for(Preview preview:previews.values())preview.release();
        }
    }

    boolean arrangingFood() { return foodDrag.busy(); }

    @Override protected void onDetachedFromWindow(){
        foodDrag.detach();
        super.onDetachedFromWindow();
    }

    void placeFood(TodayFoodDrag.Drop drop,Consumer<JSONObject> saved) {
        if(listener==null)saved.accept(null);
        else listener.placeFood(this,drop,saved);
    }

    void foodPlacementSettled(){if(listener!=null)listener.foodPlacementSettled(this);}

    private void addGrid(List<DayFoodEntries.Entry> entries,Map<String,TodayFoodDrag.Card> reusable,
                         Map<String,Preview> previews) {
        List<View> textRows = new ArrayList<>();
        LinearLayout pair = null;
        for (int i = 0; i < entries.size(); i++) {
            DayFoodEntries.Entry entry = entries.get(i);
            View cell = entryView(entry, i,reusable,previews);
            if (entry.fileName.isEmpty() && !entry.isFood()) {
                textRows.add(cell);
                continue;
            }
            if (pair == null || pair.getChildCount() == 2) {
                pair = new LinearLayout(activity);
                pair.setTag("today_food_grid_row");
                pair.setClipChildren(false);
                pair.setGravity(Gravity.TOP);
                LayoutParams rowParams = new LayoutParams(-1, -2);
                rowParams.topMargin = dp(GRID_ROW_GAP_DP);
                addView(pair, rowParams);
            }
            pair.addView(cell, new LayoutParams(0, -2, 1));
        }
        if (pair != null && pair.getChildCount() == 1) {
            View space = new View(activity);
            space.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            pair.addView(space, new LayoutParams(0, 0, 1));
        }
        for (View row : textRows) addView(row, new LayoutParams(-1, -2));
    }

    private int dp(float value) { return PaperComponents.dp(activity, value); }
    private void addEmptyGuide() {
        LinearLayout guide = new LinearLayout(activity);
        guide.setOrientation(VERTICAL);
        guide.setGravity(Gravity.CENTER);
        guide.setTag("day_empty_guide");
        guide.setPadding(0, dp(10), 0, dp(10));
        guide.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        View bowl = PaperComponents.steamingBowl(activity, night);
        bowl.setTag("day_empty_bowl");
        bowl.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        guide.addView(bowl, new LayoutParams(dp(110), dp(90)));
        emptyMessage = text("", 17, UiTokens.secondary(night));
        emptyMessage.setTag("day_empty_instruction");
        emptyMessage.setMaxLines(1);
        int preferred = Math.max(2, Math.round(emptyMessage.getTextSize()));
        int minimum = Math.min(preferred - 1, dp(12));
        emptyMessage.setAutoSizeTextTypeUniformWithConfiguration(minimum, preferred, 1, TypedValue.COMPLEX_UNIT_PX);
        emptyMessage.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams messageParams = new LayoutParams(-1, -2);
        messageParams.topMargin = dp(8);
        guide.addView(emptyMessage, messageParams);
        addView(guide, new LayoutParams(-1, -2, 1f));
        setGreeting(greeting);
    }

    void setGreeting(TodayEmptyGreeting greeting) {
        this.greeting = greeting;
        if (emptyMessage == null) return;
        emptyMessage.setText(greeting.message);
        ((View) emptyMessage.getParent()).setContentDescription("还没有餐食。" + greeting.message);
    }
    /** The paper edge belongs to the visible window, not to the length of the diary document. */
    FrameLayout wrapInViewport(ScrollView scroll, String editLabel, Runnable edit) {
        JournalPaper paper = (JournalPaper) getBackground();
        setBackground(null); setClipToOutline(false);
        FrameLayout viewport = new FrameLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                viewportHeight = MeasureSpec.getSize(heightSpec);
                super.onMeasure(widthSpec, heightSpec);
            }

            @Override protected void dispatchDraw(Canvas canvas) {
                int saved = canvas.save();
                canvas.clipPath(paper.edge);
                super.dispatchDraw(canvas);
                paper.drawFlap(canvas);
                canvas.restoreToCount(saved);
            }
        };
        viewport.setTag("today_paper_viewport");
        viewport.setBackground(paper);
        scroll.setTag("today_paper_scroll"); scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER); scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(0, 0, 0, 0);
        scroll.addView(this, new ScrollView.LayoutParams(-1, -2));
        viewport.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout floatingMedia=new FrameLayout(activity);
        floatingMedia.setClipChildren(false);
        floatingMedia.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        viewport.addView(floatingMedia,new FrameLayout.LayoutParams(-1,-1));
        foodDrag.attach(viewport,scroll,floatingMedia);
        View corner = new View(activity) {
            @Override protected void drawableStateChanged() {
                super.drawableStateChanged();
                paper.setHighlighted(isPressed() || isFocused());
            }

            @Override public CharSequence getAccessibilityClassName() {
                return android.widget.Button.class.getName();
            }
        };
        corner.setTag("today_more");
        corner.setContentDescription(editLabel);
        corner.setFocusable(true);
        corner.setDefaultFocusHighlightEnabled(false);
        corner.setOnClickListener(v -> edit.run());
        viewport.addView(corner, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.RIGHT));
        return viewport;
    }
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        if (viewportHeight <= 0 || mediaCells.isEmpty()) return;
        int bareHeight = viewportHeight - getPaddingTop() - getPaddingBottom();
        int rowBudget = compact ? (bareHeight - 2 * dp(GRID_ROW_GAP_DP)) / 2 : bareHeight - dp(4);
        // Reserve room for the captions at the actual font size before fitting the image.
        boolean changed = false;
        for (ViewGroup cell : mediaCells) {
            View image = cell.getChildAt(0);
            LayoutParams params = (LayoutParams) image.getLayoutParams();
            int captions = cell.getPaddingTop() + cell.getPaddingBottom() + params.topMargin + params.bottomMargin;
            for (int i = 1; i < cell.getChildCount(); i++) {
                View child = cell.getChildAt(i);
                captions += child.getMeasuredHeight();
            }
            int limit = compact ? dp(144) : params.width;
            int height = Math.min(limit, Math.max(dp(compact ? 32 : 76), rowBudget - captions));
            if (params.height != height) {
                params.height = height;
                image.setLayoutParams(params);
                changed = true;
            }
            if (!compact && cell.getMinimumHeight() != Math.max(dp(64), rowBudget)) {
                cell.setMinimumHeight(Math.max(dp(64), rowBudget));
                changed = true;
            }
        }
        if (changed) super.onMeasure(widthSpec, heightSpec);
    }
    private TextView text(String value, float size, int color) {
        TextView label = PaperComponents.text(activity, value, size, color, false);
        label.setGravity(Gravity.CENTER);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return label;
    }
    private View entryView(final DayFoodEntries.Entry entry,int index,Map<String,TodayFoodDrag.Card> reusable,
                           Map<String,Preview> previews) {
        String id = entry.item == null ? "legacy_" + index : entry.item.optString("id", "item_" + index);
        TodayFoodDrag.Card retained=reusable.get(id);
        if(retained!=null){
            if(retained.row.getParent() instanceof ViewGroup)((ViewGroup)retained.row.getParent()).removeView(retained.row);
            mediaCells.add((ViewGroup) retained.row);
            foodDrag.register(retained);
            return retained.row;
        }
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(VERTICAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setPadding(dp(4), dp(compact ? 2 : 8), dp(4), dp(compact ? 3 : 8));
        row.setMinimumHeight(dp(64));
        if(entry.isText()){
            row.setGravity(Gravity.CENTER);
            row.setPadding(dp(44),dp(12),dp(44),dp(12));
        }
        row.setFocusable(!entry.isFood());
        row.setImportantForAccessibility(entry.isFood()?IMPORTANT_FOR_ACCESSIBILITY_NO:IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setTag((entry.isFood()?"day_food_":"day_legacy_") + entry.mealKey + "_" + id);
        if(!entry.isFood())row.setBackground(pressBackground());
        if (!entry.fileName.isEmpty()) {
            row.setGravity(Gravity.CENTER);
            View image = FoodPhotos.all(entry.item).size()>1 ? new FoodPhotoDeck(activity,entry.item,night,foodDrag.keptAngle(id))
                    : mediaPreview(activity,entry.fileName,entry.fallbackFile,entry.sticker,night,
                        NutritionStore.displayRotation(FoodPhotos.cover(entry.item)));
            if (!(image instanceof FoodPhotoDeck)) image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            for(Map.Entry<String,Preview> preview:previews.entrySet())seedPreview(image,preview.getKey(),preview.getValue());
            View media = listener == null ? image : listener.editableMedia(entry,image,foodDrag);
            LayoutParams imageParams = compact ? new LayoutParams(-1,dp(106))
                    : new LayoutParams(dp(entry.sticker ? 196 : 188), dp(entry.sticker ? 196 : 188));
            imageParams.bottomMargin = dp(compact ? 2 : 7);
            row.addView(media, imageParams);
            mediaCells.add(row);
            if(entry.isFood()&&!entry.item.optString("id").isEmpty())
                foodDrag.register(new TodayFoodDrag.Card(entry,row,media,image));
        }
        TextView title = text(entry.prefix + " · " + entry.title, compact ? 13 : 17, UiTokens.ink(night));
        if (compact || entry.isText()) title.setIncludeFontPadding(false);
        title.setTag("day_entry_label");
        title.setMaxLines(compact&&!entry.isText()?2:3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(title, new LayoutParams(-1, -2));
        String subtitle = subtitle(entry);
        if (!subtitle.isEmpty()) {
            TextView calories = text(subtitle, !compact && Double.isFinite(entry.calories) ? 17 : 12,
                    UiTokens.secondary(night));
            calories.setTag("day_entry_energy");
            if (compact) calories.setIncludeFontPadding(false);
            calories.setPadding(0, dp(compact ? 1 : 3), 0, 0);
            row.addView(calories, new LayoutParams(-1, -2));
        }
        String estimate = entry.isFood() && Double.isFinite(entry.calories)
                ? entry.item.optBoolean("userEdited") ? "，用户修正" : "，AI 估算" : "";
        if(!entry.isFood())row.setContentDescription(entry.mealTitle + "，" + entry.title
                + (subtitle.isEmpty() ? "" : "，" + subtitle) + estimate + "，点按查看和修改");
        if(!entry.isFood())row.setOnClickListener(v -> {
            if (listener == null) return;
            listener.onLegacy(entry.mealKey);
        });
        return entry.isText()&&listener!=null?listener.editableText(entry,row):row;
    }
    private String subtitle(DayFoodEntries.Entry entry) {
        if (Double.isFinite(entry.calories)) return number(entry.calories) + " kcal";
        if (!entry.isFood()) return "";
        String status = entry.item.optString("analysisStatus");
        if ("cutting_out".equals(status)) return "正在生成食物贴纸…";
        if ("recognizing".equals(status) || "pending".equals(status)) return "营养识别中…";
        return "营养待补充";
    }
    private static String number(double value) {
        return Math.abs(value - Math.rint(value)) < .05
                ? String.valueOf(Math.round(value)) : String.format(Locale.ROOT, "%.1f", value);
    }
    private Drawable pressBackground() {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(22));
        return new RippleDrawable(ColorStateList.valueOf(night ? 0x18ffffff : 0x126e543b), null, mask);
    }

    /** Faint ruling belongs to the paper, not to individual food components. */
    private final class JournalPaper extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path edge = new Path();
        private final Path flap = new Path();
        private boolean highlighted;

        void setHighlighted(boolean value) {
            if (value == highlighted) return;
            highlighted = value;
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            float left = bounds.left + .5f, right = bounds.right - .5f;
            float top = bounds.top + .5f, bottom = bounds.bottom - .5f;
            float maximum = Math.min(right - left, bottom - top) / 2f;
            edge.reset();
            flap.reset();
            if (maximum <= 0f) return;
            float radius = Math.min(dp(42), maximum);
            float fold = Math.min(dp(FOLD_DP), maximum);
            float crease = right - fold, tip = top + fold;
            edge.moveTo(left + radius, top);
            edge.lineTo(crease, top);
            edge.lineTo(right, tip);
            edge.arcTo(right - 2 * radius, bottom - 2 * radius, right, bottom, 0, 90, false);
            edge.arcTo(left, bottom - 2 * radius, left + 2 * radius, bottom, 90, 90, false);
            edge.arcTo(left, top, left + 2 * radius, top + 2 * radius, 180, 90, false);
            edge.close();

            // Keep two straight legs even when the sheet itself has a much larger radius.
            float r = Math.min(dp(FLAP_RADIUS_DP), fold / 3f);
            flap.moveTo(crease, top);
            flap.lineTo(right, tip);
            flap.arcTo(crease, tip - 2 * r, crease + 2 * r, tip, 90, 90, false);
            flap.close();
        }

        void drawFlap(Canvas canvas) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(highlighted ? UiTokens.secondary(night) : UiTokens.line(night));
            canvas.drawPath(flap, paint);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiTokens.card(night));
            canvas.drawPath(edge, paint);
            int saved = canvas.save();
            canvas.clipPath(edge);
            paint.setColor(night ? Color.argb(19, 220, 199, 170) : Color.argb(28, 175, 148, 115));
            paint.setStrokeWidth(Math.max(.5f, dp(1) * .4f));
            for (float y = bounds.top + dp(38); y < bounds.bottom - dp(18); y += dp(38)) {
                int inset = y < bounds.top + dp(FOLD_DP) ? dp(FOLD_DP + 4) : dp(RULE_INSET);
                canvas.drawLine(bounds.left + dp(RULE_INSET), y, bounds.right - inset, y, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, dp(1) * .7f));
            paint.setColor(UiTokens.line(night));
            canvas.restoreToCount(saved);
            canvas.drawPath(edge, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override public void getOutline(android.graphics.Outline outline) {
            if (edge.isEmpty()) outline.setEmpty();
            else outline.setConvexPath(edge);
        }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Bounded async decoding. Every displayed bitmap belongs to this View and dies on detach. */
    private static final class FoodImage extends View implements RotatableMedia, HitTestMedia {
        private static final Handler MAIN = new Handler(Looper.getMainLooper());
        private static final ThreadPoolExecutor LOADERS = new ThreadPoolExecutor(1, 2, 20, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(64), runnable -> {
                    Thread worker = new Thread(runnable, "food-paper-image"); worker.setDaemon(true); return worker;
                }, new ThreadPoolExecutor.AbortPolicy());
        private final File primary, fallback;
        private final android.content.Context app;
        private final boolean sticker, night;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF destination = new RectF();
        private final Path imageClip = new Path();
        private final FoodImageGeometry geometry = new FoodImageGeometry();
        private Bitmap bitmap;
        private Future<?> request;
        private LoadRetry retry;
        private int retryDelayMs = 125;
        private int generation;
        private boolean missing;
        private boolean renderedSticker;
        private int displayRotation;
        private final int decodeEdge;
        private boolean hold;
        public void setMediaRotation(int degrees) { displayRotation = NutritionStore.normalizeDisplayRotation(degrees); invalidate(); }
        private void updateGeometry() {
            if(bitmap!=null&&!bitmap.isRecycled())geometry.set(getWidth(),getHeight(),bitmap.getWidth(),bitmap.getHeight(),
                    PaperComponents.dp(getContext(),4),displayRotation);
        }
        @Override public boolean containsMediaPoint(float x,float y) {
            if(bitmap==null||bitmap.isRecycled())return false;
            updateGeometry();
            if(!geometry.contains(x,y,renderedSticker?0:PaperComponents.dp(getContext(),16)))return false;
            int px=(int)geometry.imageX(x,y),py=(int)geometry.imageY(x,y);
            if(px<0||py<0||px>=bitmap.getWidth()||py>=bitmap.getHeight())return false;
            // The rendered bitmap includes its visible white/dashed border. Transparent padding
            // outside that outline must never become a rectangular nutrition-details target.
            return Color.alpha(bitmap.getPixel(px,py))>=16;
        }
        FoodImage(Activity activity, String file, String fallbackName, boolean sticker, boolean night, int edge) {
            super(activity);
            app=activity.getApplicationContext();
            primary = new File(activity.getFilesDir(), file);
            fallback = NutritionStore.safeName(fallbackName) ? new File(activity.getFilesDir(), fallbackName) : null;
            this.sticker = sticker;
            this.night = night;
            decodeEdge = edge;
            setTag("day_entry_image");
        }
        boolean matches(String name) {
            return primary.getName().equals(name)||fallback!=null&&fallback.getName().equals(name);
        }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            missing = false;
            retryDelayMs = 125;
            if(bitmap==null)requestLoad(++generation);
        }
        private void requestLoad(final int token) {
            if (!isAttachedToWindow() || generation != token) return;
            final WeakReference<FoodImage> weak = new WeakReference<FoodImage>(this);
            final File file = primary, alternate = fallback;
            final boolean addBorder = sticker;
            final android.content.Context context = app;
            final int edge=decodeEdge;
            try {
                request = LOADERS.submit(() -> {
                    Bitmap loaded = FoodImageIO.decode(file,edge);
                    boolean outlined = addBorder && loaded != null;
                    if (loaded == null && alternate != null && !file.equals(alternate)) loaded = FoodImageIO.decode(alternate,edge);
                    if (loaded != null && outlined) {
                        Bitmap raw = loaded;
                        try {
                            loaded = FoodStickerRenderer.create(context,raw, Math.max(7, Math.max(raw.getWidth(), raw.getHeight()) / 38));
                        } catch (RuntimeException | OutOfMemoryError ignored) { loaded = raw; }
                        if (loaded == null) { loaded = raw; outlined = false; }
                        if (loaded != raw) raw.recycle();
                    }
                    final Bitmap result = loaded;
                    final boolean isSticker = outlined;
                    MAIN.post(() -> {
                        FoodImage view = weak.get();
                        if (view == null || !view.isAttachedToWindow() || view.generation != token) {
                            if (result != null && !result.isRecycled()) result.recycle();
                            return;
                        }
                        if(view.bitmap!=null&&result==null)return;
                        Bitmap previous=view.bitmap;
                        view.bitmap = result;
                        if(previous!=null)previous.recycle();
                        view.renderedSticker = isSticker;
                        view.missing = result == null;
                        view.invalidate();
                    });
                });
                retryDelayMs = 125;
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                request = null;
                // A busy gallery is not a missing image. Keep at most one weak, deferred retry
                // per attached View; decoding and outlining never fall back to the UI thread.
                if (retry == null) {
                    retry = new LoadRetry(this, token);
                    MAIN.postDelayed(retry, retryDelayMs);
                    retryDelayMs = Math.min(1000, retryDelayMs * 2);
                }
            }
        }
        private static final class LoadRetry implements Runnable {
            private final WeakReference<FoodImage> weak;
            private final int generation;
            LoadRetry(FoodImage view, int generation) {
                weak = new WeakReference<FoodImage>(view);
                this.generation = generation;
            }
            @Override public void run() {
                FoodImage view = weak.get();
                if (view == null || view.retry != this) return;
                view.retry = null;
                if (view.isAttachedToWindow() && view.generation == generation)
                    view.requestLoad(generation);
            }
        }
        @Override protected void onDetachedFromWindow() {
            generation++;
            if (retry != null) { MAIN.removeCallbacks(retry); retry = null; }
            if (request != null) { request.cancel(true); LOADERS.purge(); request = null; }
            if(!hold){
                if(bitmap!=null&&!bitmap.isRecycled())bitmap.recycle();
                bitmap=null;
            }
            super.onDetachedFromWindow();
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bitmap == null || bitmap.isRecycled()) {
                if (missing) {
                    paint.setColor(UiTokens.secondary(night));
                    paint.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
                    paint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText("图片暂不可用", getWidth() / 2f, getHeight() / 2f, paint);
                }
                return;
            }
            updateGeometry();
            destination.set(geometry.left,geometry.top,geometry.right,geometry.bottom);
            canvas.save();
            canvas.rotate(displayRotation, getWidth() / 2f, getHeight() / 2f);
            if (!renderedSticker) {
                float radius = PaperComponents.dp(getContext(), 16);
                imageClip.reset();
                imageClip.addRoundRect(destination, radius, radius, Path.Direction.CW);
                canvas.clipPath(imageClip);
            }
            canvas.drawBitmap(bitmap, null, destination, paint);
            canvas.restore();
        }
    }
}
