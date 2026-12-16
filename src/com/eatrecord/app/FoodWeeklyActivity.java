package com.eatrecord.app;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Read-only nutrition report. Missing days remain gaps in either reporting range. */
public final class FoodWeeklyActivity extends Activity {
    static final String CALENDAR_WEEK = "calendarWeek";
    private final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    private final SimpleDateFormat shortDate = new SimpleDateFormat("M月d日", Locale.CHINA);
    private static final String[] WEEKDAYS = {"日", "一", "二", "三", "四", "五", "六"};
    private Calendar end;
    private boolean night, calendarWeek;
    private String diary;
    private Map<String, int[]> spans;
    private JSONObject legacyDays;

    private int dp(float value) { return PaperComponents.dp(this, value); }

    private TextView text(String value, float size, boolean bold) {
        return PaperComponents.text(this, value, size, UiTokens.ink(night), bold);
    }

    private TextView secondary(String value) {
        return PaperComponents.text(this, value, 13, UiTokens.secondary(night), false);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        calendarWeek = state == null ? getIntent().getBooleanExtra(CALENDAR_WEEK, false) : state.getBoolean(CALENDAR_WEEK);
        String date = state == null ? getIntent().getStringExtra("date") : state.getString("date");
        end = Calendar.getInstance();
        if (date != null) {
            try { end.setTime(format.parse(date)); }
            catch (java.text.ParseException ignored) { }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        Calendar today = Calendar.getInstance();
        if ((calendarWeek && !getIntent().hasExtra("date")) || end.after(today)) end = today;
        SharedPreferences prefs = getSharedPreferences(NutritionStore.PREFS, 0);
        JSONObject profile = NutritionStore.read(prefs, NutritionStore.PROFILE);
        UiTokens.configure(profile.optString("decoration", "yellow"));
        night = AppearanceMode.isNight(profile, (android.content.res.Resources.getSystem().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        setTheme(night ? R.style.AppNightTheme : R.style.AppDayTheme);
        getWindow().setStatusBarColor(UiTokens.paper(night));
        getWindow().setNavigationBarColor(UiTokens.paper(night));
        getWindow().getDecorView().setSystemUiVisibility(night ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        String raw = prefs.getString(NutritionStore.DAYS, "{}");
        if (!raw.equals(diary)) {
            diary = raw;
            spans = DiaryJson.valueSpans(diary);
            legacyDays = spans == null ? NutritionStore.read(prefs, NutritionStore.DAYS) : null;
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("date", format.format(end.getTime()));
        out.putBoolean(CALENDAR_WEEK, calendarWeek);
    }

    /** Only decode the displayed dates. Keep the old full-object reader for legacy JSON. */
    private JSONObject readDay(String key) {
        try {
            if (legacyDays != null) return legacyDays.optJSONObject(key);
            int[] bounds = spans.get(key);
            return bounds == null ? null : new JSONObject(diary.substring(bounds[0], bounds[1]));
        } catch (JSONException invalid) {
            return null;
        }
    }

    private final class Report {
        final String[] weekdays = new String[7], dates = new String[7], labels = new String[7];
        final int[] calories = new int[7];
        final boolean[] present = new boolean[7];
        final FoodUi.Nutrient[] nutrients = FoodUi.Nutrient.values();
        final double[] sums = new double[nutrients.length];
        final int span;
        int recorded, macroDays, total;

        Report() {
            Calendar first = calendarWeek ? HomeCalendarDates.monday(end) : HomeCalendarDates.day(end);
            if (!calendarWeek) first.add(Calendar.DATE, -6);
            span = calendarWeek ? ((end.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1 : 7;
            Calendar cursor = first;
            for (int i = 0; i < 7; i++, cursor.add(Calendar.DATE, 1)) {
                weekdays[i] = WEEKDAYS[cursor.get(Calendar.DAY_OF_WEEK) - 1];
                dates[i] = Integer.toString(cursor.get(Calendar.DAY_OF_MONTH));
                labels[i] = shortDate.format(cursor.getTime());
                if (i >= span) continue;
                JSONObject day = readDay(format.format(cursor.getTime()));
                if (day == null) continue;
                JSONObject totals = NutritionStore.totals(day);
                boolean measured = totals.optInt("count") > 0;
                present[i] = measured || day.optBoolean("manualCaloriesOverride") || day.optInt("calories") > 0;
                if (present[i]) {
                    calories[i] = FoodUi.displayCalories(day);
                    total += calories[i];
                    recorded++;
                }
                if (measured) {
                    macroDays++;
                    for (int j = 0; j < nutrients.length; j++) sums[j] += totals.optDouble(nutrients[j].key, 0);
                }
            }
        }
    }

    private void render() {
        Report report = new Report();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTokens.paper(night));
        if (android.os.Build.VERSION.SDK_INT >= 29) root.setForceDarkAllowed(false);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(8), dp(20), 0);
        header.addView(arrow("‹", "返回", v -> finish()), new LinearLayout.LayoutParams(dp(48), dp(48)));
        header.addView(text("这一周的味道", 22, true), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = new LinearLayout(this);
        page.setTag("weekly_cards");
        page.setOrientation(LinearLayout.VERTICAL);
        int space = dp(UiTokens.CARD_GAP);
        page.setPadding(space, 0, space, space);
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));

        addOverview(page, report);
        addTrend(page, report);
        addNutrients(page, report);
        if (report.recorded > 0) addDays(page, report);
        setContentView(root);
        root.requestApplyInsets();
    }

    private TextView arrow(String glyph, String description, View.OnClickListener action) {
        TextView button = text(glyph, 30, false);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(description);
        button.setOnClickListener(action);
        return button;
    }

    private LinearLayout card(LinearLayout page, String tag) {
        LinearLayout box = PaperComponents.card(this, night);
        box.setTag(tag);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) box.getLayoutParams();
        params.topMargin = dp(UiTokens.CARD_GAP);
        page.addView(box, params);
        return box;
    }

    private View range(Report report) {
        String label = report.labels[0];
        if (report.span > 1) label += " — " + report.labels[report.span - 1];
        TextView dates = secondary(label);
        if (calendarWeek) return dates;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(arrow("‹", "前七天", v -> moveWeek(-7)), new LinearLayout.LayoutParams(dp(48), dp(48)));
        dates.setGravity(Gravity.CENTER);
        row.addView(dates, new LinearLayout.LayoutParams(0, -2, 1));
        TextView next = arrow("›", "后七天", v -> moveWeek(7));
        next.setEnabled(format.format(end.getTime()).compareTo(format.format(new Date())) < 0);
        next.setAlpha(next.isEnabled() ? 1f : .25f);
        row.addView(next, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return row;
    }

    private void moveWeek(int days) {
        end.add(Calendar.DATE, days);
        if (end.after(Calendar.getInstance())) end = Calendar.getInstance();
        render();
    }

    private void addOverview(LinearLayout page, Report report) {
        LinearLayout box = card(page, "weekly_overview");
        ((android.graphics.drawable.GradientDrawable) box.getBackground()).setColor(UiTokens.softSurface(night));
        box.addView(range(report), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        if (report.recorded == 0) {
            TextView title = text("本周暂无营养数据", 19, true);
            title.setTag("weekly_empty");
            body.addView(title);
        } else {
            body.addView(secondary(calendarWeek ? "本周已记录热量" : "记录日平均热量"));
            long value = calendarWeek ? report.total : Math.round(report.total / (double) report.recorded);
            body.addView(text(value + " kcal", 26, true));
        }
        line.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        View bowl = PaperComponents.steamingBowl(this, night);
        bowl.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(bowl, new LinearLayout.LayoutParams(dp(66), dp(54)));
        line.setPadding(0, dp(6), 0, dp(6));
        box.addView(line, new LinearLayout.LayoutParams(-1, -2));
        String hint = report.recorded == 0 ? "拍照识别或手填热量，记下第一餐吧。"
                : "已记录 " + report.recorded + " / " + report.span + " 天";
        box.addView(secondary(hint));
    }

    private void addTrend(LinearLayout page, Report report) {
        LinearLayout box = card(page, "weekly_trend");
        String title = calendarWeek ? "本周热量趋势" : "七日热量趋势";
        box.addView(text(title, 17, true));
        Trend trend = new Trend(report, title);
        LinearLayout.LayoutParams chart = new LinearLayout.LayoutParams(-1, dp(120));
        chart.topMargin = dp(12);
        box.addView(trend, chart);
    }

    private void addNutrients(LinearLayout page, Report report) {
        LinearLayout box = card(page, "weekly_nutrients");
        TextView title = text(calendarWeek ? "本周营养合计" : "日均营养素", 17, true);
        title.setPadding(0, 0, 0, dp(8));
        box.addView(title);
        for (int i = 0; i < report.nutrients.length; i++) {
            FoodUi.Nutrient nutrient = report.nutrients[i];
            String amount = "—";
            if (report.macroDays > 0) {
                double value = calendarWeek ? report.sums[i] : report.sums[i] / report.macroDays;
                amount = FoodUi.format(value) + " " + nutrient.unit;
            }
            LinearLayout row = PaperComponents.nutrientRow(this, night, nutrient.label, amount);
            row.setTag("weekly_" + nutrient.key);
            box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (report.recorded > 0) {
            String hint = report.macroDays == 0 ? "已记录热量，餐食营养成分待补充。"
                    : "按 " + report.macroDays + " 天的营养记录统计，识别值为估算。";
            TextView note = secondary(hint);
            note.setPadding(0, dp(8), 0, 0);
            box.addView(note);
        }
    }

    private void addDays(LinearLayout page, Report report) {
        LinearLayout box = card(page, "weekly_days");
        TextView title = text("每日记录", 17, true);
        title.setPadding(0, 0, 0, dp(8));
        box.addView(title);
        for (int i = 0; i < report.span; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));
            row.addView(text(report.labels[i] + " · 周" + report.weekdays[i], 14, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(report.present[i] ? text(report.calories[i] + " kcal", 15, true) : secondary("未记录"));
            box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        TextView note = secondary("仅汇总已记录的餐食，手填热量优先。");
        note.setPadding(0, dp(8), 0, 0);
        box.addView(note);
    }

    private final class Trend extends View {
        private final Report report;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float maximum;
        private final int trackColor, barColor;

        Trend(Report report, String title) {
            super(FoodWeeklyActivity.this);
            this.report = report;
            paint.setTypeface(AppTypography.typeface(getContext(), false));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(12));
            barColor = UiTokens.bottomBarAccent(night, UiTokens.navLensTint());
            trackColor = UiTokens.line(night);
            int highest = 1;
            StringBuilder description = new StringBuilder(title);
            for (int i = 0; i < report.span; i++) {
                highest = Math.max(highest, report.calories[i]);
                description.append("。").append(report.labels[i]).append("，")
                        .append(report.present[i] ? report.calories[i] + " 千卡" : "未记录");
            }
            maximum = highest;
            setContentDescription(description);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        @Override protected void onDraw(Canvas canvas) {
            float cell = getWidth() / 7f;
            float bottom = getHeight() - dp(44);
            float radius = Math.min(dp(9), cell * .29f);
            for (int i = 0; i < 7; i++) {
                float x = (i + .5f) * cell;
                boolean future = i >= report.span;
                paint.setColor(trackColor);
                paint.setAlpha(future ? 50 : 115);
                canvas.drawRoundRect(x - radius, 0, x + radius, bottom, radius, radius, paint);
                if (report.present[i]) {
                    float height = Math.max(dp(3), bottom * report.calories[i] / maximum);
                    paint.setColor(barColor);
                    canvas.drawRoundRect(x - radius, bottom - height, x + radius, bottom, radius, radius, paint);
                } else if (!future) {
                    paint.setColor(UiTokens.secondary(night));
                    paint.setAlpha(100);
                    paint.setStrokeWidth(dp(1));
                    canvas.drawLine(x - dp(3), bottom / 2, x + dp(3), bottom / 2, paint);
                }
                paint.setColor(UiTokens.secondary(night));
                if (future) paint.setAlpha(100);
                canvas.drawText(report.weekdays[i], x, bottom + dp(20), paint);
                paint.setColor(UiTokens.ink(night));
                if (future) paint.setAlpha(100);
                canvas.drawText(report.dates[i], x, bottom + dp(39), paint);
            }
        }
    }
}
