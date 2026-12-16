package com.eatrecord.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class FoodPhotoGroupsTest {
    public static void main(String[] args) throws Exception {
        JSONObject tart = food("stable", "top", 200, 58);
        JSONObject lunch = new JSONObject().put("photos", new JSONArray().put("top.jpg"))
                .put("foodItems", new JSONArray().put(tart)).put("text", "原备注");
        JSONObject day = new JSONObject().put("lunch", lunch);
        JSONObject side = food("temporary", "side", 400, 88).put("displayRotation", 270);
        JSONObject bite = food("also-temporary", "bite", 333, 77);
        require(FoodPhotos.append(tart, side) && FoodPhotos.append(tart, bite), "additional angles accepted");
        require(FoodPhotos.append(tart, side) && FoodPhotos.all(tart).size() == 3, "repeated attachment deduplicates");
        require(FoodPhotos.angle(tart, "side.jpg").optInt("displayRotation") == 270, "rotation is per angle");
        require(!FoodPhotos.angle(tart, "side.jpg").has("nutrients"), "attachment does not carry another estimate");
        require(NutritionStore.displayDayCalories(day) == 200 && NutritionStore.totals(day).optInt("count") == 1, "three angles count once");
        require(NutritionStore.media(lunch).size() == 6, "backup includes all originals and alpha files");
        tart.put(FoodPhotos.COVER, "side.jpg");
        require(DayFoodEntries.collect(day).get(0).fileName.equals("side.png") && DayFoodEntries.collect(day).size() == 1, "one home item with chosen cover");
        require(NotebookMediaEntries.collect(day, true).get(0).displayRotation == 270, "cover rotation on notebook");
        require(NutritionStore.findByMedia(lunch, "bite.png") == tart, "find attached angle by alpha path");

        Path dir = Files.createTempDirectory("food-photo-groups");
        try {
            for (String name : NutritionStore.media(lunch)) Files.write(dir.resolve(name), new byte[]{1});
            require(FoodPhotoPreview.groupFiles(dir.toFile(), tart, false).equals(Arrays.asList("top.png","side.png","bite.png")), "zoom with hidden backgrounds");
            require(FoodPhotoPreview.groupFiles(dir.toFile(), tart, true).equals(Arrays.asList("top.jpg","side.jpg","bite.jpg")), "zoom with original backgrounds");
            require(FoodPhotoPreview.files(dir.toFile(), lunch, false, false).equals(Arrays.asList("side.png")), "legacy media strip uses just cover");
        } finally {
            for (String name : NutritionStore.media(lunch)) Files.deleteIfExists(dir.resolve(name));
            Files.deleteIfExists(dir);
        }

        require(FoodPhotos.remove(lunch, tart, "side.jpg") && FoodPhotos.cover(tart) == tart, "removed cover falls back");
        require(FoodPhotos.remove(lunch, tart, "top.jpg") && "bite.jpg".equals(tart.optString("sourcePhoto"))
                && NutritionStore.containsPhoto(lunch, "bite.jpg") && !NutritionStore.containsPhoto(lunch, "top.jpg")
                && NutritionStore.displayDayCalories(day) == 200, "removing original promotes another without losing food");
        JSONObject second = food("duplicate", "another", 313, 87);
        JSONObject snack = new JSONObject().put("photos", new JSONArray().put("another.jpg"))
                .put("foodItems", new JSONArray().put(second)).put("text", "保留的备注");
        day.put("snack", snack);
        require(NutritionStore.displayDayCalories(day) == 513, "separate food stays separate before confirmation");
        require(FoodPhotos.merge(lunch,tart,snack,second,true), "merge explicit choice");
        require(NutritionStore.displayDayCalories(day) == 313 && NutritionStore.totals(day).optInt("count") == 1
                && "stable".equals(tart.optString("id")) && tart.optInt("estimatedGrams") == 87
                && "保留的备注".equals(tart.optString(FoodPhotos.NOTE)), "preserve selected estimate, stable ID, note and portion");
        require(FoodPhotos.angle(tart, "another.jpg") != null && !NutritionStore.containsPhoto(snack,"another.jpg"), "second meal's photo now owned by the group");
        JSONObject days = new JSONObject().put("2026-11-23",day);
        require(FoodMealAssignment.move(days,new JSONArray(),"2026-11-23","lunch","dinner","stable"),"move group");
        require(NutritionStore.media(day.optJSONObject("dinner")).contains("another.png")
                && NutritionStore.media(lunch).isEmpty() && NutritionStore.displayDayCalories(day)==313,"group move includes all media once");
        FoodPhotos.applyEstimate(tart, food("draft","temporary",262,53), "another.jpg");
        require(NutritionStore.displayDayCalories(day)==262 && FoodPhotos.all(tart).size()==2
                && "another.jpg".equals(tart.optString("nutritionReferencePhoto")),"review changes only the estimate");
        System.out.println("Grouped food photos: 21 checks passed");
    }

    private static JSONObject food(String id, String file, int kcal, int grams) throws Exception {
        return new JSONObject().put("id",id).put("sourcePhoto",file+".jpg").put("cutoutFile",file+".png")
                .put("dishName", file).put("status","completed").put("analysisStatus","completed")
                .put("estimatedGrams",grams).put("nutrients",new JSONObject().put("caloriesKcal",kcal));
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
