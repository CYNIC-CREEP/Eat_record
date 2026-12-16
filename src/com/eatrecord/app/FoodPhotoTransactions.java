package com.eatrecord.app;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Media changes, recycle metadata and job routing commit together. */
final class FoodPhotoTransactions {
    private static final String ANGLE = "photoAngle";
    private FoodPhotoTransactions() { }

    static boolean setCover(Context context, String date, String id, String file) {
        synchronized (NutritionStore.LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(NutritionStore.PREFS, 0);
            JSONObject days = NutritionStore.read(prefs, NutritionStore.DAYS);
            JSONObject food = find(days, date, id), angle = FoodPhotos.angle(food, file);
            if (angle == null) return false;
            try {
                food.put(FoodPhotos.COVER, fileOf(angle));
                return commit(prefs, days, null, null, null);
            } catch (JSONException invalid) { return false; }
        }
    }

    static boolean merge(Context context, String date, String targetId, String sourceId) {
        if (targetId.equals(sourceId)) return false;
        String cancelSource;
        synchronized (NutritionStore.LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(NutritionStore.PREFS, 0);
            JSONObject days = NutritionStore.read(prefs, NutritionStore.DAYS);
            String to = FoodPhotos.mealFor(days, date, targetId), from = FoodPhotos.mealFor(days, date, sourceId);
            JSONObject source = NutritionStore.find(NutritionStore.meal(days, date, from), sourceId);
            if (to.isEmpty() || source == null) return false;
            try {
                if (!FoodArrangement.merge(days.getJSONObject(date), to, targetId, from, sourceId)) return false;
                cancelSource = source.optString("analysisId");
                JSONArray queue = FoodDraftStore.withoutJobs(FoodAnalysisJobService.jobs(prefs),
                        java.util.Collections.singleton(sourceId));
                if (!commit(prefs,days,null,null,queue)) return false;
            } catch (JSONException invalid) { return false; }
        }
        FoodAnalysisJobService.cancelRequest(cancelSource);
        return true;
    }

    static boolean reorder(Context context, String date, String source, String target, boolean after) {
        synchronized (NutritionStore.LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(NutritionStore.PREFS, 0);
            JSONObject days = NutritionStore.read(prefs, NutritionStore.DAYS);
            try {
                return FoodArrangement.reorder(days.optJSONObject(date), source, target, after)
                        && commit(prefs, days, null, null, null);
            } catch (JSONException invalid) { return false; }
        }
    }

    static boolean split(Context context, String date, String id) {
        synchronized (NutritionStore.LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(NutritionStore.PREFS, 0);
            JSONObject days = NutritionStore.read(prefs, NutritionStore.DAYS);
            try {
                return FoodArrangement.split(days.optJSONObject(date), FoodPhotos.mealFor(days, date, id), id)
                        && commit(prefs, days, null, null, null);
            } catch (JSONException invalid) { return false; }
        }
    }

    /** An empty file removes the whole food. A file removes exactly that angle. */
    static boolean recycle(Context context, String date, String id, String file) {
        String request = "";
        synchronized (NutritionStore.LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(NutritionStore.PREFS, 0);
            JSONObject days = NutritionStore.read(prefs, NutritionStore.DAYS);
            String key = FoodPhotos.mealFor(days, date, id);
            JSONObject meal = NutritionStore.meal(days, date, key);
            JSONObject food = NutritionStore.find(meal, id);
            if (food == null) return false;
            JSONObject angle = file.isEmpty() ? null : FoodPhotos.angle(food, file);
            if (!file.isEmpty() && angle == null) return false;
            if (FoodArrangement.merged(food) && (angle == null || !FoodArrangement.canRemoveAngle(food, angle))) return false;
            boolean primary = angle == food;
            String primaryFile = fileOf(angle == null ? food : angle);
            if (!NutritionStore.safeName(primaryFile)) return false;
            try {
                JSONObject entry = new JSONObject().put("date", date).put("mealKey", key)
                        .put("arrayKey", "photos").put("file", primaryFile).put("deletedAt", System.currentTimeMillis());
                JSONArray queue = FoodAnalysisJobService.jobs(prefs);
                if (angle == null) {
                    entry.put("title", food.optString("dishName", "食物")).put("foodItems", new JSONArray().put(food));
                    FoodPhotos.removeFood(meal, id);
                    queue = FoodDraftStore.withoutJobs(queue, java.util.Collections.singleton(id));
                } else {
                    JSONObject saved = new JSONObject();
                    saved.put("sourcePhoto", primaryFile);
                    FoodPhotos.copyAngle(saved, angle);
                    entry.put("title", food.optString("dishName", "食物")+"的照片").put(ANGLE, saved).put("foodId", id)
                            .put("angleFoodId", FoodArrangement.photoOwner(food, fileOf(angle)));
                    if (!FoodPhotos.remove(meal, food, file)) return false;
                    queue = withoutAngleJobs(queue, id, primaryFile);
                }
                if (angle == null || primary) {
                    request = food.optString("analysisId");
                    if (primary) endRequest(food);
                }
                JSONObject profile = NutritionStore.read(prefs, NutritionStore.PROFILE);
                JSONArray bin = profile.optJSONArray("recycleBin");
                if (bin == null) bin = new JSONArray();
                bin.put(entry);
                profile.put("recycleBin", bin);
                if (!commit(prefs,days,profile,null,queue)) return false;
            } catch (JSONException invalid) { return false; }
        }
        FoodAnalysisJobService.cancelRequest(request);
        FoodDraftStore.changed(context);
        return true;
    }

