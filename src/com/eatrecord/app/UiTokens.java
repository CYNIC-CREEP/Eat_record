package com.eatrecord.app;

import android.graphics.Color;

public final class UiTokens {
    private UiTokens() { }
    private static volatile String theme="yellow";
    public static void configure(String value){theme=value==null?"yellow":value;}
    private static int palette(int yellow,int green,int red,int blue,int gray){return "green".equals(theme)?green:"red".equals(theme)?red:"blue".equals(theme)?blue:"night".equals(theme)?gray:yellow;}
    public static final int CARD_RADIUS = 36;
    public static final int DIALOG_RADIUS = 32;
    public static final int CONTROL_RADIUS = 26;
    public static final int CARD_GAP = 16;
    public static final int SECTION_GAP = 28;
    public static final int MEAL_TITLE_SP = 18;
    public static final int MEAL_BODY_SP = 14;
    public static final int HEADER_CORE = 96;
    public static final int HEADER_FADE = 28;
    public static final int WEEK_SNAP_MS = 180;
    public static final int PAGE_SWAP_MS = 300;
    // Independent build-time switches. There is no root fade branch.
    public static final boolean NAV_LIQUID_MOTION_ENABLED = true;
    public static final boolean ROOT_TAB_SLIDE_ANIMATIONS_ENABLED = true;
    public static final boolean SETTINGS_MOTION_ENABLED = true;
    // Container expansion for child pages entered from stable click sources.
    public static final boolean SETTINGS_CONTAINER_MOTION_ENABLED = true;
    public static final int SETTINGS_CONTAINER_EXPERIMENT_DEFAULT = SettingsContainerMath.FULL_A;
    public static final int PAGE_SHIFT_DP = 16;
    public static final int SOFT_PAGE_SWAP_MS = 360;
    public static final int PAGE_FLOW_MS = 480;
    public static final int WEEK_WATER_SLOSH_MS = PAGE_FLOW_MS * 2;
    public static final float WEEK_WATER_STATIC_DP = .5f;
    public static final float WEEK_WATER_SLOSH_DP = 1.25f;
    // Monday..Sunday: stable, restrained differences; idle water keeps one shape.
    private static final float[] WEEK_WATER_AMPLITUDE={1f,.96f,1.06f,.98f,1.08f,.94f,1.02f};
    private static final float[] WEEK_WATER_FREQUENCY={1f,1.03f,.98f,1.04f,.97f,1.01f,.99f};
    private static final float[] WEEK_WATER_PHASE={-.12f,.08f,-.04f,.14f,-.09f,.03f,.11f};
    static float weekWaterAmplitude(int weekday){return WEEK_WATER_AMPLITUDE[Math.floorMod(weekday,7)];}
    static float weekWaterFrequency(int weekday){return WEEK_WATER_FREQUENCY[Math.floorMod(weekday,7)];}
    static float weekWaterPhase(int weekday){return WEEK_WATER_PHASE[Math.floorMod(weekday,7)];}
    public static final int SOFT_PAGE_SHIFT_DP = 16;
    public static final int BOOK_OPEN_MS = 620;
    public static final int BOOK_CLOSE_MS = 520;
    public static final int NOTEBOOK_RADIUS_DP = 24;
    public static final int BOOK_COVER_RADIUS_DP = 18;
    public static final float GESTURE_RESPONSE_SECONDS = .4f;
    public static final float NAV_GESTURE_RESPONSE_SECONDS = .3f;
    public static final float NAV_TAP_RESPONSE_SECONDS = .48f;
    public static android.animation.TimeInterpolator motionEaseOut() { return new android.view.animation.PathInterpolator(.23f,1f,.32f,1f); }
    public static android.animation.TimeInterpolator motionEasePage() { return new android.view.animation.PathInterpolator(.25f,.1f,.25f,1f); }
    public static android.animation.TimeInterpolator motionEaseSoft() { return new android.view.animation.PathInterpolator(.32f,.72f,0f,1f); }
    public static int paper(boolean night) { return night?palette(0xff201f17,0xff17221c,0xff281b1d,0xff17212b,0xff1d2026):palette(0xfffcf9eb,0xffeff6ee,0xfffff1ee,0xffedf5fb,0xfff0f1f4); }
    public static int card(boolean night) { return night?palette(0xff2b2a1e,0xff25362b,0xff3a272b,0xff253544,0xff2c3038):palette(0xfffffef6,0xfff8fff6,0xfffffaf7,0xfff7fcff,0xfffafbfc); }
    public static int ink(boolean night) { return night?palette(0xfff6eed4,0xffe2efdf,0xffffe6df,0xffe2eef9,0xffe8eaf0):palette(0xff383626,0xff304f3a,0xff673b3b,0xff304e67,0xff404653); }
    public static int secondary(boolean night) { return night?palette(0xffc1b79b,0xffacc5ad,0xffd2aba7,0xffa9c0d5,0xffb5bbc8):palette(0xff686452,0xff6c8570,0xffa07872,0xff6c849a,0xff7c8290); }
    public static int line(boolean night) { return night?palette(0xff4a4532,0xff415b47,0xff644349,0xff40586c,0xff4b525f):palette(0xffe9e2c5,0xffccdfc9,0xffecd0c9,0xffcbdfea,0xffd7dce5); }
    public static int yellow() { return Color.rgb(232,181,55); }
    public static int softSurface(boolean night) {
        return night ? palette(0xff33301e,0xff47594c,0xff5d494b,0xff465766,0xff3f485a)
                : palette(0xffffefb2,0xffe0f6e4,0xffffe2de,0xffdbf0ff,0xffdce1ec);
    }
    public static int navLensTint(){return palette(yellow(),0xff69b887,0xffec9286,0xff7ab4e4,0xff9baacb);}
    public static int bottomBarAccent(boolean night, int accent) {
        return palette(night ? 0xffb49644 : 0xfff2ca4d, accent, accent, accent, accent);
    }
    public static int action(boolean night) { return night?palette(0xfff5dda0,0xffbddbbf,0xfff1c1b7,0xffbcdcf1,0xffd3d9e6):palette(0xff36331e,0xff345f40,0xff85483f,0xff345f80,0xff485368); }
}
