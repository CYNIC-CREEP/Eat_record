package com.eatrecord.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Each confirmed food keeps its original media fields for old diaries and backups. */
final class FoodPhotos {
    static final String EXTRA = "photoAngles", COVER = "coverPhoto", NOTE = "foodNote";
    static final String ADD_TO = "attachToFoodId", REVIEW_FOR = "reviewFoodId";
    static final String REFERENCE = "referencePhoto", BASE_ANALYSIS = "baseAnalysisId";
    private static final String[] MEDIA_FIELDS = {
        "sourcePhoto", "imageHash", "cutoutFile", "cutoutRect", "cutoutModel", "cutoutFallback",
        "cutoutError", "cutoutEdited", "cutoutUserEdited", "cutoutEditedAt", "displayRotation"
    };
    private static final String[] ESTIMATE_FIELDS = {
        "dishName", "status", "analysisStatus", "nutrients", "estimatedGrams", "confidence",
        "components", "calorieLow", "calorieHigh", "assumptions", "schemaVersion", "analyzedAt",
        "error", "userEdited", "dishNameUserEdited", "dishNameHint", "nutritionBasedOnName",
        "recognitionSource", "analysisSource", "providerModel", "recognitionMs", "nameLatencyMs", "calorieLatencyMs", "queueWaitMs",
        "nutritionReferencePhoto"
    };

    private FoodPhotos() { }

    static List<JSONObject> all(JSONObject food) {
        List<JSONObject> photos = new ArrayList<>();
        if (food == null) return photos;
        Set<String> sources = new LinkedHashSet<>();
        if (addSource(sources, food) || NutritionStore.safeName(food.optString("cutoutFile"))) photos.add(food);
        JSONArray other = food.optJSONArray(EXTRA);
        for (int i = 0; other != null && i < other.length(); i++) {
            JSONObject photo = other.optJSONObject(i);
            if (addSource(sources, photo)) photos.add(photo);
        }
        return photos;
    }

    private static boolean addSource(Set<String> sources, JSONObject photo) {
        String address = address(photo);
        return !address.isEmpty() && sources.add(address);
    }

    static String address(JSONObject photo) {
        if (photo == null) return "";
        String original = photo.optString("sourcePhoto"), cutout = photo.optString("cutoutFile");
        return NutritionStore.safeName(original) ? original : NutritionStore.safeName(cutout) ? cutout : "";
    }

    static JSONObject angle(JSONObject food, String file) {
        if (!NutritionStore.safeName(file)) return null;
        for (JSONObject photo : all(food)) {
            if (file.equals(photo.optString("sourcePhoto")) || file.equals(photo.optString("cutoutFile"))) return photo;
        }
        return null;
    }

    static JSONObject cover(JSONObject food) {
        if (food == null) return null;
        JSONObject photo = angle(food, food.optString(COVER));
        return photo == null ? food : photo;
    }

    static Set<String> media(JSONObject food) {
        Set<String> files = new LinkedHashSet<>();
        for (JSONObject photo : all(food)) {
            for (String key : new String[]{"sourcePhoto", "cutoutFile"}) {
                String file = photo.optString(key);
                if (NutritionStore.safeName(file)) files.add(file);
            }
        }
        return files;
    }

    static boolean append(JSONObject food, JSONObject photo) throws JSONException {
        if (food == null || photo == null) return false;
        String source = address(photo);
        if (source.isEmpty()) return false;
        if (angle(food, source) != null) return true;
        JSONObject saved = new JSONObject();
        copyAngle(saved, photo);
        JSONArray other = food.optJSONArray(EXTRA);
        if (other == null) other = new JSONArray();
        other.put(saved);
        food.put(EXTRA, other);
        return true;
    }

    /** Remove one image and promote the next angle if the original is removed. */
    static boolean remove(JSONObject meal, JSONObject food, String source) throws JSONException {
        List<JSONObject> photos = all(food);
        JSONObject removed = angle(food, source);
        if (removed == null || photos.size() < 2) return false;
        Set<String> oldMedia = mediaOfAngle(removed);
        photos.remove(removed);
        if (removed == food) {
            JSONObject next = photos.remove(0);
            copyFields(food, next, MEDIA_FIELDS);
            food.remove("cutoutRequestId");
            food.remove("cutoutStatus");
            anchorPrimary(meal, food);
        }
        JSONArray remaining = new JSONArray();
        for (JSONObject photo : photos) if (photo != food) remaining.put(photo);
        if (remaining.length() == 0) food.remove(EXTRA);
        else food.put(EXTRA, remaining);
        if (angle(food, food.optString(COVER)) == null) food.remove(COVER);
        unlink(meal, oldMedia);
        return true;
    }

