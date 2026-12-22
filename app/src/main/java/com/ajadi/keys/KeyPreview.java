package com.ajadi.keys;

import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.PopupWindow;
import android.widget.TextView;

/** Visual feedback for the key label only. It reads no editor text and takes no touch events. */
final class KeyPreview {
    private final View owner;
    private final PopupWindow window;

    KeyPreview(KeyButton key,View keyboard,KeyboardPalette palette) {
        owner=key;
        float density=key.getResources().getDisplayMetrics().density;
        Rect screen=new Rect();
        key.getWindowVisibleDisplayFrame(screen);
        int[] position=new int[2], keyboardPosition=new int[2];
        key.getLocationOnScreen(position);keyboard.getLocationOnScreen(keyboardPosition);
        int minX=Math.max(screen.left,keyboardPosition[0]);
        int maxX=Math.min(screen.right,keyboardPosition[0]+keyboard.getWidth());
        int width=Math.max(1,Math.min(maxX-minX,Math.max(Math.round(52*density),key.getWidth()+Math.round(12*density))));
        int height=Math.max(1,Math.min(screen.height(),Math.round(58*density)));
        int left=Math.max(minX,Math.min(maxX-width,position[0]+(key.getWidth()-width)/2));
        int top=Math.max(screen.top,Math.min(screen.bottom-height,position[1]-height));
        TextView glyph=new TextView(key.getContext());
        glyph.setGravity(Gravity.CENTER);
        glyph.setSingleLine(true);
        glyph.setText(key.getText());
        glyph.setTextSize(31);
        glyph.setTextColor(palette.text);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable shape=new GradientDrawable();
        shape.setColor(palette.background);
        shape.setCornerRadius(11*density);
        shape.setStroke(Math.max(1,Math.round(density)),palette.actionPressed);
        glyph.setBackground(shape);
        window=new PopupWindow(glyph,width,height,false);
        window.setTouchable(false);
        window.setClippingEnabled(false);
        window.setAnimationStyle(0);
        window.setElevation(5*density);
        // LEFT is deliberate: the position above is in physical screen coordinates, also in RTL.
        window.showAsDropDown(key,left-position[0],top-position[1]-key.getHeight(),Gravity.LEFT);
    }
    boolean isFor(View key){return owner==key;}
    void dismiss(){window.dismiss();}
}
