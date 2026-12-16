package com.eatrecord.app;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/** File-selection regression; this never opens a window, decodes a photo, or changes app data. */
public final class FoodPreviewSelectionTest {
    private static int checks;
    private static void expect(String wanted,String actual){
        checks++;
        if(!wanted.equals(actual))throw new AssertionError("Unexpected private preview source");
    }
    public static void main(String[] args)throws Exception{
        Path folder=Files.createTempDirectory("eat-record-preview-");
        Path original=folder.resolve("source.jpg"),cutout=folder.resolve("cutout.png"),directory=folder.resolve("directory");
        try{
            Files.write(original,new byte[]{1});Files.write(cutout,new byte[]{2});Files.createDirectory(directory);
            JSONObject food=new JSONObject().put("sourcePhoto","source.jpg").put("cutoutFile","cutout.png");
            expect("source.jpg",FoodPhotoPreview.file(folder.toFile(),food,true));
            expect("cutout.png",FoodPhotoPreview.file(folder.toFile(),food,false));
            if(FoodPhotoPreview.showBackground(new JSONObject()))throw new AssertionError("Food background defaults off");
            if(!FoodPhotoPreview.showBackground(new JSONObject().put(FoodPhotoPreview.SHOW_BACKGROUND,true)))throw new AssertionError("Setting enables the food background");
            checks+=2;
            JSONObject meal=new JSONObject().put("photos",new JSONArray().put("source.jpg").put("legacy.jpg"))
                    .put("stickers",new JSONArray().put("legacy-sticker.png"))
                    .put("foodItems",new JSONArray().put(food));
            Files.write(folder.resolve("legacy.jpg"),new byte[]{3});
            Files.write(folder.resolve("legacy-sticker.png"),new byte[]{4});
            expect("cutout.png",FoodPhotoPreview.resolve(folder.toFile(),meal,"source.jpg",false));
            expect("source.jpg",FoodPhotoPreview.resolve(folder.toFile(),meal,"cutout.png",true));
            expect("legacy-sticker.png",FoodPhotoPreview.resolve(folder.toFile(),meal,"legacy-sticker.png",false));
            expect("",FoodPhotoPreview.resolve(folder.toFile(),meal,"legacy.jpg",false));
            expect("legacy.jpg",FoodPhotoPreview.resolve(folder.toFile(),meal,"legacy.jpg",true));
            if(!FoodPhotoPreview.files(folder.toFile(),meal,false,false).equals(Arrays.asList("cutout.png","legacy-sticker.png")))
                throw new AssertionError("Swipe exposed a raw image or duplicated a food");
            if(!FoodPhotoPreview.files(folder.toFile(),meal,true,true).equals(Arrays.asList("source.jpg","legacy.jpg","legacy-sticker.png")))
                throw new AssertionError("Original viewer list differs from meal order");
            checks+=2;
            Files.delete(cutout);
            expect("",FoodPhotoPreview.file(folder.toFile(),food,false));
            expect("source.jpg",FoodPhotoPreview.file(folder.toFile(),food,true));
            Files.write(cutout,new byte[]{2});
            Files.delete(original);
            expect("cutout.png",FoodPhotoPreview.file(folder.toFile(),food,true));
            food.put("sourcePhoto","directory");
            expect("cutout.png",FoodPhotoPreview.file(folder.toFile(),food,true));
            for(String unsafe:new String[]{"../source.jpg","sub/source.jpg","sub\\source.jpg","/source.jpg",""}){
                food.put("sourcePhoto",unsafe);
                expect("cutout.png",FoodPhotoPreview.file(folder.toFile(),food,true));
            }
            food.put("sourcePhoto",original.toAbsolutePath().toString());
            expect("cutout.png",FoodPhotoPreview.file(folder.toFile(),food,true));
            food.put("sourcePhoto","missing.jpg").put("cutoutFile","missing.png");
            expect("",FoodPhotoPreview.file(folder.toFile(),food,true));
            food.put("sourcePhoto","../source.jpg").put("cutoutFile","../cutout.png");
            expect("",FoodPhotoPreview.file(folder.toFile(),food,true));
            expect("",FoodPhotoPreview.file(folder.toFile(),new JSONObject(),true));
            expect("",FoodPhotoPreview.file(folder.toFile(),null,true));
            expect("",FoodPhotoPreview.file(null,food,true));
            System.out.println("PASS: "+checks+" private original/cutout selection checks (no image decoding or device claim)");
        }finally{
            Files.deleteIfExists(folder.resolve("legacy.jpg"));Files.deleteIfExists(folder.resolve("legacy-sticker.png"));
            Files.deleteIfExists(original);Files.deleteIfExists(cutout);Files.deleteIfExists(directory);Files.deleteIfExists(folder);
        }
    }
}
