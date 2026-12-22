package com.ajadi.keys;

/** Normal keyboard variants; all dimensions are bounded by the normal IME window. */
final class KeyboardPlacement {
    static final int STANDARD=0, ONE_HAND=1, FLOATING=2, SPLIT=3;
    private KeyboardPlacement(){}
    static int clamp(int x,int min,int max){return Math.max(min,Math.min(x,max));}
    static int mode(int x){return clamp(x,STANDARD,SPLIT);}
    static int widthPercent(int x){return clamp(x,65,95);}
    static int position(int x){return clamp(x,0,100);}
    static int liftDp(int x,int max){return clamp(x,0,max);}
    static int gapDp(int x){return clamp(x,12,84);}
    static int left(int available,int width,int position){
        return Math.max(0,available-width)*position(position)/100;
    }
}
