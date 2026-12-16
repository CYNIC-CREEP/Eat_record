package com.eatrecord.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One paper owns its long press, floating food, drop feedback, and final layout. */
final class TodayFoodDrag {
    static final class Card {
        final DayFoodEntries.Entry entry;
        final String id;
        final View row, touch, image;
        Card(DayFoodEntries.Entry entry, View row, View touch, View image) {
            this.entry=entry;
            id=entry.item.optString("id");
            this.row=row;this.touch=touch;this.image=image;
        }
    }
    static final class Drop {
        final String source, target;
        final boolean merge, after;
        Drop(String source,String target,boolean merge,boolean after) {
            this.source=source;this.target=target;this.merge=merge;this.after=after;
        }
    }
    private static final class Slot {
        final Card card;
        final RectF row, image;
        Slot(Card card,RectF row,RectF image){this.card=card;this.row=row;this.image=image;}
    }
    private static final class Shift {
        final View view;
        final float x,y;
        Shift(View view,float x,float y){this.view=view;this.x=x;this.y=y;}
        void apply(float remaining){view.setTranslationX(x*remaining);view.setTranslationY(y*remaining);}
    }

    private final TodayPaperView paper;
    private final boolean compact,night;
    private final int slop;
    private final Map<String, Card> cards = new LinkedHashMap<>();
    private final List<Slot> slots = new ArrayList<>();
    private final List<Shift> shifts = new ArrayList<>();
    private final int[] location = new int[2];
    private final Runnable scrollFrame = this::autoScroll;
    private FrameLayout viewport;
    private FrameLayout floatingMedia;
    private ScrollView scroll;
    private Card pressed, source;
    private View canceledTouch;
    private int pointer=-1;
    private boolean armed, saving;
    private float downX, downY, fingerX, fingerY, grabX, grabY;
    private float ghostX, ghostY;
    private ImageView ghost;
    private Bitmap ghostImage;
    private View marker, reveal;
    private GradientDrawable markerInk;
    private ValueAnimator animation;
    private ViewTreeObserver.OnPreDrawListener pendingLayout;
    private int generation;
    private String keptFood="",keptAngle="";

    TodayFoodDrag(TodayPaperView paper,boolean compact,boolean night) {
        this.paper=paper;this.compact=compact;this.night=night;
        slop=ViewConfiguration.get(paper.getContext()).getScaledTouchSlop();
    }

    void attach(FrameLayout viewport,ScrollView scroll,FrameLayout floatingMedia){
        this.viewport=viewport;this.scroll=scroll;this.floatingMedia=floatingMedia;
    }
    void register(Card card){cards.put(card.id,card);}
    Card card(String id){return cards.get(id);}
    void clearCards(){cards.clear();}
    boolean busy(){return armed||ghost!=null||saving;}
    String keptAngle(String id){return id.equals(keptFood)?keptAngle:"";}

    void down(View view,String id,MotionEvent event) {
        canceledTouch=null;
        if (saving || animation!=null || viewport==null || cards.size()<2) return;
        Card card=cards.get(id);
        if(card==null||card.touch!=view)return;
        pressed=card;
        pointer=event.getPointerId(0);
        downX=event.getRawX();
        downY=event.getRawY();
    }

    void arm(View view) {
        if(pressed==null||pressed.touch!=view||pointer<0||saving)return;
        armed=true;
        intercept(view,true);
    }

