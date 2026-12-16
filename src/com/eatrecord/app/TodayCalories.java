package com.eatrecord.app;

import org.json.JSONObject;

/** Read-only daily total and progress shared by the calorie strip's text and bar. */
final class TodayCalories {
    final int calories;
    final int goal;
    final boolean pending;

    private TodayCalories(int calories, int goal, boolean pending) {
        this.calories = calories;
        this.goal = goal;
        this.pending = pending;
    }

    static TodayCalories from(JSONObject day, int goal) {
        int calories = NutritionStore.displayDayCalories(day);
        boolean known = calories > 0 || day != null &&
                (day.optBoolean("manualCaloriesOverride") || NutritionStore.totals(day).optInt("count") > 0);
        return new TodayCalories(calories, Math.max(0, goal), !known && !DayFoodEntries.collect(day).isEmpty());
    }

    boolean reached() {
        return goal > 0 && !pending && calories >= goal;
    }

    float progress() {
        return goal > 0 && !pending ? Math.min(1f, (float) calories / goal) : 0f;
    }

    String comparison() {
        return (pending ? "—" : Integer.toString(calories)) + (goal > 0 ? " / " + goal : "");
    }

    String amount() {
        return comparison() + " kcal";
    }
}