    static void removeFood(JSONObject meal, String id) throws JSONException {
        JSONObject item = NutritionStore.find(meal, id);
        if (item == null) return;
        JSONArray old = meal.optJSONArray("foodItems"), remaining = new JSONArray();
        for (int i = 0; i < old.length(); i++) if (old.opt(i) != item) remaining.put(old.opt(i));
        meal.put("foodItems", remaining);
        unlink(meal, media(item));
    }

    static boolean merge(JSONObject targetMeal, JSONObject target, JSONObject sourceMeal, JSONObject source,
                         boolean keepSourceEstimate) throws JSONException {
        if (target == source || all(source).isEmpty() || all(target).isEmpty()) return false;
        for (JSONObject photo : all(source)) if (!append(target, photo)) return false;
        JSONObject selected = keepSourceEstimate ? source : target;
        JSONObject selectedMeal = keepSourceEstimate ? sourceMeal : targetMeal;
        target.put(NOTE, selected.optString(NOTE, selectedMeal.optString("text")));
        if (keepSourceEstimate) copyFields(target, source, ESTIMATE_FIELDS);
        removeFood(sourceMeal, source.optString("id"));
        // The legacy strip needs only the primary address. Secondary images live in the group.
        unlink(sourceMeal, media(source), target);
        anchorPrimary(targetMeal, target);
        return true;
    }

    static void applyEstimate(JSONObject food, JSONObject candidate, String reference) throws JSONException {
        copyFields(food, candidate, ESTIMATE_FIELDS);
        food.put("nutritionReferencePhoto", reference);
    }

    static Set<String> mediaOfAngle(JSONObject angle) {
        Set<String> result = new LinkedHashSet<>();
        if (angle != null) {
            for (String key : new String[]{"sourcePhoto", "cutoutFile"}) {
                String file = angle.optString(key);
                if (NutritionStore.safeName(file)) result.add(file);
            }
        }
        return result;
    }

    private static void copyFields(JSONObject to, JSONObject from, String[] fields) throws JSONException {
        for (String key : fields) {
            if (from.has(key)) to.put(key, from.get(key));
            else to.remove(key);
        }
    }

    static void copyAngle(JSONObject to, JSONObject from) throws JSONException {
        copyFields(to, from, MEDIA_FIELDS);
    }

    static void anchorPrimary(JSONObject meal, JSONObject food) throws JSONException {
        String primary = food.optString("sourcePhoto");
        if (!NutritionStore.safeName(primary)) primary = food.optString("cutoutFile");
        if (!NutritionStore.safeName(primary) || NutritionStore.containsPhoto(meal, primary)) return;
        JSONArray photos = meal.optJSONArray("photos");
        if (photos == null) photos = new JSONArray();
        photos.put(primary);
        meal.put("photos", photos);
    }

    static void unlink(JSONObject meal, Set<String> files) throws JSONException {
        unlink(meal, files, null);
    }

    private static void unlink(JSONObject meal, Set<String> files, JSONObject except) throws JSONException {
        Set<String> unowned = new LinkedHashSet<>(files);
        JSONArray items = meal.optJSONArray("foodItems");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != except) unowned.removeAll(media(item));
        }
        for (String key : new String[]{"photos", "stickers"}) {
            JSONArray array = meal.optJSONArray(key), kept = new JSONArray();
            for (int i = 0; array != null && i < array.length(); i++) {
                if (!unowned.contains(array.optString(i))) kept.put(array.opt(i));
            }
            if (kept.length() > 0) meal.put(key, kept);
            else meal.remove(key);
            FoodMealAssignment.removeStackLinks(meal, "photos".equals(key) ? "photoStacks" : "stickerStacks", unowned);
        }
    }

    static String mealFor(JSONObject days, String date, String id) {
        if (id == null || id.isEmpty()) return "";
        for (String meal : NutritionStore.MEALS) {
            if (NutritionStore.find(NutritionStore.meal(days, date, meal), id) != null) return meal;
        }
        return "";
    }
}
