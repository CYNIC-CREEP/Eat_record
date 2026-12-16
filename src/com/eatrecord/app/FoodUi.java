package com.eatrecord.app;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** New food UI uses the same days_json records and existing navigation. */
public final class FoodUi {
    public interface Host {
        JSONObject days(); JSONObject profile(); boolean night();
        void saveProfile(); void saveDays(); void reload(); void refresh(); void api();
        /** Merge only the daily target into the latest settings and report durable success. */
        boolean saveDailyGoal(int value);
        /** Defer rebuilding the underlying page until the detail or its preview yields ownership. */
        default void mealAssignmentChanged(){ }
        default void recognition(){api();}
        default void recognitionEnabled(boolean enabled){try{profile().put("foodAutoAnalyze",enabled).put("foodPhotoConsent",enabled);saveProfile();refresh();}catch(JSONException ignored){}}
        void preview(String date,String meal,String file);
        /** Detail dialogs close only after their host has installed a live preview. */
        default boolean previewDetails(String date,String meal,String file){preview(date,meal,file);return true;}
        default void previewDetails(String date,String meal,String file,java.util.function.BooleanSupplier current,java.util.function.Consumer<Boolean> ready){
            ready.accept(current.getAsBoolean()&&previewDetails(date,meal,file));
        }
        void processing(String date,String meal,String source);
        void addAngles(String date,String meal,String id);
        void estimateAngle(String date,String meal,String id,String source);
        /** Existing hosts may use the warm paper accent; MainActivity supplies its active theme. */
        default int detailAccentColor(){return night()?Color.rgb(68,53,39):Color.rgb(246,226,181);}
    }
    private final Activity a; private final Host host;
    public FoodUi(Activity activity,Host host){a=activity;this.host=host;}
    private TextView text(String s,float size,boolean bold){return PaperComponents.text(a,s,size,UiTokens.ink(host.night()),bold);}
    private int dp(float value){return PaperComponents.dp(a,value);}
    private AlertDialog.Builder builder(){return PaperComponents.dialogBuilder(a,host.night());}
    private void message(String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    /** The home is a journal; nutrition and management live behind an explicit tap. */
    public AlertDialog details(String date,String meal,JSONObject snapshot){
        return details(date, meal, snapshot, "");
    }

    AlertDialog details(String date,String meal,JSONObject snapshot,String selectedFile){
        host.reload();JSONObject latest=NutritionStore.find(NutritionStore.meal(host.days(),date,meal),snapshot.optString("id"));
        final JSONObject item=latest==null?snapshot:latest;
        JSONObject selected=FoodPhotos.angle(item,selectedFile);
        final JSONObject angle=selected==null?FoodPhotos.cover(item):selected;
        final boolean showBackground=FoodPhotoPreview.showBackground(host.profile());
        final String[] currentMeal={meal};
        LinearLayout content=new LinearLayout(a);content.setOrientation(1);content.setPadding(dp(22),dp(32),dp(22),dp(32));content.setTag("food_detail");
        FrameLayout media=new FrameLayout(a);media.setTag("food_detail_media");
        TextView loading=text("正在加载图片…",13,false);loading.setGravity(Gravity.CENTER);loading.setTag("food_detail_loading");
        final DetailImage image=new DetailImage(a,a.getFilesDir(),angle,host.night(),FoodStickerRenderer.style(a),loading,showBackground);
        image.setTag("food_detail_image");image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(item.optString("dishName","食物贴纸")+"，点击放大查看");
        media.addView(image,new FrameLayout.LayoutParams(-1,-1));media.addView(loading,new FrameLayout.LayoutParams(-1,-1));
        content.addView(media,new LinearLayout.LayoutParams(-1,dp(190)));
        int count=FoodPhotos.all(item).size();
        if(count>1){
            TextView photoCount=text(count+" 张照片",12,false);
            photoCount.setGravity(Gravity.CENTER);
            photoCount.setTextColor(UiTokens.secondary(host.night()));
            content.addView(photoCount);
        }
        LinearLayout nameRow=new LinearLayout(a);nameRow.setGravity(Gravity.CENTER);nameRow.setPadding(0,dp(10),0,dp(8));
        TextView mealPrefix=text(DayFoodEntries.prefix(meal),19,true);mealPrefix.setTag("food_detail_meal");mealPrefix.setGravity(Gravity.CENTER);
        mealPrefix.setMinHeight(dp(48));mealPrefix.setMinWidth(dp(48));
        nameRow.addView(mealPrefix,new LinearLayout.LayoutParams(dp(48),-2));
        TextView name=text("· "+item.optString("dishName","食物贴纸"),19,true);name.setGravity(Gravity.CENTER);
        name.setMaxWidth(Math.max(dp(60),PaperComponents.dialogWidth(a)-dp(92)));nameRow.addView(name,new LinearLayout.LayoutParams(-2,-2));content.addView(nameRow);
        JSONObject n=item.optJSONObject("nutrients");
        View nutritionEnd=null;
        if(n!=null&&"completed".equals(item.optString("status"))){
            TextView energy=text(format(n.optDouble("caloriesKcal"))+" kcal",29,false);energy.setGravity(Gravity.CENTER);content.addView(energy);
            String[] labels={"碳水","蛋白质","脂肪","膳食纤维","钠","份量"};
            for(int row=0;row<2;row++){
                LinearLayout line=new LinearLayout(a);line.setPadding(0,dp(14),0,dp(8));
                for(int col=0;col<3;col++){
                    int index=row*3+col;LinearLayout field=new LinearLayout(a);field.setOrientation(1);field.setGravity(Gravity.CENTER);
                    TextView label=text(labels[index],12,false);label.setTextColor(UiTokens.secondary(host.night()));field.addView(label);
                    String value=index==5?format(item.optDouble("estimatedGrams"))+" g":format(n.optDouble(FoodAnalysisResult.LOCAL[index+1]))+(index==4?" mg":" g");
                    TextView number=text(value,17,true);number.setGravity(Gravity.CENTER);field.addView(number);line.addView(field,new LinearLayout.LayoutParams(0,-2,1));
                }content.addView(line);
                if(row==1){line.setTag("food_detail_macros_end");nutritionEnd=line;}
            }
            TextView tip=text("小贴士\n"+FoodAnalysisResult.tip(item),13,false);tip.setTag("food_detail_tip");tip.setPadding(0,dp(10),0,dp(8));
            LinearLayout.LayoutParams tipLp=new LinearLayout.LayoutParams(-1,-2);tipLp.topMargin=dp(12);content.addView(tip,tipLp);
            TextView reference=text(resultReference(item),11,false);reference.setTag("food_detail_reference");reference.setTextColor(UiTokens.secondary(host.night()));reference.setPadding(0,0,0,dp(16));content.addView(reference);
        }else{TextView pending=text("这张贴纸暂无营养数据，可配置视觉 API 后识别，或手动填写。",13,false);pending.setPadding(0,dp(12),0,dp(12));content.addView(pending);}
        String error=item.optString("error");if(!error.isEmpty())content.addView(text(error,12,false));
        TextView note=text("",13,false);note.setTag("food_detail_note");note.setPadding(0,dp(14),0,dp(14));content.addView(note);
        Runnable updateMealLabel=()->{
            mealPrefix.setText(DayFoodEntries.prefix(currentMeal[0]));
            mealPrefix.setContentDescription("餐次"+DayFoodEntries.mealTitle(currentMeal[0])+"，点击切换为"+DayFoodEntries.mealTitle(FoodMealAssignment.nextMeal(currentMeal[0])));
            JSONObject mealRecord=NutritionStore.meal(host.days(),date,currentMeal[0]);
            String remark=item.optString(FoodPhotos.NOTE,mealRecord==null?"":mealRecord.optString("text"));
            note.setText((item.has(FoodPhotos.NOTE)?"食物备注":"餐次备注")+"\n"+remark);
            note.setVisibility(remark.trim().isEmpty()?View.GONE:View.VISIBLE);
        };updateMealLabel.run();
        ScrollView scroll=new CompactDetailScroll(content,nutritionEnd);scroll.setTag("food_detail_scroll");
        scroll.setVerticalScrollBarEnabled(true);scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);scroll.addView(content);
        FrameLayout shell=new FrameLayout(a);shell.setTag("food_detail_shell");shell.addView(scroll,new FrameLayout.LayoutParams(-1,-2));
        AlertDialog dialog=builder().create();dialog.setView(shell,0,0,0,0);
        final boolean[] previewOpening={false};
        mealPrefix.setEnabled(!item.optString("id").isEmpty());
        mealPrefix.setOnClickListener(v->{
            if(!dialog.isShowing()||previewOpening[0]||a.isFinishing()||a.isDestroyed())return;
            String next=FoodMealAssignment.nextMeal(currentMeal[0]);
            if(!FoodAnalysisJobService.moveMeal(a,date,currentMeal[0],next,item.optString("id"))){message("餐次未能保存，请重新打开餐食详情后重试");return;}
            currentMeal[0]=next;host.reload();updateMealLabel.run();host.mealAssignmentChanged();
        });
        image.setOnClickListener(v->{
            if(previewOpening[0]||a.isFinishing()||a.isDestroyed())return;
            String preview=FoodPhotoPreview.file(a.getFilesDir(),angle,showBackground);
            if(preview.isEmpty()){message(showBackground?"图片文件已不存在":"贴纸暂不可用，可开启显示背景查看原照片");return;}
            previewOpening[0]=true;
            try{host.previewDetails(date,currentMeal[0],preview,()->dialog.isShowing()&&!a.isFinishing()&&!a.isDestroyed(),opened->{
                if(!dialog.isShowing())return;
                previewOpening[0]=false;
                if(opened)dialog.dismiss();else message("图片暂时无法打开，餐食详情已保留");
            });}
            catch(RuntimeException unavailable){
                // The exception message may contain a private filename. Log only its type.
                android.util.Log.w("EatRecord","Food detail preview unavailable: "+unavailable.getClass().getSimpleName());
                previewOpening[0]=false;message("图片暂时无法打开，餐食详情已保留");
            }
        });
        TextView edit=PaperComponents.button(a,"修改菜名、份量和营养",host.night(),v->{dialog.dismiss();edit(date,currentMeal[0],item);});edit.setTag("food_detail_edit");content.addView(edit);
        TextView more=PaperComponents.button(a,"更多操作",host.night(),v->{dialog.dismiss();actions(date,currentMeal[0],item);});more.setTag("food_detail_more");
        int accent=host.detailAccentColor();android.graphics.drawable.GradientDrawable moreBackground=new android.graphics.drawable.GradientDrawable();moreBackground.setColor(accent);moreBackground.setCornerRadius(dp(UiTokens.CONTROL_RADIUS));more.setBackground(moreBackground);
        double luminance=(.2126*linearColor(Color.red(accent))+.7152*linearColor(Color.green(accent))+.0722*linearColor(Color.blue(accent)));
        more.setTextColor(luminance>.32?UiTokens.ink(false):UiTokens.ink(true));
        LinearLayout.LayoutParams moreLp=new LinearLayout.LayoutParams(-1,-2);moreLp.topMargin=dp(12);content.addView(more,moreLp);
        TextView close=text("×",21,false);close.setTag("food_detail_close");close.setGravity(Gravity.CENTER);close.setContentDescription("关闭餐食详情");close.setOnClickListener(v->dialog.dismiss());
        FrameLayout.LayoutParams closeLp=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.TOP|Gravity.END);closeLp.topMargin=dp(4);closeLp.rightMargin=dp(4);shell.addView(close,closeLp);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d->image.release());dialog.show();PaperComponents.styleDialog(dialog,host.night());return dialog;
    }
    /** Each dialog owns its image. The shared queue retains files and weak targets only. */
    private static final class DetailImage extends ImageView {
        private static final android.os.Handler MAIN=new android.os.Handler(android.os.Looper.getMainLooper());
        private static final ThreadPoolExecutor LOADERS=new ThreadPoolExecutor(1,2,20,TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(16),work->{Thread thread=new Thread(work,"food-detail-image");thread.setDaemon(true);return thread;},
                new ThreadPoolExecutor.AbortPolicy());
        private final File original,cutout;
        private final boolean night;
        private final boolean showBackground;
        private final String border;
        private final int rotation;
        private final TextView loading;
        private Future<?> request;
        private Bitmap displayed;
        private int generation;
        private boolean released;
        DetailImage(Activity activity,File directory,JSONObject item,boolean night,String border,TextView loading){
            this(activity,directory,item,night,border,loading,false);
        }
        DetailImage(Activity activity,File directory,JSONObject item,boolean night,String border,TextView loading,boolean showBackground){
            super(activity);this.night=night;this.border=border;this.loading=loading;
            String source=item.optString("sourcePhoto"),sticker=item.optString("cutoutFile");
            this.showBackground=showBackground;
            original=NutritionStore.safeName(source)?new File(directory,source):null;
            cutout=NutritionStore.safeName(sticker)?new File(directory,sticker):null;
            rotation=NutritionStore.displayRotation(item);
        }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();if(!released)load();}
        @Override protected void onDetachedFromWindow(){clear();super.onDetachedFromWindow();}
        @Override protected void onConfigurationChanged(android.content.res.Configuration configuration){
            super.onConfigurationChanged(configuration);if(isAttachedToWindow()&&!released)load();
        }
        private void load(){
            clear();final int token=generation;
            loading.setText("正在加载图片…");loading.setVisibility(View.VISIBLE);
            final WeakReference<DetailImage> target=new WeakReference<>(this);
            final File source=original,sticker=cutout;final boolean dark=night,background=showBackground;final String style=border;final int angle=rotation;
            try{request=LOADERS.submit(()->{
                final Bitmap bitmap=prepare(source,sticker,dark,style,angle,background);
                if(!MAIN.post(()->{
                    DetailImage view=target.get();
                    if(view==null||view.released||!view.isAttachedToWindow()||view.generation!=token){recycle(bitmap);return;}
                    view.request=null;view.displayed=bitmap;view.setImageBitmap(bitmap);
                    view.loading.setText(bitmap == null ? (background ? "图片暂时无法显示" : "贴纸暂不可用") : "");
                    view.loading.setVisibility(bitmap==null?View.VISIBLE:View.GONE);
                }))recycle(bitmap);
            });}catch(java.util.concurrent.RejectedExecutionException busy){loading.setText("图片加载繁忙，请稍后重新打开");}
        }
        private static Bitmap prepare(File source,File sticker,boolean night,String style,int rotation,boolean background){
            Bitmap current=null;
            try{
                if(Thread.currentThread().isInterrupted())return null;
                current=background?FoodImageIO.decode(source,1024):null;
                boolean outlined=false;
                if(current==null&&sticker!=null){current=thumbnail(sticker);outlined=current!=null;}
                if(current!=null&&outlined&&!Thread.currentThread().isInterrupted()){
                    Bitmap bordered;
                    try{bordered=FoodStickerRenderer.create(current,Math.max(7,Math.max(current.getWidth(),current.getHeight())/40),style,night);}
                    catch(RuntimeException|OutOfMemoryError unavailable){bordered=current;}
                    if(bordered!=current)recycle(current);current=bordered;
                }
                if(Thread.currentThread().isInterrupted()){recycle(current);return null;}
                Bitmap rotated=FoodStickerRenderer.rotateDisplay(current,rotation);if(rotated!=current)recycle(current);return rotated;
            }catch(RuntimeException|OutOfMemoryError unavailable){recycle(current);return null;}
        }
        void release(){released=true;clear();}
        private void clear(){
            generation++;
            if(request!=null){request.cancel(true);if(request instanceof Runnable)LOADERS.remove((Runnable)request);request=null;}
            setImageDrawable(null);recycle(displayed);displayed=null;
        }
        private static void recycle(Bitmap bitmap){if(bitmap!=null&&!bitmap.isRecycled())bitmap.recycle();}
    }
    /** Select an existing original, then its saved cutout; never escape private media storage. */
    static String preferredPreviewFile(File files,JSONObject item){
        return FoodPhotoPreview.file(files,item,true);
    }
    /** First view is the photo and the complete macro grid; the rest stays in this same scroll. */
    private final class CompactDetailScroll extends ScrollView {
        private final LinearLayout content;
        private final View nutritionEnd;
        CompactDetailScroll(LinearLayout content,View nutritionEnd){
            super(FoodUi.this.a);this.content=content;this.nutritionEnd=nutritionEnd;
            setFillViewport(false);
        }
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            Rect visible=new Rect();a.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
            int available=visible.height()>0?visible.height():getResources().getDisplayMetrics().heightPixels;
            int limit=Math.max(dp(96),available-dp(64));
            if(MeasureSpec.getMode(heightSpec)!=MeasureSpec.UNSPECIFIED)limit=Math.min(limit,MeasureSpec.getSize(heightSpec));
            super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            int wanted=Math.min(getMeasuredHeight(),dp(480));
            if(nutritionEnd!=null){
                // The measured child heights are available before the first layout/pre-draw,
                // avoiding a full-height first frame and a visibly shrinking dialog.
                wanted=content.getPaddingTop();
                for(int i=0;i<content.getChildCount();i++){
                    View child=content.getChildAt(i);
                    if(child.getVisibility()==View.GONE)continue;
                    ViewGroup.LayoutParams raw=child.getLayoutParams();
                    if(raw instanceof ViewGroup.MarginLayoutParams){
                        ViewGroup.MarginLayoutParams margins=(ViewGroup.MarginLayoutParams)raw;
                        wanted+=margins.topMargin+margins.bottomMargin;
                    }
                    wanted+=child.getMeasuredHeight();
                    if(child==nutritionEnd)break;
                }
                wanted+=dp(12);
            }
            setMeasuredDimension(getMeasuredWidth(),Math.max(1,Math.min(limit,wanted)));
        }
    }
    /** Display-only provenance: never infer a missing model from today's API settings. */
    static String resultReference(JSONObject item){
        String model=FoodRecordText.modelName(item.optString("providerModel"));
        boolean edited=item.optBoolean("userEdited");
        String source=model.isEmpty()?"此记录未保留模型名称，数据仅供参考。":"数据由"+model+"生成，仅供参考。";
        if("offline".equals(item.optString("recognitionSource")))source=FoodRecordText.provenance(item);
        if(edited)source="当前数据含用户修正。\n"+source;
        else if(item.optDouble("confidence",1)<.55)source="建议核对：这份餐食识别把握较低。\n"+source;
        return source;
    }
    private static double linearColor(int channel){double value=channel/255.0;return value<=.04045?value/12.92:Math.pow((value+.055)/1.055,2.4);}
    enum Nutrient {
        CARBS("碳水", "carbsG", "g"),
        PROTEIN("蛋白质", "proteinG", "g"),
        FAT("脂肪", "fatG", "g"),
        FIBER("膳食纤维", "fiberG", "g"),
        SODIUM("钠", "sodiumMg", "mg");

        final String label, key, unit;

        Nutrient(String label, String key, String unit) {
            this.label = label;
            this.key = key;
            this.unit = unit;
        }

        String amount(JSONObject totals) {
            return totals.optInt("count") > 0 ? format(totals.optDouble(key)) + " " + unit : "—";
        }
    }

    private static boolean isToday(String date) {
        return HomeCalendarDates.key(Calendar.getInstance()).equals(date);
    }

    AlertDialog dayNutrients(String date) {
        JSONObject totals = NutritionStore.totals(host.days().optJSONObject(date));
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), 0, dp(24), 0);
        body.setTag("day_nutrients");
        TextView title = text(isToday(date) ? "今日营养" : "当日营养", 20, false);
        title.setIncludeFontPadding(false);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        body.addView(title, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (Nutrient nutrient : Nutrient.values()) {
            rows.addView(PaperComponents.nutrientRow(a, host.night(), nutrient.label, nutrient.amount(totals)),
                    new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout.LayoutParams table = new LinearLayout.LayoutParams(-1, -2);
        table.topMargin = table.bottomMargin = dp(2);
        body.addView(rows, table);

        AlertDialog dialog = builder().create();
        TextView done = text("完成", 15, false);
        done.setMinHeight(dp(48));
        done.setMinWidth(dp(56));
        done.setGravity(Gravity.TOP | Gravity.END);
        done.setIncludeFontPadding(false);
        // Share the whitespace with the 48dp touch target. Mirror the visible ink, including at small font sizes.
        Rect doneInk = nutrientTextBounds(done);
        int edge = dp(22);
        int inner = Math.max(dp(11), done.getMinHeight() - edge - doneInk.height());
        padNutrientText(title, nutrientTextBounds(title), edge, inner);
        padNutrientText(done, doneInk, inner, edge);
        done.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
        action.gravity = Gravity.END;
        body.addView(done, action);
        SummaryScroll scroll = new SummaryScroll();
        scroll.addView(body);
        dialog.setView(scroll, 0, 0, 0, 0);
        dialog.show();
        PaperComponents.styleDialog(dialog, host.night());
        return dialog;
    }

    private static Rect nutrientTextBounds(TextView label) {
        Rect ink = new Rect();
        String value = label.getText().toString();
        label.getPaint().getTextBounds(value, 0, value.length(), ink);
        return ink;
    }

    private static void padNutrientText(TextView label, Rect ink, int top, int bottom) {
        Paint.FontMetricsInt line = label.getPaint().getFontMetricsInt();
        label.setPadding(0, Math.max(0, top - (ink.top - line.ascent)),
                0, Math.max(0, bottom - (line.descent - ink.bottom)));
    }

    private static final int CALORIE_DIALOG_GAP_DP = 16;

    public AlertDialog dayCalories(String date) {
        CaloriePanel panel = new CaloriePanel(date);
        SummaryScroll scroll = new SummaryScroll();
        scroll.setTag("day_nutrition_scroll");
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(panel);
        AlertDialog dialog = builder().create();
        dialog.setView(scroll, 0, 0, 0, 0);
        TextView done = panel.done;
        done.setTag("day_nutrition_done");
        done.setMinHeight(dp(48));
        done.setGravity(Gravity.END | Gravity.TOP);
        done.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(-1, -2);
        doneParams.topMargin = dp(CALORIE_DIALOG_GAP_DP);
        panel.addView(done, doneParams);
        dialog.setOnDismissListener(d -> panel.close());
        dialog.show();
        PaperComponents.styleDialog(dialog, host.night());
        return dialog;
    }

    /** No draft target is written before explicit Save. */
    private final class CaloriePanel extends LinearLayout {
        final String date;
        final TextView energy, assessment, goalEntry, done;
        final LinearLayout summary, editor;
        final EditText goalInput;
        boolean editorOpen, closed;
        int editGeneration;

        CaloriePanel(String date) {
            super(a);
            this.date = date;
            setOrientation(LinearLayout.VERTICAL);
            setTag("day_nutrition_summary");
            setPadding(dp(24), dp(20), dp(24), dp(4));
            setFocusableInTouchMode(true);

            summary = new LinearLayout(a);
            summary.setOrientation(VERTICAL);
            addView(summary, new LayoutParams(-1, -2));
            TextView title = text(isToday(date) ? "今日热量" : "当日热量", 20, true);
            title.setTag("day_calorie_title");
            if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
            summary.addView(title, new LayoutParams(-1, -2));

            energy = text("", 30, true);
            energy.setTag("day_nutrition_energy");
            LayoutParams energyParams = new LayoutParams(-1, -2);
            energyParams.topMargin = dp(CALORIE_DIALOG_GAP_DP);
            summary.addView(energy, energyParams);

            assessment = text("", 12, false);
            assessment.setTag("day_calorie_assessment");
            assessment.setTextColor(UiTokens.secondary(host.night()));
            summary.addView(assessment, new LayoutParams(-1, -2));

            done = text("完成", 15, false);
            goalEntry = text("", 13, false);
            goalEntry.setTag("day_nutrition_goal");
            goalEntry.setMinHeight(dp(48));
            goalEntry.setGravity(Gravity.BOTTOM);
            goalEntry.setOnClickListener(v -> setEditorOpen(!editorOpen));
            addView(goalEntry, new LayoutParams(-1, -2));
            refreshGoalDisplay();

            editor = new LinearLayout(a);
            editor.setOrientation(LinearLayout.VERTICAL);
            editor.setTag("daily_calorie_goal_body");
            editor.setPadding(0, dp(8), 0, dp(14));
            editor.setVisibility(View.GONE);
            TextView hint = text("填写你自己的目标，留空可关闭。", 12, false);
            hint.setTextColor(UiTokens.secondary(host.night()));
            editor.addView(hint);
            goalInput = goalInput();
            editor.addView(goalInput, new LayoutParams(-1, -2));
            goalInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            goalInput.setOnEditorActionListener((view, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
                saveGoal();
                return true;
            });

            LinearLayout actions = new LinearLayout(a);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            TextView cancel = text("取消", 14, false);
            cancel.setTag("daily_calorie_goal_cancel");
            cancel.setGravity(Gravity.CENTER);
            cancel.setMinHeight(dp(48));
            cancel.setOnClickListener(v -> setEditorOpen(false));
            TextView save = PaperComponents.button(a, "保存", host.night(), v -> saveGoal());
            save.setTag("daily_calorie_goal_save");
            LayoutParams cancelParams = new LayoutParams(0, -2, 1);
            cancelParams.setMarginEnd(dp(8));
            actions.addView(cancel, cancelParams);
            actions.addView(save, new LayoutParams(0, -2, 1));
            LayoutParams actionsParams = new LayoutParams(-1, -2);
            actionsParams.topMargin = dp(6);
            editor.addView(actions, actionsParams);
            addView(editor, new LayoutParams(-1, -2));
        }

        boolean fitGoalEditor(int available) {
            // ScrollView measures its child without a height limit. A tall keyboard can
            // otherwise leave only the focused field visible and cover both actions.
            int fullHeight = dp(24) + summary.getMeasuredHeight() + goalEntry.getMeasuredHeight()
                    + editor.getMeasuredHeight();
            boolean compact = editorOpen && fullHeight > available;
            if (compact == (summary.getVisibility() == GONE)) return false;
            summary.setVisibility(compact ? GONE : VISIBLE);
            setPadding(dp(24), dp(compact ? 6 : 20), dp(24), dp(4));
            goalEntry.setGravity(compact ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
            if (editorOpen) goalEntry.setText(compact ? "每日热量目标  ⌃" : "收起目标设置  ⌃");
            return true;
        }

        void setEditorOpen(boolean open){
            if(closed||editorOpen==open)return;
            if(android.animation.ValueAnimator.areAnimatorsEnabled()&&isLaidOut()){
                android.transition.ChangeBounds change=new android.transition.ChangeBounds();change.setDuration(220);change.setInterpolator(UiTokens.motionEaseOut());android.transition.TransitionManager.beginDelayedTransition(this,change);
            }
            editorOpen=open;int generation=++editGeneration;
            done.setVisibility(open ? GONE : VISIBLE);
            if(open){
                int target=host.profile().optInt("dailyCalorieGoal");goalInput.setText(target>0?Integer.toString(target):"");goalInput.setError(null);editor.setVisibility(View.VISIBLE);goalEntry.setText("收起目标设置  ⌃");goalInput.requestFocus();goalInput.setSelection(goalInput.length());
                goalInput.post(()->{
                    if(closed||!editorOpen||generation!=editGeneration||!isAttachedToWindow())return;
                    // Reveal the field/actions without moving keyboard focus to the footer.
                    goalInput.requestRectangleOnScreen(new Rect(0,0,goalInput.getWidth(),goalInput.getHeight()+dp(62)),true);
                    android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE);if(ime!=null)ime.showSoftInput(goalInput,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                });
            }else{
                hideInput();editor.setVisibility(View.GONE);goalInput.setError(null);goalInput.setText("");refreshGoalDisplay();
            }
        }
        void saveGoal(){
            if(closed||!editorOpen||!isAttachedToWindow()||a.isFinishing()||a.isDestroyed())return;
            final int value;
            try{String entered=goalInput.getText().toString().trim();value=entered.isEmpty()?0:Integer.parseInt(entered);}
            catch(NumberFormatException invalid){goalInput.setError("目标无效，请填写300–10000 kcal，或留空");return;}
            if(value!=0&&(value<300||value>10000)){goalInput.setError("请填写300–10000 kcal，或留空");return;}
            if(!host.saveDailyGoal(value)){goalInput.setError("目标保存失败，请重试");return;}
            setEditorOpen(false);
        }
        void refreshGoalDisplay() {
            TodayCalories state = TodayCalories.from(host.days().optJSONObject(date),
                    host.profile().optInt("dailyCalorieGoal"));
            energy.setText(state.comparison());
            String spoken = state.pending ? "热量待补充" : state.calories + " 千卡";
            if (state.goal > 0) spoken += "，目标 " + state.goal + " 千卡";
            energy.setContentDescription(spoken);
            assessment.setText(assess(state));
            goalEntry.setText(state.goal > 0 ? "调整每日目标  ›" : "设置每日热量目标  ›");
        }

        private String assess(TodayCalories state) {
            if (state.pending) return "这天的热量还有待补充。";
            if (state.goal == 0) return "当前未设置每日热量目标。";
            if (state.calories > state.goal) return "已比目标多 " + (state.calories - state.goal) + " 千卡。";
            if (state.reached()) return "已达到设定的热量目标～";
            if (state.calories == 0) return "还没有记录热量，等你记下第一餐～";
            int percent = Math.round(state.progress() * 100);
            if (percent == 0) return "已记录热量还不到目标的 1%。";
            if (percent == 100) return "距离目标还差 " + (state.goal - state.calories) + " 千卡。";
            return "已记录热量约占目标的 " + percent + "%。";
        }

        void hideInput(){
            boolean ownsKeyboard=goalInput.hasFocus()&&goalInput.hasWindowFocus();android.os.IBinder token=goalInput.getWindowToken();goalInput.clearFocus();requestFocus();
            if(ownsKeyboard&&token!=null){android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE);if(ime!=null)ime.hideSoftInputFromWindow(token,0);}
        }
        void close(){if(closed)return;closed=true;editorOpen=false;editGeneration++;android.transition.TransitionManager.endTransitions(this);hideInput();goalInput.setOnEditorActionListener(null);goalInput.setText("");}
        @Override protected void onDetachedFromWindow(){close();super.onDetachedFromWindow();}
    }
    /** Content shrinks to its actual height, but stays scrollable above a real IME. */
    private final class SummaryScroll extends ScrollView {
        private final Rect visibleArea = new Rect();

        SummaryScroll(){super(a);setFillViewport(false);setOverScrollMode(View.OVER_SCROLL_NEVER);}

        @Override protected void onMeasure(int widthSpec,int heightSpec){
            int limit = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                    ? getResources().getDisplayMetrics().heightPixels : MeasureSpec.getSize(heightSpec);
            View panel = getChildAt(0);
            // The IME may resize the window before the dialog receives a smaller measure spec.
            if (isAttachedToWindow() && panel instanceof CaloriePanel && ((CaloriePanel) panel).editorOpen) {
                getWindowVisibleDisplayFrame(visibleArea);
                if (visibleArea.height() > 0) limit = Math.min(limit, visibleArea.height());
            }
            int bounded = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST);
            super.onMeasure(widthSpec, bounded);
            if (panel instanceof CaloriePanel && ((CaloriePanel) panel).fitGoalEditor(limit)) {
                super.onMeasure(widthSpec, bounded);
            }
        }
    }
    public static int displayCalories(JSONObject day){
        return NutritionStore.displayDayCalories(day);
    }
    private EditText goalInput(){
        // Keep the native focus underline, without the filled capsule used by standalone forms.
        EditText input=new EditText(a);input.setTag("daily_calorie_goal_input");input.setMinHeight(dp(48));
        input.setTextSize(AppTypography.sp(a,16));input.setTypeface(AppTypography.typeface(a,false));
        input.setTextColor(UiTokens.ink(host.night()));input.setHintTextColor(UiTokens.secondary(host.night()));
        input.setBackgroundTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused},{}},new int[]{UiTokens.ink(host.night()),UiTokens.line(host.night())}));
        input.setPadding(0,dp(10),0,dp(10));input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);input.setHint("不填则隐藏目标");input.setContentDescription("每日热量目标，千卡，留空关闭");
        input.setMinHeight(dp(48)); // setSingleLine/setInputType can reset TextView's pixel minimum to one line.
        return input;
    }
    public void addMealItems(LinearLayout parent,final String date,final String meal,JSONObject value){
        JSONArray items=value.optJSONArray("foodItems");if(items==null)return;
        for(int i=0;i<items.length();i++){
            final JSONObject item=items.optJSONObject(i);if(item==null)continue;
            LinearLayout card=PaperComponents.card(a,host.night());
            JSONObject cover=FoodPhotos.cover(item);
            String cutout=cover.optString("cutoutFile"),file=cutout.isEmpty()?cover.optString("sourcePhoto"):cutout;
            Bitmap bitmap=thumbnail(new File(a.getFilesDir(),file));
            if(bitmap!=null&&!cutout.isEmpty()){
                Bitmap original=bitmap;
                try{bitmap=FoodStickerRenderer.create(a,original,Math.max(7,Math.max(original.getWidth(),original.getHeight())/40));}
                catch(OutOfMemoryError ignored){bitmap=original;}
                if(bitmap!=original)original.recycle();
            }
            if(bitmap!=null){
                Bitmap rotated=FoodStickerRenderer.rotateDisplay(bitmap,NutritionStore.displayRotation(cover));
                if(rotated!=bitmap)bitmap.recycle();bitmap=rotated;
                final Bitmap displayed=bitmap;
                ImageView image=new ImageView(a);image.setImageBitmap(displayed);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setContentDescription(item.optString("dishName","食物照片"));
                image.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                    public void onViewAttachedToWindow(View view){}
                    public void onViewDetachedFromWindow(View view){image.setImageDrawable(null);displayed.recycle();}
                });
                card.addView(image,new LinearLayout.LayoutParams(-1,dp(152)));
                image.setOnClickListener(v->host.preview(date,meal,file));
            }
            boolean ready="completed".equals(item.optString("status"));
            card.addView(text(item.optString("dishName").isEmpty()?"食物贴纸":item.optString("dishName"),18,true));
            JSONObject n=item.optJSONObject("nutrients");
            if(ready&&n!=null){
                card.addView(text(format(n.optDouble("caloriesKcal"))+" kcal",24,true));
                card.addView(text("碳水 "+format(n.optDouble("carbsG"))+"g    蛋白质 "+format(n.optDouble("proteinG"))+"g    脂肪 "+format(n.optDouble("fatG"))+"g",13,false));
                card.addView(text("膳食纤维 "+format(n.optDouble("fiberG"))+"g · 钠 "+format(n.optDouble("sodiumMg"))+"mg",12,false));
                card.addView(text((item.optBoolean("userEdited")?"用户修正":"AI 估算")+" · "+item.optInt("estimatedGrams")+"g · "+item.optInt("calorieLow")+"–"+item.optInt("calorieHigh")+" kcal",12,false));
                if(!item.optBoolean("userEdited")&&item.optDouble("confidence")<.55){TextView warning=text("建议核对：这份餐食识别把握较低",13,true);warning.setTextColor(UiTokens.yellow());card.addView(warning);}
            }
            String status=item.optString("analysisStatus");
            if("pending".equals(status))card.addView(text("识别排队中 · 联网后会自动保存",12,false));
            if("cutting_out".equals(status))card.addView(text("正在本地抠图…",12,false));
            if("recognizing".equals(status))card.addView(text("正在识别菜品与营养…",12,false));
            if("needs_retry".equals(status))card.addView(text(item.optString("error","请重试"),12,false));
            if("waiting_api".equals(status)||"awaiting_consent".equals(status))card.addView(text("营养待设置 · 我 > 智能助手",12,false));
            if(!item.optString("cutoutError").isEmpty())card.addView(text(item.optString("cutoutError"),12,false));
            TextView action=text("查看餐食详情  ›",14,true);action.setMinHeight(dp(48));action.setGravity(Gravity.CENTER_VERTICAL);
            action.setOnClickListener(v->details(date,meal,item));card.addView(action);parent.addView(card);
        }
    }
    private void actions(String date,String meal,JSONObject item){
        String removal=FoodArrangement.merged(item)?"解除合并":"删除这份食物";
        builder().setTitle(item.optString("dishName","食物记录"))
            .setItems(new String[]{"为这份食物添照片","管理照片","识别信息","重新抠图","手动修整贴纸","查看估算依据",removal},(d,which)->{
                if(which==0){
                    host.addAngles(date,meal,item.optString("id"));
                }else if(which==1){
                    chooseAngle(date,item,false);
                }else if(which==2){
                    chooseAngle(date,item,true);
                }else if(which==3){
                    reprocess(date,meal,item,true);
                }else if(which==4){
                    String f=item.optString("cutoutFile");
                    final String output=f.isEmpty()?"food_cutout_manual_"+item.optString("id")+".png":f;
                    CutoutEditor.show(a,new File(a.getFilesDir(),item.optString("sourcePhoto")),new File(a.getFilesDir(),output),item.optJSONArray("cutoutRect"),host.night(),
                            ()->FoodAnalysisJobService.cutoutEditCurrent(a,date,meal,item.optString("sourcePhoto"),item),bounds->{
                        if(!FoodAnalysisJobService.saveCutout(a,date,meal,item.optString("sourcePhoto"),output,bounds,item.optString("id")))message("记录已变更，贴纸未写入；请重新打开后编辑");
                        host.reload();host.refresh();
                    });
                }else if(which==5){
                    builder().setTitle("AI 估算依据").setMessage(FoodRecordText.estimateNotes(item)).setPositiveButton("知道了",null).show();
                }else{
                    confirmRemove(date,item,"");
                }
            }).show();
    }

    private void chooseAngle(String date, JSONObject snapshot, boolean forEstimate){
        String id=snapshot.optString("id");
        host.reload();
        String meal=FoodPhotos.mealFor(host.days(),date,id);
        JSONObject item=NutritionStore.find(NutritionStore.meal(host.days(),date,meal),id);
        List<JSONObject> photos=FoodPhotos.all(item);
        if(photos.isEmpty()){message("这份食物暂时没有照片");return;}
        JSONObject cover=FoodPhotos.cover(item);
        String[] names=new String[photos.size()];
        for(int i=0;i<photos.size();i++) names[i]="第 "+(i+1)+" 张"+(photos.get(i)==cover?" · 封面":"");
        builder().setTitle(forEstimate?"选择估算参考照片":"管理照片").setItems(names,(d,which)->{
            JSONObject angle=photos.get(which);
            if(forEstimate)confirmEstimate(date,meal,item,angle);
            else manageAngle(date,meal,item,angle,names[which]);
        }).setNegativeButton("取消",null).show();
    }

    private void manageAngle(String date,String meal,JSONObject item,JSONObject angle,String title){
        String source=angle.optString("sourcePhoto"), id=item.optString("id");
        String address=NutritionStore.safeName(source)?source:angle.optString("cutoutFile");
        List<String> actions=new ArrayList<>();
        List<Runnable> handlers=new ArrayList<>();
        actions.add("放大查看");handlers.add(()->host.preview(date,meal,address));
        if(angle!=FoodPhotos.cover(item)){
            actions.add("设为封面");
            handlers.add(()->photoChange(FoodPhotoTransactions.setCover(a,date,id,address),"已设为封面"));
        }
        actions.add("向左旋转");
        handlers.add(()->photoChange(NutritionStore.rotateDisplayLeft(a,date,meal,id,address),"照片已旋转"));
        actions.add("用这张照片重新估算");
        handlers.add(()->confirmEstimate(date,meal,item,angle));
        if(FoodPhotos.all(item).size()>1&&(!FoodArrangement.merged(item)||FoodArrangement.canRemoveAngle(item,angle))){
            actions.add("从这份食物移除");
            handlers.add(()->confirmRemove(date,item,address));
        }
        builder().setTitle(title).setItems(actions.toArray(new String[0]),(d,which)->handlers.get(which).run())
                .setNegativeButton("返回",(d,w)->chooseAngle(date,item,false)).show();
    }

    private void confirmEstimate(String date,String meal,JSONObject item,JSONObject angle){
        String source=angle.optString("sourcePhoto");
        if(!NutritionStore.safeName(source)||!new File(a.getFilesDir(),source).isFile()){message("参考原图暂不可用");return;}
        builder().setTitle("重新估算这份食物？")
                .setMessage("将使用这张原图和已修正的菜名估算营养。已授权的视觉 API 可能产生费用。核对并应用后，才会更新记录。")
                .setNegativeButton("取消",null)
                .setPositiveButton("开始估算",(d,w)->host.estimateAngle(date,meal,item.optString("id"),source)).show();
    }

    private void confirmRemove(String date,JSONObject item,String angle){
        if(angle.isEmpty()&&FoodArrangement.merged(item)){confirmSplit(date,item);return;}
        builder().setTitle(angle.isEmpty()?"删除这份食物？":"移除这张照片？")
                .setMessage(angle.isEmpty()?"这份食物和所有照片将一起移入回收站。":"这张照片将移入回收站，食物和热量继续保留。")
                .setNegativeButton("取消",null)
                .setPositiveButton("移入回收站",(d,w)->photoChange(FoodPhotoTransactions.recycle(a,date,item.optString("id"),angle),"已移入回收站"))
                .show();
    }

    void confirmSplit(String date,JSONObject item){
        JSONArray origins=item.optJSONArray(FoodArrangement.ORIGINS);
        boolean legacy=origins==null||origins.length()==0;
        String description=legacy?"会分开照片，旧版合并时未保留的热量会留空。":"会拆回各份食物，恢复原来的份量和热量。";
        builder().setTitle("解除合并？").setMessage(description)
                .setNegativeButton("取消",null)
                .setPositiveButton("解除合并",(d,w)->photoChange(
                        FoodPhotoTransactions.split(a,date,item.optString("id")),"已解除合并"))
                .show();
    }

    private void photoChange(boolean changed,String success){
        if(!changed){message("记录已变更或保存失败，请重新打开后重试");return;}
        host.reload();host.mealAssignmentChanged();host.refresh();message(success);
    }
    private void reprocess(String date,String meal,JSONObject item,boolean cutoutOnly){
        String source=item.optString("sourcePhoto");
        boolean accepted=cutoutOnly?FoodAnalysisJobService.enqueueCutout(a,date,meal,source,item.optString("id")):FoodAnalysisJobService.enqueueNutrition(a,date,meal,source,item.optString("id"));
        if(!accepted){message("暂时无法重新处理，请确认原图和记录仍在");return;}
        host.reload();host.refresh();host.processing(date,meal,source);
    }
    private void edit(String date,String meal,JSONObject item){
        LinearLayout box=new LinearLayout(a);box.setOrientation(1);box.setPadding(dp(20),0,dp(20),0);
        ScrollView scroll=new ScrollView(a);scroll.addView(box);
        String[] labels={"菜名","份量 g","热量 kcal","碳水 g","蛋白质 g","脂肪 g","纤维 g","钠 mg"};
        box.addView(text("只修改份量时，营养值会按重量比例调整；也可以直接填写营养值。",12,false));
        EditText[] inputs=new EditText[8];JSONObject old=item.optJSONObject("nutrients");
        for(int i=0;i<inputs.length;i++){
            box.addView(text(labels[i],13,false));EditText in=PaperComponents.input(a,host.night());
            if(i>0)in.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            String value=i==0?item.optString("dishName"):i==1?(item.has("estimatedGrams")?format(item.optDouble("estimatedGrams")):""):old==null?"":format(old.optDouble(FoodAnalysisResult.LOCAL[i-2]));
            in.setText(value);inputs[i]=in;box.addView(in);
        }
        AlertDialog dialog=builder().setTitle("修正食物记录").setView(scroll)
            .setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            try{
                String name=inputs[0].getText().toString().trim();if(name.isEmpty()||name.length()>100)throw new Exception();
                String weight=inputs[1].getText().toString().trim();double grams=weight.isEmpty()?0:Double.parseDouble(weight);if(!weight.isEmpty()&&(!FoodAnalysisResult.finite(grams)||grams<=0||grams>10000))throw new Exception();
                JSONObject changed=new JSONObject(item.toString()), n=new JSONObject();
                boolean supplied=false;for(int i=2;i<8;i++)supplied|=inputs[i].getText().toString().trim().length()>0;
                changed.put("dishName",name).put("userEdited",true).put("analysisId",UUID.randomUUID().toString());
                if(grams>0)changed.put("estimatedGrams",grams);
                if(supplied){
                if(grams<=0)throw new Exception();
                boolean nutritionUntouched=old!=null;
                for(int i=0;i<6&&nutritionUntouched;i++)nutritionUntouched=Math.abs(Double.parseDouble(inputs[i+2].getText().toString())-old.optDouble(FoodAnalysisResult.LOCAL[i]))<.051;
                double ratio=nutritionUntouched&&item.optDouble("estimatedGrams")>0?grams/item.optDouble("estimatedGrams"):1;
                for(int i=0;i<6;i++){double x=Double.parseDouble(inputs[i+2].getText().toString());if(!FoodAnalysisResult.finite(x)||x<0||x>(i==5?100000:i==0?20000:5000))throw new Exception();n.put(FoodAnalysisResult.LOCAL[i],x);}
                if(ratio!=1)for(String key:FoodAnalysisResult.LOCAL)n.put(key,Math.round(n.getDouble(key)*ratio*10)/10.0);
                for(int i=0;i<6;i++)FoodAnalysisResult.number(n,FoodAnalysisResult.LOCAL[i],0,i==5?100000:i==0?20000:5000);
                changed.put("dishName",name).put("estimatedGrams",grams).put("nutrients",n).put("status","completed")
                    .put("analysisStatus","completed").put("userEdited",true).put("analysisId",UUID.randomUUID().toString())
                    .put("calorieLow",n.getDouble("caloriesKcal")).put("calorieHigh",n.getDouble("caloriesKcal"));
                }else{changed.remove("nutrients");changed.remove("calorieLow");changed.remove("calorieHigh");changed.put("status","pending").put("analysisStatus","edited");}
                if(!FoodAnalysisJobService.saveNutritionEdit(a,date,meal,item.optString("sourcePhoto"),changed))throw new Exception();dialog.dismiss();host.reload();host.refresh();
            }catch(Exception e){message("请检查菜名、份量和营养数值");}
        }));dialog.show();PaperComponents.styleDialog(dialog,host.night());
    }
    public void disableNutrition(){host.recognitionEnabled(false);message("已关闭自动营养识别，本地抠图仍可用");}

    public void recognizeSavedPhotos(){
        if(!FoodAnalysisJobService.enabled(host.profile())){host.recognition();return;}
        if(!FoodAnalysisJobService.configured(a,host.profile())){host.recognition();return;}
        AlertDialog dialog=builder().setTitle("识别已保存食物图片？")
            .setMessage("会将尚无识别结果的食物图片发送至你配置的视觉 API，可能产生费用。已有有效结果不会重复调用，不会重新抠图或覆盖已修正的营养。")
            .setNegativeButton("取消",null).setPositiveButton("开始识别",(d,w)->retryAll()).create();
        dialog.show();PaperComponents.styleDialog(dialog,host.night());
    }
    public void enableNutrition(){
        host.recognition();
    }
    private void retryAll(){
        if(!FoodAnalysisJobService.enabled(host.profile())){message("请先开启自动识别");return;}
        JSONArray dates=host.days().names();int count=0;
        for(int d=0;dates!=null&&d<dates.length();d++)for(String key:NutritionStore.MEALS){
            JSONObject meal=NutritionStore.meal(host.days(),dates.optString(d),key);JSONArray photos=meal==null?null:meal.optJSONArray("photos");
            Set<String> sources=new LinkedHashSet<>();
            for(int i=0;photos!=null&&i<photos.length();i++)sources.add(photos.optString(i));
            JSONArray foods=meal==null?null:meal.optJSONArray("foodItems");
            for(int i=0;foods!=null&&i<foods.length();i++){JSONObject food=foods.optJSONObject(i);if(food!=null)sources.add(food.optString("sourcePhoto"));}
            for(String source:sources)if(NutritionStore.safeName(source)){FoodAnalysisJobService.enqueue(a,dates.optString(d),key,source,false);count++;}
        }host.reload();host.refresh();message("已检查 "+count+" 张照片，已有结果不会重复调用");
    }
    public void weekly(String endDate){
        a.startActivity(new Intent(a,FoodWeeklyActivity.class).putExtra("date",endDate));
    }
    void thisWeek(){
        a.startActivity(new Intent(a, FoodWeeklyActivity.class).putExtra(FoodWeeklyActivity.CALENDAR_WEEK, true));
    }
    static Bitmap thumbnail(File file){
        return FoodImageIO.decode(file,768);
    }
    static String format(double n){return n==Math.rint(n)?""+(long)n:String.format(Locale.CHINA,"%.1f",n);}
}