    boolean dispatch(View view,MotionEvent event,Runnable cancelTap) {
        int action=event.getActionMasked();
        if(canceledTouch==view){
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)canceledTouch=null;
            return true;
        }
        if(pressed==null||pressed.touch!=view)return false;
        if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN||event.findPointerIndex(pointer)<0){
            boolean consumed=armed;
            releasePointer();
            if(ghost!=null)returnToSource();
            if(consumed&&action==MotionEvent.ACTION_POINTER_DOWN)canceledTouch=view;
            return consumed;
        }
        if(action!=MotionEvent.ACTION_MOVE&&action!=MotionEvent.ACTION_UP)return false;
        fingerX=event.getRawX();
        fingerY=event.getRawY();
        if(!armed){
            if(action==MotionEvent.ACTION_UP||Math.hypot(fingerX-downX,fingerY-downY)>slop)releasePointer();
            return false;
        }
        if(action==MotionEvent.ACTION_MOVE){
            if(ghost==null&&Math.hypot(fingerX-downX,fingerY-downY)>slop){
                if(!lift()){
                    releasePointer();
                    return false;
                }
                cancelTap.run();
                intercept(view,true);
            }
            if(ghost!=null){
                followFinger();
                indicateDrop();
                queueAutoScroll();
            }
            return ghost!=null;
        }
        releasePointer();
        if(ghost==null)return false;
        Drop destination=pickDrop();
        if(destination==null){returnToSource();return true;}
        accept(destination);
        return true;
    }

    private boolean lift() {
        View image=pressed.image;
        int width=image.getWidth(),height=image.getHeight();
        if(width<=0||height<=0)return false;
        float sample=Math.min(1f,640f/Math.max(width,height));
        Bitmap captured=null;
        try{
            captured=Bitmap.createBitmap(Math.max(1,Math.round(sample*width)),Math.max(1,Math.round(sample*height)),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(captured);
            canvas.scale(sample,sample);
            image.draw(canvas);
        }catch(RuntimeException|OutOfMemoryError unavailable){
            if(captured!=null)captured.recycle();
            return false;
        }
        source=pressed;
        ghostImage=captured;
        RectF imageScreen=bounds(image);
        grabX=imageScreen.centerX()-downX;
        grabY=imageScreen.centerY()-downY;
        slots.clear();
        paper.getLocationOnScreen(location);
        float originX=location[0],originY=location[1];
        for(Card card:cards.values()){
            if(!card.row.isLaidOut())continue;
            RectF row=bounds(card.row), media=bounds(card.image);
            row.offset(-originX,-originY);media.offset(-originX,-originY);
            slots.add(new Slot(card,row,media));
        }
        marker=new View(paper.getContext());
        markerInk=new GradientDrawable();
        marker.setBackground(markerInk);
        marker.setOutlineProvider(null);
        marker.setTranslationZ(1);
        marker.setAlpha(0);
        floatingMedia.addView(marker,new FrameLayout.LayoutParams(0,0));
        ghost=new ImageView(paper.getContext());
        ghost.setScaleType(ImageView.ScaleType.FIT_XY);
        ghost.setImageBitmap(ghostImage);
        ghost.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        floatingMedia.addView(ghost,new FrameLayout.LayoutParams(width,height));
        ghost.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
        ghost.layout(0,0,width,height);
        if(ValueAnimator.areAnimatorsEnabled())
            ghost.animate().scaleX(1.035f).scaleY(1.035f).setDuration(120).setInterpolator(UiTokens.motionEaseOut()).start();
        if(ValueAnimator.areAnimatorsEnabled())
            source.row.animate().alpha(.16f).setDuration(110).setInterpolator(UiTokens.motionEaseOut()).start();
        else source.row.setAlpha(.16f);
        return true;
    }

    private void followFinger() {
        viewport.getLocationOnScreen(location);
        moveGhost(fingerX+grabX-location[0],fingerY+grabY-location[1]);
    }

    private void moveGhost(float x,float y) {
        ghostX=x;ghostY=y;
        ghost.setTranslationX(x-ghost.getWidth()/2f);
        ghost.setTranslationY(y-ghost.getHeight()/2f);
    }

    private Drop pickDrop() {
        viewport.getLocationOnScreen(location);
        float left=location[0],top=location[1],right=left+viewport.getWidth(),bottom=top+viewport.getHeight();
        if(fingerX<left||fingerX>right||fingerY<top||fingerY>bottom)return null;
        paper.getLocationOnScreen(location);
        float x=fingerX+grabX-location[0],y=fingerY+grabY-location[1];
        float minY=top-location[1],maxY=bottom-location[1];
        Slot nearest=null;
        float distance=Float.MAX_VALUE;
        for(Slot slot:slots){
            if(slot.card==source||slot.row.bottom<minY||slot.row.top>maxY)continue;
            float cx=slot.image.centerX(),cy=slot.image.centerY();
            float rx=Math.min(dp(26),slot.image.width()*.20f),ry=Math.min(dp(26),slot.image.height()*.20f);
            if(cy>=minY&&cy<=maxY&&rx>0&&ry>0){
                float dx=(x-cx)/rx,dy=(y-cy)/ry;
                if(dx*dx+dy*dy<=1f)return new Drop(source.id,slot.card.id,true,false);
            }
            float dx=compact ? (x-slot.row.centerX())*.75f : 0,dy=y-slot.row.centerY();
            float score=dx*dx+dy*dy;
            if(score<distance){distance=score;nearest=slot;}
        }
        if(nearest==null)return null;
        boolean sameRow=compact&&y>=nearest.row.top&&y<=nearest.row.bottom;
        boolean after=sameRow?x>nearest.row.centerX():y>nearest.row.centerY();
        int from=0,to=0;
        for(int i=0;i<slots.size();i++){
            if(slots.get(i).card==source)from=i;
            if(slots.get(i)==nearest)to=i;
        }
        if(to-(from<to?1:0)+(after?1:0)==from)return null;
        return new Drop(source.id,nearest.card.id,false,after);
    }

    private void indicateDrop() {
        Drop next=pickDrop();
        if(next==null){marker.setAlpha(0);return;}
        Card target=cards.get(next.target);
        RectF box=bounds(next.merge?target.image:target.row);
        viewport.getLocationOnScreen(location);
        box.offset(-location[0],-location[1]);
        float x,y,width,height;
        if(next.merge){
            width=height=dp(46);
            x=box.centerX()-width/2;y=box.centerY()-height/2;
            markerInk.setColor(Color.TRANSPARENT);
            markerInk.setStroke(dp(2),UiTokens.ink(night));
        }else{
            markerInk.setColor(UiTokens.secondary(night));
            markerInk.setStroke(0,Color.TRANSPARENT);
            width=compact?dp(3):box.width()*.75f;
            height=compact?Math.min(dp(76),box.height()*.6f):dp(3);
            x=compact?(next.after?box.right-width:box.left):box.centerX()-width/2;
            y=compact?box.centerY()-height/2:(next.after?box.bottom+dp(4):box.top-dp(5));
        }
        markerInk.setCornerRadius(dp(24));
        int w=Math.round(width),h=Math.round(height);
        FrameLayout.LayoutParams geometry=(FrameLayout.LayoutParams)marker.getLayoutParams();
        if(geometry.width!=w||geometry.height!=h){
            geometry.width=w;geometry.height=h;
            marker.setLayoutParams(geometry);
        }
        marker.setTranslationX(x);marker.setTranslationY(y);marker.setAlpha(next.merge?.8f:.72f);
    }

    private void queueAutoScroll() {
        viewport.removeCallbacks(scrollFrame);
        if(scrollStep()!=0)viewport.postOnAnimation(scrollFrame);
    }

    private int scrollStep() {
        if(!armed||ghost==null)return 0;
        viewport.getLocationOnScreen(location);
        float y=fingerY-location[1],band=dp(58);
        float pressure=y<band?(y-band)/band:y>viewport.getHeight()-band?(y-viewport.getHeight()+band)/band:0;
        int step=Math.round(Math.max(-1,Math.min(1,pressure))*dp(15));
        return step!=0&&scroll.canScrollVertically(step>0?1:-1)?step:0;
    }

    private void autoScroll() {
        int step=scrollStep();
        if(step==0)return;
        scroll.scrollBy(0,step);
        indicateDrop();
        viewport.postOnAnimation(scrollFrame);
    }

    private void accept(Drop destination) {
        saving=true;
        int token=++generation;
        paper.placeFood(destination,day->{
            if(token!=generation||ghost==null)return;
            saving=false;
            if(day==null){returnToSource();return;}
            Map<String,RectF> previous=new LinkedHashMap<>();
            for(Card card:cards.values())previous.put(card.id,bounds(card.row));
            Map<String,TodayPaperView.Preview> previews=new LinkedHashMap<>();
            if(destination.merge){
                Card target=cards.get(destination.target);
                keptFood=target.id;
                keptAngle=target.image instanceof FoodPhotoDeck?((FoodPhotoDeck)target.image).selectedFile()
                        :FoodPhotos.address(FoodPhotos.cover(target.entry.item));
                capture(target,previews);
                capture(source,previews);
            }
            source.row.animate().cancel();
            paper.replaceFoodEntries(day,previews);
            ViewTreeObserver observer=paper.getViewTreeObserver();
            pendingLayout=()->{
                removeLayoutListener();
                if(token==generation&&ghost!=null)animateNewOrder(destination,previous);
                return true;
            };
            observer.addOnPreDrawListener(pendingLayout);
        });
    }

    private static void capture(Card card,Map<String,TodayPaperView.Preview> previews) {
        for(JSONObject angle:FoodPhotos.all(card.entry.item)){
            String file=FoodPhotos.address(angle);
            if(previews.containsKey(file))continue;
            TodayPaperView.Preview preview=TodayPaperView.previewSnapshot(card.image,file);
            if(preview!=null)previews.put(file,preview);
        }
    }

    private void animateNewOrder(Drop destination,Map<String,RectF> previous) {
        shifts.clear();
        RectF visible=bounds(viewport);
        for(Card card:cards.values()){
            RectF old=previous.get(card.id),now=bounds(card.row);
            if(card.id.equals(destination.source)||old==null||!(RectF.intersects(old,visible)||RectF.intersects(now,visible)))continue;
            Shift shift=new Shift(card.row,old.left-now.left,old.top-now.top);
            shift.apply(1);
            shifts.add(shift);
        }
        Card landing=cards.get(destination.merge?destination.target:destination.source);
        if(landing==null){clearMotion();return;}
        RectF end=bounds(landing.image);
        for(Shift shift:shifts)if(shift.view==landing.row)end.offset(-shift.x,-shift.y);
        if(!destination.merge){reveal=landing.row;reveal.setAlpha(0);}
        settle(end,destination.merge);
    }

    private void returnToSource() {
        if(source==null){clearMotion();return;}
        source.row.animate().cancel();
        reveal=source.row;
        settle(bounds(source.image),false);
    }

    private void settle(RectF screen,boolean merged) {
        if(ghost==null){clearMotion();return;}
        ghost.animate().cancel();
        marker.setAlpha(0);
        viewport.getLocationOnScreen(location);
        float x=screen.centerX()-location[0],y=screen.centerY()-location[1];
        float startX=ghostX,startY=ghostY,startScale=ghost.getScaleX();
        float startAlpha=reveal==null?0:reveal.getAlpha();
        animation=ValueAnimator.ofFloat(0,1);
        animation.setDuration(ValueAnimator.areAnimatorsEnabled()?210:0);
        animation.setInterpolator(UiTokens.motionEaseOut());
        animation.addUpdateListener(a->{
            float t=(float)a.getAnimatedValue();
            moveGhost(startX+(x-startX)*t,startY+(y-startY)*t);
            float scale=startScale+((merged?.94f:1)-startScale)*t;
            ghost.setScaleX(scale);ghost.setScaleY(scale);
            float handoff=Math.max(0,(t-.62f)/.38f);
            if(reveal!=null)reveal.setAlpha(startAlpha+(1-startAlpha)*handoff);
            ghost.setAlpha(1-handoff);
            for(Shift shift:shifts)shift.apply(1-t);
        });
        animation.addListener(new AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(Animator finished){
                if(animation==finished)clearMotion();
            }
        });
        animation.start();
    }

    private void releasePointer(){
        if(pressed!=null)intercept(pressed.touch,false);
        pressed=null;pointer=-1;armed=false;
        if(viewport!=null)viewport.removeCallbacks(scrollFrame);
    }

    private void removeLayoutListener(){
        if(pendingLayout==null)return;
        if(paper.getViewTreeObserver().isAlive())paper.getViewTreeObserver().removeOnPreDrawListener(pendingLayout);
        pendingLayout=null;
    }

    void detach(){
        boolean inProgress=busy();
        generation++;
        releasePointer();
        canceledTouch=null;
        saving=false;
        if(inProgress)clearMotion();
    }

    private void clearMotion(){
        removeLayoutListener();
        ValueAnimator active=animation;animation=null;
        if(active!=null)active.cancel();
        for(Shift shift:shifts)shift.apply(0);
        shifts.clear();
        if(source!=null){source.row.animate().cancel();source.row.setAlpha(1);}
        if(reveal!=null)reveal.setAlpha(1);
        if(ghost!=null){
            ghost.animate().cancel();
            floatingMedia.removeView(ghost);
            ghost.setImageDrawable(null);
        }
        if(marker!=null)floatingMedia.removeView(marker);
        if(ghostImage!=null)ghostImage.recycle();
        marker=null;ghost=null;ghostImage=null;reveal=null;source=null;
        keptFood=keptAngle="";
        paper.foodPlacementSettled();
    }

    private RectF bounds(View view) {
        view.getLocationOnScreen(location);
        return new RectF(location[0],location[1],location[0]+view.getWidth(),location[1]+view.getHeight());
    }
    private int dp(int value) { return PaperComponents.dp(paper.getContext(),value); }
    private static void intercept(View view,boolean active){
        ViewParent parent=view.getParent();
        if(parent!=null)parent.requestDisallowInterceptTouchEvent(active);
    }
}
