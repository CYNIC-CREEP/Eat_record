package com.eatrecord.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

public final class FoodArrangementTest {
    public static void main(String[] args)throws Exception{
        JSONObject a=food("a",100),b=food("b",200),c=food("c",300);
        FoodPhotos.append(b,food("side",0));
        JSONObject breakfast=meal(a,"早餐备注"),lunch=meal(b,"午餐备注"),dinner=meal(c,"晚餐备注");
        JSONObject day=new JSONObject().put("breakfast",breakfast).put("lunch",lunch).put("dinner",dinner);
        require(FoodArrangement.reorder(day,"a","c",true),"cross-meal reorder");
        require(ids(day).equals(Arrays.asList("b","c","a"))&&ids(original(day)).equals(ids(day)),"order persists after serialization");
        require(NutritionStore.displayDayCalories(day)==600&&NutritionStore.find(breakfast,"a")==a,"reorder preserves meals and calories");
        require(FoodArrangement.merge(day,"lunch","b","breakfast","a"),"center drop should merge");
        require(NutritionStore.displayDayCalories(day)==500&&"b".equals(b.optString("dishName"))
                &&b.optInt("estimatedGrams")==40&&"午餐备注".equals(b.optString(FoodPhotos.NOTE)),
                "drop target wins name, portion, note and calories");
        require(!FoodArrangement.canRemoveAngle(b,FoodPhotos.angle(b,"a.jpg"))&&FoodPhotos.all(b).size()==3,"keep at least one photo per original food");
        require(FoodArrangement.merge(day,"dinner","c","lunch","b")&&NutritionStore.displayDayCalories(day)==300,
                "repeated merges retain the final target's nutrition");
        require(FoodArrangement.find(day,"b")==null&&FoodArrangement.merged(c)&&FoodPhotos.all(c).size()==4,"nested groups project as one entry");
        FoodPhotos.angle(c,"side.jpg").put("displayRotation",270).put("cutoutFile","rotated.png");
        c.put(FoodPhotos.COVER,"side.jpg");
        JSONObject restored=original(day);
        require(FoodArrangement.split(restored,"dinner","c"),"merge can be split after storage");
        require(NutritionStore.displayDayCalories(restored)==600,"each independent amount returns");
        JSONObject returned=NutritionStore.find(restored.getJSONObject("lunch"),"b");
        require(returned!=null&&"午餐备注".equals(returned.optString(FoodPhotos.NOTE))&&FoodPhotos.all(returned).size()==2,"restore meal, note and own photos");
        require(FoodPhotos.angle(returned,"side.jpg").optInt("displayRotation")==270
                &&"rotated.png".equals(FoodPhotos.angle(returned,"side.jpg").optString("cutoutFile")),"retain current angle edits during split");
        require(FoodArrangement.find(restored,"a")!=null&&!FoodArrangement.merged(FoodArrangement.find(restored,"c")),"split all merged record origins");
        require(!FoodArrangement.split(restored,"dinner","c"),"second split cannot duplicate records");

        JSONObject legacy=food("older",420);
        FoodPhotos.append(legacy,food("before-upgrade",0));
        require(!FoodArrangement.merged(legacy),"ordinary added angle is not an independent merge");
        legacy.put(FoodPhotos.NOTE,"");
        JSONObject existing=new JSONObject().put("breakfast",meal(legacy,""));
        require(FoodArrangement.legacyMerge(legacy)&&FoodArrangement.split(existing,"breakfast","older"),"split flat old merge");
        require(ids(existing).size()==2&&NutritionStore.displayDayCalories(existing)==420&&NutritionStore.totals(existing).optInt("count")==1,
                "keep recorded amount, leave missing historical amounts unknown");
        System.out.println("Food arrangement: reorder, reversible nested merge, independent meals, angle edits and legacy recovery passed");
    }

    private static JSONObject original(JSONObject day)throws Exception{return new JSONObject(day.toString());}
    private static List<String> ids(JSONObject day){return DayFoodEntries.collect(day).stream().filter(DayFoodEntries.Entry::isFood)
            .map(e->e.item.optString("id")).collect(Collectors.toList());}
    private static JSONObject meal(JSONObject item,String note)throws Exception {
        return new JSONObject().put("text",note).put("foodItems",new JSONArray().put(item))
                .put("photos",new JSONArray().put(item.optString("sourcePhoto")));
    }
    private static JSONObject food(String id,int kcal)throws Exception{
        return new JSONObject().put("id",id).put("dishName",id).put("sourcePhoto",id+".jpg").put("cutoutFile",id+".png")
                .put("estimatedGrams",kcal/5).put("status","completed").put("analysisStatus","completed")
                .put("nutrients",new JSONObject().put("caloriesKcal",kcal));
    }
    private static void require(boolean condition,String description){if(!condition)throw new AssertionError(description);}
}
