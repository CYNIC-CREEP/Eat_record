package com.eatrecord.app;
import java.util.HashSet;
public final class ThemeTokensTest {
    private static int checks;
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);checks++;}
    private static double luminance(int value){double total=0;double[] weights={.2126,.7152,.0722};for(int i=0;i<3;i++){double channel=((value>>>(16-i*8))&255)/255d;total+=weights[i]*(channel<=.04045?channel/12.92:Math.pow((channel+.055)/1.055,2.4));}return total;}
    private static double contrast(int a,int b){double x=luminance(a),y=luminance(b);return(Math.max(x,y)+.05)/(Math.min(x,y)+.05);}
    private static int blend(int base, int tint, double fraction) {
        int color = 0xff000000;
        for (int shift : new int[]{16, 8, 0}) {
            int channel = (base >>> shift) & 255;
            int target = (tint >>> shift) & 255;
            color |= (int) Math.round(channel + (target - channel) * fraction) << shift;
        }
        return color;
    }
    public static void main(String[] args){
        UiTokens.configure("yellow");
        check(UiTokens.paper(false)==0xfffcf9eb&&UiTokens.card(false)==0xfffffef6&&UiTokens.ink(false)==0xff383626&&UiTokens.line(false)==0xffe9e2c5,"warm yellow day palette");
        check(UiTokens.paper(true)==0xff201f17&&UiTokens.card(true)==0xff2b2a1e&&UiTokens.ink(true)==0xfff6eed4&&UiTokens.action(true)==0xfff5dda0,"warm yellow night palette");
        for (boolean night : new boolean[]{false, true}) {
            int surface = UiTokens.card(night);
            int gold = UiTokens.bottomBarAccent(night, 0xff80650a);
            int strongFill = blend(surface, gold, night ? .58 : .78);
            int softFill = blend(surface, gold, night ? .34 : .56);
            check(contrast(UiTokens.ink(night), strongFill)>=4.5, "pen contrast on strong gradient end");
            check(contrast(UiTokens.ink(night), softFill)>=4.5, "pen contrast on soft gradient end");
            check(contrast(UiTokens.secondary(night), surface)>=4.5, "unselected icons on dock");
        }
        UiTokens.configure("green");
        check(UiTokens.bottomBarAccent(false, 0xff448553)==0xff448553, "other themes retain their dock accents");
        for(boolean night:new boolean[]{false,true}){
            HashSet<Integer> papers=new HashSet<>(),cards=new HashSet<>(),inks=new HashSet<>(),actions=new HashSet<>();
            for(String mode:new String[]{"yellow","green","red","blue","night"}){UiTokens.configure(mode);papers.add(UiTokens.paper(night));cards.add(UiTokens.card(night));inks.add(UiTokens.ink(night));actions.add(UiTokens.action(night));check(contrast(UiTokens.ink(night),UiTokens.paper(night))>=4.5,"paper text contrast");check(contrast(UiTokens.ink(night),UiTokens.card(night))>=4.5,"card text contrast");check(contrast(night?UiTokens.paper(true):0xffffffff,UiTokens.action(night))>=4.5,"action label contrast");}
            check(papers.size()==5&&cards.size()==5&&inks.size()==5&&actions.size()==5,"global theme colors differ beyond nav");
        }
        UiTokens.configure("yellow");System.out.println("PASS: "+checks+" theme palette/baseline/contrast checks");
    }
}
