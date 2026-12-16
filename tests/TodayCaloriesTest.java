package com.eatrecord.app;

import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class TodayCaloriesTest {
    public static void main(String[] args) throws Exception {
        TodayCalories empty = TodayCalories.from(null, 600);
        check("0 / 600 kcal".equals(empty.amount()) && empty.progress() == 0f && !empty.reached(), "empty day");
        JSONObject pendingFood = new JSONObject().put("id", "pending").put("dishName", "汤");
        JSONObject meal = new JSONObject().put("foodItems", new JSONArray().put(pendingFood));
        JSONObject diary = new JSONObject().put("lunch", meal);
        TodayCalories pending = TodayCalories.from(diary, 600);
        check("— / 600 kcal".equals(pending.amount()) && pending.pending && !pending.reached(), "unknown energy");

        pendingFood.put("status", "completed").put("nutrients", new JSONObject().put("caloriesKcal", 420));
        TodayCalories partial = TodayCalories.from(diary, 600);
        check(partial.calories == 420 && Math.abs(partial.progress() - .7f) < .0001f && !partial.reached(), "partial progress");
        check(TodayCalories.from(diary, 420).reached(), "an equal total reaches the goal");
        TodayCalories above = TodayCalories.from(diary, 400);
        check(above.reached() && above.progress() == 1f && above.calories == 420, "clamp the bar without hiding the actual total");
        check("420 kcal".equals(TodayCalories.from(diary, 0).amount()) &&
                !TodayCalories.from(diary, 0).reached(), "no goal");

        diary.put("manualCaloriesOverride", true).put("manualCaloriesTotal", 550);
        String original = diary.toString();
        check(TodayCalories.from(diary, 550).reached() && TodayCalories.from(diary, 600).calories == 550,
                "use the same manual total as the diary");
        check(original.equals(diary.toString()), "formatting preserves diary data");

        int previous = -1;
        Set<String> messages = new HashSet<>();
        for (int i = 0; i < 120; i++) {
            int next = TodayEmptyGreeting.nextIndex(previous);
            TodayEmptyGreeting greeting = TodayEmptyGreeting.at(next);
            check(next != previous && !greeting.message.isEmpty() && !greeting.message.contains("\n"),
                    "adjacent openings get different single-line greetings");
            messages.add(greeting.message);
            previous = next;
        }
        check(messages.size() > 1, "greetings have multiple messages");
        System.out.println("PASS Today calorie progress, unknown vs zero, manual totals, and non-repeating greetings");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
