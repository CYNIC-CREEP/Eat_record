package com.eatrecord.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Day-level presentation order and the independent records behind a merged food. */
final class FoodArrangement {
    static final String ORIGINS = "mergedFoodRecords";
    static final String LEGACY = "legacyMergedPhotos";
    private static final String ORDER = "foodOrder";

    private FoodArrangement() { }

    static boolean merged(JSONObject food) {
        return food != null && (origins(food).length() > 0 || legacyMerge(food));
    }

    static boolean legacyMerge(JSONObject food) {
        return food != null && FoodPhotos.all(food).size() > 1
                && (food.optBoolean(LEGACY) || !food.has(ORIGINS) && food.has(FoodPhotos.NOTE));
    }

    static void order(JSONObject day, List<DayFoodEntries.Entry> entries) {
        JSONArray order = day.optJSONArray(ORDER);
        if (order == null) return;
        Map<String,Integer> rank=new HashMap<>();
        for(int i=0;i<order.length();i++)rank.putIfAbsent(order.optString(i),i);
        List<DayFoodEntries.Entry> sorted = new ArrayList<>();
        for(DayFoodEntries.Entry entry:entries)if(entry.isFood())sorted.add(entry);
        sorted.sort(java.util.Comparator.comparingInt(e->rank.getOrDefault(e.item.optString("id"),Integer.MAX_VALUE)));
        int at = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).isFood()) entries.set(i, sorted.get(at++));
        }
    }

    private static List<String> orderedIds(JSONObject day) {
        List<String> ids = new ArrayList<>();
        for (DayFoodEntries.Entry entry : DayFoodEntries.collect(day)) {
            if (entry.isFood()) ids.add(entry.item.optString("id"));
        }
        return ids;
    }

    static boolean reorder(JSONObject day, String source, String target, boolean after) throws JSONException {
        if (day == null || source.equals(target)) return false;
        List<String> ids = orderedIds(day);
        if (!ids.remove(source)) return false;
        int point = ids.indexOf(target);
        if (point < 0) return false;
        ids.add(point + (after ? 1 : 0), source);
        day.put(ORDER, new JSONArray(ids));
        return true;
    }

    private static JSONArray origins(JSONObject food) {
        JSONArray records = food.optJSONArray(ORIGINS);
        return records == null ? new JSONArray() : records;
    }

    static boolean merge(JSONObject day, String toKey, String targetId, String fromKey, String sourceId)
            throws JSONException {
        JSONObject to = day.optJSONObject(toKey), from = day.optJSONObject(fromKey);
        JSONObject target = NutritionStore.find(to, targetId), source = NutritionStore.find(from, sourceId);
        if (target == null || source == null || target == source) return false;
        List<String> ids = orderedIds(day);
        if (!ids.contains(targetId) || !ids.remove(sourceId)) return false;
        Map<String, JSONObject> sourcePhotos = photosByAddress(source);
        Set<String> shared = new HashSet<>(photosByAddress(target).keySet());
        shared.retainAll(sourcePhotos.keySet());
        if (!shared.isEmpty() || sourcePhotos.isEmpty()) return false;

        JSONArray former = origins(source), group = origins(target);
        Set<String> childIds = new HashSet<>();
        childIds.add(targetId);
        for (int i = 0; i < group.length(); i++) childIds.add(group.getJSONObject(i).getJSONObject("food").optString("id"));
        if (!childIds.add(sourceId)) return false;
        for (int i = 0; i < former.length(); i++) {
            JSONObject child = former.getJSONObject(i);
            if (!childIds.add(child.getJSONObject("food").optString("id"))) return false;
            JSONArray photos = child.getJSONArray("photos");
            for (int j = 0; j < photos.length(); j++) sourcePhotos.remove(photos.optString(j));
        }
        if (sourcePhotos.isEmpty()) return false;
        JSONObject saved = new JSONObject(source.toString());
        FoodPhotos.copyAngle(saved, new JSONObject());
        saved.remove(FoodPhotos.EXTRA);
        saved.remove(ORIGINS);
        saved.remove("cutoutRequestId");
        saved.remove("cutoutStatus");
        if (legacyMerge(source)) saved.put(LEGACY, true);
        saved.put(FoodPhotos.NOTE, source.optString(FoodPhotos.NOTE, from.optString("text")));
        group.put(new JSONObject().put("food", saved).put("meal", fromKey)
                .put("photos", new JSONArray(sourcePhotos.keySet())));
        for (int i = 0; i < former.length(); i++) group.put(former.getJSONObject(i));
        boolean legacyTarget = legacyMerge(target);
        if (!FoodPhotos.merge(to, target, from, source, false)) return false;
        target.put(ORIGINS, group);
        if (legacyTarget) target.put(LEGACY, true);
        day.put(ORDER, new JSONArray(ids));
        return true;
    }

    static boolean split(JSONObject day, String rootMeal, String id) throws JSONException {
        JSONObject meal = day == null ? null : day.optJSONObject(rootMeal);
        JSONObject root = NutritionStore.find(meal, id);
        if (!merged(root)) return false;
        List<String> ids = orderedIds(day);
        int division = ids.indexOf(id);
        if (division < 0) return false;
        Map<String, JSONObject> remaining = photosByAddress(root);
        JSONArray group = origins(root);
        List<JSONObject> children = new ArrayList<>();
        List<String> meals = new ArrayList<>();
        if (group.length() == 0) {
            Iterator<JSONObject> angles = remaining.values().iterator();
            if (angles.hasNext()) angles.next();
            while (angles.hasNext()) {
                JSONObject child = new JSONObject().put("id", UUID.randomUUID().toString())
                        .put("createdAt", root.optLong("createdAt")).put("status", "pending").put("analysisStatus", "edited");
                FoodPhotos.copyAngle(child, angles.next());
                angles.remove();
                children.add(child);
                meals.add(rootMeal);
            }
        } else {
            for (int i = 0; i < group.length(); i++) {
                JSONObject origin = group.getJSONObject(i), child = new JSONObject(origin.getJSONObject("food").toString());
                String childId = child.optString("id"), key = origin.optString("meal");
                if (childId.isEmpty() || find(day, childId) != null || !knownMeal(key)) return false;
                List<JSONObject> owned = new ArrayList<>();
                JSONArray addresses = origin.getJSONArray("photos");
                for (int j = 0; j < addresses.length(); j++) {
                    JSONObject angle = remaining.remove(addresses.optString(j));
                    if (angle != null) owned.add(angle);
                }
                if (owned.isEmpty()) return false;
                replacePhotos(child, owned);
                child.put(ORIGINS, new JSONArray());
                child.put("analysisId", UUID.randomUUID().toString());
                if (!"completed".equals(child.optString("status"))) child.put("analysisStatus", "needs_retry");
                children.add(child);
                meals.add(key);
            }
        }
        if (remaining.isEmpty() || children.isEmpty()) return false;
        String primary = FoodPhotos.address(root);
        Set<String> previousMedia = FoodPhotos.media(root);
        replacePhotos(root, new ArrayList<>(remaining.values()));
        root.put(ORIGINS, new JSONArray());
        if (group.length() == 0) root.remove(LEGACY);
        if (!primary.equals(FoodPhotos.address(root))) {
            root.put("analysisId", UUID.randomUUID().toString());
            root.remove("cutoutRequestId");
            root.remove("cutoutStatus");
        }
        FoodPhotos.anchorPrimary(meal, root);
        for (int i = 0; i < children.size(); i++) {
            JSONObject child = children.get(i);
            String key = meals.get(i);
            JSONObject destination = day.optJSONObject(key);
            if (destination == null) {
                destination = new JSONObject();
                day.put(key, destination);
            }
            JSONArray items = destination.optJSONArray("foodItems");
            if (items == null) items = new JSONArray();
            items.put(child);
            destination.put("foodItems", items);
            destination.remove("skipped");
            FoodPhotos.anchorPrimary(destination, child);
            ids.add(++division, child.optString("id"));
        }
        FoodPhotos.unlink(meal, previousMedia);
        day.put(ORDER, new JSONArray(ids));
        return true;
    }

    private static void replacePhotos(JSONObject food, List<JSONObject> photos) throws JSONException {
        String cover = food.optString(FoodPhotos.COVER);
        food.remove(FoodPhotos.EXTRA);
        FoodPhotos.copyAngle(food, photos.get(0));
        for (int i = 1; i < photos.size(); i++) FoodPhotos.append(food, photos.get(i));
        if (FoodPhotos.angle(food, cover) == null) food.remove(FoodPhotos.COVER);
    }

    private static boolean knownMeal(String key) {
        for (String meal : NutritionStore.MEALS) if (meal.equals(key)) return true;
        return false;
    }

    private static Map<String, JSONObject> photosByAddress(JSONObject food) throws JSONException {
        Map<String, JSONObject> photos = new LinkedHashMap<>();
        for (JSONObject angle : FoodPhotos.all(food)) {
            JSONObject copy = new JSONObject();
            FoodPhotos.copyAngle(copy, angle);
            photos.put(FoodPhotos.address(angle), copy);
        }
        return photos;
    }

    static String photoOwner(JSONObject group, String address) {
        JSONArray origins = origins(group);
        for (int i = 0; i < origins.length(); i++) {
            JSONObject origin = origins.optJSONObject(i);
            JSONObject food = origin == null ? null : origin.optJSONObject("food");
            if (food != null && NutritionStore.contains(origin.optJSONArray("photos"), address)) return food.optString("id");
        }
        return group.optString("id");
    }

    static boolean canRemoveAngle(JSONObject group, JSONObject angle) {
        String owner = photoOwner(group, FoodPhotos.address(angle));
        for (JSONObject other : FoodPhotos.all(group)) {
            if (other != angle && owner.equals(photoOwner(group, FoodPhotos.address(other)))) return true;
        }
        return false;
    }

    static JSONObject find(JSONObject day, String id) {
        if (day == null) return null;
        for (String key : NutritionStore.MEALS) {
            JSONObject item = NutritionStore.find(day.optJSONObject(key), id);
            if (item != null) return item;
        }
        return null;
    }
}
