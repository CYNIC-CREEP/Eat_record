package com.eatrecord.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class FoodPhotoPreview {
    static final String SHOW_BACKGROUND = "foodPhotoBackground";
    private FoodPhotoPreview() { }

    static boolean showBackground(JSONObject profile) {
        return profile != null && profile.optBoolean(SHOW_BACKGROUND, false);
    }

    static String file(File directory, JSONObject food, boolean background) {
        if (directory == null || food == null) return "";
        if (background) {
            String original = food.optString("sourcePhoto");
            if (exists(directory, original)) return original;
        }
        String cutout = food.optString("cutoutFile");
        return exists(directory, cutout) ? cutout : "";
    }

    static String resolve(File directory, JSONObject meal, String requested, boolean background) {
        JSONObject food = NutritionStore.findByMedia(meal, requested);
        if (food != null) return file(directory, FoodPhotos.angle(food, requested), background);
        if (!exists(directory, requested)) return "";
        return background || NutritionStore.contains(meal == null ? null : meal.optJSONArray("stickers"), requested)
                ? requested : "";
    }

    static List<String> files(File directory, JSONObject meal, boolean background, boolean includePlainPhotos) {
        List<String> result = new ArrayList<>();
        if (meal == null) return result;
        Map<String, JSONObject> owners = new HashMap<>();
        JSONArray foods = meal.optJSONArray("foodItems");
        for (int index = 0; foods != null && index < foods.length(); index++) {
            JSONObject food = foods.optJSONObject(index);
            if (food == null) continue;
            for (String name : FoodPhotos.media(food)) owners.put(name, food);
        }
        for (String key : new String[]{"photos", "stickers"}) {
            JSONArray media = meal.optJSONArray(key);
            for (int index = 0; media != null && index < media.length(); index++) {
                String name = media.optString(index);
                JSONObject owner = owners.get(name);
                if (owner != null) name = file(directory, FoodPhotos.cover(owner), background);
                else if (!includePlainPhotos && !"stickers".equals(key)) name = "";
                add(directory, result, name);
            }
        }
        for (int index = 0; foods != null && index < foods.length(); index++) {
            add(directory, result, file(directory, FoodPhotos.cover(foods.optJSONObject(index)), background));
        }
        return result;
    }

    static List<String> groupFiles(File directory, JSONObject food, boolean background) {
        List<String> result = new ArrayList<>();
        for (JSONObject photo : FoodPhotos.all(food)) add(directory, result, file(directory, photo, background));
        return result;
    }

    private static void add(File directory, List<String> result, String name) {
        if (exists(directory, name) && !result.contains(name)) result.add(name);
    }

    private static boolean exists(File directory, String name) {
        return directory != null && NutritionStore.safeName(name) && new File(directory, name).isFile();
    }
}
