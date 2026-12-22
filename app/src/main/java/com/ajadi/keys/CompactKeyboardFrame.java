package com.ajadi.keys;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/** Full IME background/insets with a measured, physically left/right anchored keyboard. */
final class CompactKeyboardFrame extends FrameLayout {
    private boolean enabled,right=true;
    private int placement,x,lift;
    private int percent=CompactLayout.DEFAULT_PERCENT;
    CompactKeyboardFrame(Context context){super(context);setLayoutDirection(View.LAYOUT_DIRECTION_LTR);}
    void configure(boolean compact,int widthPercent,boolean anchorRight){
        int next=widthPercent;
        if(enabled==compact&&percent==next&&right==anchorRight)return;
        enabled=compact;percent=next;right=anchorRight;requestLayout();
    }
    void setPlacement(int mode,int horizontal,int bottomLift){
        if(placement==mode&&x==horizontal&&lift==bottomLift)return;
        placement=mode;x=horizontal;lift=bottomLift;requestLayout();
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        if(getChildCount()>0){
            View child=getChildAt(0);
            LayoutParams lp=(LayoutParams)child.getLayoutParams();
            int available=Math.max(0,MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight());
            int min=Math.round(CompactLayout.MIN_WIDTH_DP*getResources().getDisplayMetrics().density);
            boolean positioned=placement==KeyboardPlacement.ONE_HAND||placement==KeyboardPlacement.FLOATING;
            int width=available;
            if(positioned)width=Math.min(available,Math.max(Math.round(min*0.78f),Math.round(available*percent/100f)));
            else if(enabled&&available>0)width=CompactLayout.width(available,min,percent,true,true);
            lp.width=(positioned||enabled)&&available>0?width:LayoutParams.MATCH_PARENT;
            lp.leftMargin=positioned?KeyboardPlacement.left(available,width,x):0;
            lp.bottomMargin=placement==KeyboardPlacement.FLOATING?lift:0;
            // START/END are physical left/right because the frame is explicitly LTR.
            lp.gravity=Gravity.BOTTOM|(!positioned&&enabled&&right?Gravity.END:Gravity.START);
        }
        super.onMeasure(widthSpec,heightSpec);
    }
}