    static Set<String> recycleMedia(JSONObject entry) {
        Set<String> result = new LinkedHashSet<>(NutritionStore.media(entry));
        if (entry == null) return result;
        result.addAll(FoodPhotos.mediaOfAngle(entry.optJSONObject(ANGLE)));
        String file = entry.optString("file");
        if (NutritionStore.safeName(file)) result.add(file);
        return result;
    }

    static boolean ownsRecycle(JSONObject entry) {
        if (entry == null) return false;
        JSONArray food = entry.optJSONArray("foodItems");
        return food != null && food.length() > 0 || entry.optJSONObject(ANGLE) != null;
    }

    static boolean restore(Context context, int index, JSONObject expected) {
        synchronized (NutritionStore.LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(NutritionStore.PREFS, 0);
            JSONObject profile = NutritionStore.read(prefs, NutritionStore.PROFILE);
            JSONArray bin = profile.optJSONArray("recycleBin");
            JSONObject entry = bin == null ? null : bin.optJSONObject(index);
            if (!ownsRecycle(entry) || !entry.toString().equals(expected.toString())) return false;
            JSONObject days = NutritionStore.read(prefs, NutritionStore.DAYS);
            String date = entry.optString("date"), key = entry.optString("mealKey");
            if (!FoodDraftStore.validTarget(date, key)) return false;
            try {
                JSONObject angle = entry.optJSONObject(ANGLE);
                if (angle != null) {
                    JSONObject food = find(days, date, entry.optString("angleFoodId", entry.optString("foodId")));
                    if (food == null) food = find(days, date, entry.optString("foodId"));
                    if (food == null || !haveOriginal(context, angle)) return false;
                    if (!FoodPhotos.append(food, angle)) return false;
                } else if (!restoreFoods(context, days, date, key, entry.getJSONArray("foodItems"))) return false;
                bin.remove(index);
                return commit(prefs,days,profile,null,null);
            } catch (JSONException invalid) { return false; }
        }
    }

    private static boolean restoreFoods(Context context, JSONObject days, String date, String key, JSONArray bundle)
            throws JSONException {
        JSONObject day = days.optJSONObject(date);
        if (day == null) { day = new JSONObject(); days.put(date, day); }
        JSONObject meal = day.optJSONObject(key);
        if (meal == null) { meal = new JSONObject(); day.put(key, meal); }
        JSONArray items = meal.optJSONArray("foodItems");
        if (items == null) { items = new JSONArray(); meal.put("foodItems", items); }
        for (int i = 0; i < bundle.length(); i++) {
            JSONObject food = bundle.getJSONObject(i);
            if (find(days, date, food.optString("id")) != null) continue;
            for (JSONObject angle : FoodPhotos.all(food)) if (!haveOriginal(context, angle)) return false;
            endRequest(food);
            food.remove("cutoutRequestId");
            food.remove("cutoutStatus");
            FoodPhotos.anchorPrimary(meal, food);
            items.put(food);
            meal.remove("skipped");
        }
        return true;
    }

    private static boolean haveOriginal(Context context, JSONObject angle) {
        String file = fileOf(angle), cutout = angle.optString("cutoutFile");
        if (!NutritionStore.safeName(file) || !new File(context.getFilesDir(), file).isFile()) return false;
        if (!cutout.isEmpty() && (!NutritionStore.safeName(cutout) || !new File(context.getFilesDir(), cutout).isFile())) {
            angle.remove("cutoutFile");
            angle.remove("cutoutRect");
        }
        return true;
    }

    private static String fileOf(JSONObject angle) {
        String original = angle.optString("sourcePhoto");
        return NutritionStore.safeName(original) ? original : angle.optString("cutoutFile");
    }

    private static JSONObject meal(JSONObject days, String date, String id) {
        return NutritionStore.meal(days, date, FoodPhotos.mealFor(days, date, id));
    }

    private static JSONObject find(JSONObject days, String date, String id) {
        return NutritionStore.find(meal(days, date, id), id);
    }

    private static void endRequest(JSONObject food) throws JSONException {
        food.put("analysisId", UUID.randomUUID().toString())
                .put("analysisStatus", FoodSavedPhotoPolicy.validNutrients(food) ? "completed" : "needs_retry");
    }

    private static JSONArray withoutAngleJobs(JSONArray queue, String id, String source) {
        JSONArray next = new JSONArray();
        for (int i = 0; i < queue.length(); i++) {
            JSONObject job = queue.optJSONObject(i);
            if (job != null && !(id.equals(job.optString("id")) && source.equals(job.optString("source")))) next.put(job);
        }
        return next;
    }

    /** A failed disk write can still change SharedPreferences' in-process snapshot. */
    static boolean commit(SharedPreferences prefs, JSONObject days, JSONObject profile, JSONObject drafts, JSONArray queue) {
        SharedPreferences.Editor previous=prefs.edit(), next=prefs.edit();
        stage(prefs,previous,next,NutritionStore.DAYS,days);
        stage(prefs,previous,next,NutritionStore.PROFILE,profile);
        stage(prefs,previous,next,FoodDraftStore.KEY,drafts);
        stage(prefs,previous,next,FoodAnalysisJobService.QUEUE,queue);
        if(next.commit())return true;
        previous.commit();
        return false;
    }

    private static void stage(SharedPreferences prefs,SharedPreferences.Editor previous,
                              SharedPreferences.Editor next,String key,Object value) {
        if(value==null)return;
        previous.putString(key,prefs.getString(key,null));
        next.putString(key,value.toString());
    }
}
