package com.eatrecord.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/** Three retained root sheets. Input frames only update render transforms, never create pages. */
final class RootPagePager extends FrameLayout {
    interface Listener {
        void onProgress(float position);
        void onTarget(int index);
        default void onRelease(int index,float velocityPagesPerSecond){onTarget(index);}
        void onRest(int index);
        default boolean canOwnInput(){return true;}
        default ScrollView arrivingScroll() { return null; }
    }
    private final View[] pages;
    private final Listener listener;
    private final RootPageMotion motion;
    private final GestureSpring gestureSpring,tapSpring;
    private final int[] focusPolicies=new int[3];
    private boolean frozen,homeOwned,ownershipKnown;
    private ScrollView scrollDuringArrival;
    RootPagePager(Context context,View[] pages,int selected,Listener listener){
        super(context);this.pages=pages;this.listener=listener;motion=new RootPageMotion(selected);
        setClipChildren(true);setClipToPadding(true);setFocusable(true);setClickable(true);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GestureSpring.Listener updates=new GestureSpring.Listener(){
            public void onUpdate(float value){
                motion.animate(value/Math.max(1,getWidth()));
                // Clamped release momentum must not leave an invisible settling lock.
                if(!motion.isDragging()&&Math.abs(motion.position()-motion.target())<.0001f){
                    cancelSprings();motion.finish();positionPages();if(RootPagePager.this.listener!=null)RootPagePager.this.listener.onRest(motion.target());
                }else positionPages();
            }
            public void onEnd(){motion.finish();positionPages();if(RootPagePager.this.listener!=null)RootPagePager.this.listener.onRest(motion.target());}
        };
        gestureSpring=new GestureSpring(updates,UiTokens.GESTURE_RESPONSE_SECONDS);
        tapSpring=new GestureSpring(updates,UiTokens.NAV_TAP_RESPONSE_SECONDS);
        for(int i=0;i<pages.length;i++){
            if(pages[i] instanceof ViewGroup)focusPolicies[i]=((ViewGroup)pages[i]).getDescendantFocusability();
            addView(pages[i],new LayoutParams(-1,-1));
        }
        positionPages();
    }
    View page(int index){return pages[Math.max(0,Math.min(2,index))];}
    View selectedPage(){return page(motion.target());}
    float position(){return motion.position();}
    int target(){return motion.target();}
    boolean isInteracting(){return motion.isDragging()||isAnimating();}
    boolean isAnimating(){return gestureSpring.isRunning()||tapSpring.isRunning();}
    boolean isDragging(){return motion.isDragging();}
    boolean isFrozen(){return frozen;}
    boolean ownsView(View view){
        if(frozen||isInteracting()||!canOwnInput())return false;
        View node=view;View owner=selectedPage();
        if(view==owner)return true;
        if(owner instanceof AdvisorPager){if(((AdvisorPager)owner).interacting())return false;owner=((AdvisorPager)owner).selectedPage();}
        while(node!=null&&node!=this){if(node==owner)return true;ViewParent parent=node.getParent();node=parent instanceof View?(View)parent:null;}
        return false;
    }
    void grab(){cancelSprings();motion.grab(Math.round(motion.position()));positionPages();}
    void drag(float dx){motion.drag(-dx/Math.max(1,getWidth()));positionPages();}
    void release(float velocity,boolean cancelled){
        float pagesVelocity=-velocity/Math.max(1,getWidth());
        motion.release(pagesVelocity,cancelled);
        if(listener!=null)listener.onRelease(motion.target(),pagesVelocity);start(false,pagesVelocity);
    }
    void select(int index,boolean animated){
        cancelSprings();motion.select(index);frozen=false;
        for(int i=0;i<pages.length;i++)if(i!=motion.target())pages[i].clearFocus();
        if(listener!=null)listener.onTarget(motion.target());
        if(!animated){motion.finish();positionPages();if(listener!=null)listener.onRest(motion.target());}
        else start(true,0);
    }
    void freeze(){
        frozen=true;cancelSprings();if(motion.isDragging())motion.release(0,true);updateOwnership();
    }
    void resume(){if(!frozen)return;frozen=false;if(listener!=null)listener.onTarget(motion.target());start(false,0);}
    private boolean canOwnInput(){return listener==null||listener.canOwnInput();}
    void refreshOwnership(){positionPages();}
    private void start(boolean tap,float velocity){
        cancelSprings();
        if(frozen)return;
        if(!UiTokens.ROOT_TAB_SLIDE_ANIMATIONS_ENABLED||!ValueAnimator.areAnimatorsEnabled()||!isAttachedToWindow()||getWidth()<=0){motion.finish();positionPages();if(listener!=null)listener.onRest(motion.target());return;}
        GestureSpring spring=tap?tapSpring:gestureSpring;
        spring.start(motion.position()*getWidth(),motion.target()*getWidth(),velocity*getWidth());positionPages();
    }
    private void cancelSprings(){gestureSpring.cancel();tapSpring.cancel();}
    private void positionPages(){
        float value=motion.position();int logical=motion.target();
        setTag(logical==0?"main_peer_today":logical==1?"main_peer_footprints":"main_peer_me");
        for(int i=0;i<pages.length;i++){
            View page=pages[i];float x=(i-value)*getWidth();
            boolean active=!frozen&&!isInteracting()&&canOwnInput()&&i==logical;
            page.setTranslationX(x);page.setTranslationY(0);page.setScaleX(1);page.setScaleY(1);
            page.setAlpha(1);
            page.setVisibility(Math.abs(i-value)<1.001f?View.VISIBLE:View.INVISIBLE);
            page.setImportantForAccessibility(active?View.IMPORTANT_FOR_ACCESSIBILITY_AUTO:View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if(page instanceof ViewGroup)((ViewGroup)page).setDescendantFocusability(active?focusPolicies[i]:ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
        updateOwnership();if(listener!=null)listener.onProgress(value);invalidate();
    }
    private void updateOwnership(){
        boolean active=!frozen&&!isInteracting()&&canOwnInput()&&motion.target()==0&&(!(pages[0] instanceof AdvisorPager)||((AdvisorPager)pages[0]).atToday());
        if(ownershipKnown&&active==homeOwned)return;ownershipKnown=true;homeOwned=active;
        View day=pages[0].findViewWithTag("today_day_pager"),calendar=pages[0].findViewWithTag("home_calendar");
        if(day instanceof TodayDayPager)((TodayDayPager)day).setRootActive(active);
        if(calendar instanceof HomeCalendarView)((HomeCalendarView)calendar).setRootActive(active);
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (!canOwnInput() || motion.isDragging()) return true;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && isAnimating()) {
            // The arriving sheet can take input as soon as it is under the finger.
            // Never route a tap to the departing sheet.
            float x = event.getX() - selectedPage().getX();
            if (x < 0 || x >= selectedPage().getWidth()) return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            // An early vertical drag may start before the incoming list reaches this X.
            // Feed just its scroll handler, so the same gesture can scroll without clicking a row.
            scrollDuringArrival = isAnimating() && canOwnInput() && listener != null
                    ? listener.arrivingScroll() : null;
        }
        if (scrollDuringArrival == null) return super.onTouchEvent(event);
        scrollDuringArrival.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) scrollDuringArrival = null;
        return true;
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        super.onLayout(changed,l,t,r,b);positionPages();
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        super.onSizeChanged(w,h,ow,oh);
        if(ow>0&&(w!=ow||h!=oh)){cancelSprings();motion.reset(motion.target());positionPages();if(listener!=null)listener.onRest(motion.target());}
    }
    @Override protected void onDetachedFromWindow(){
        scrollDuringArrival = null;
        freeze();
        super.onDetachedFromWindow();
    }
}
