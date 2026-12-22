package com.ajadi.keys;

import android.view.KeyEvent;

/** One-shot local modifier state. No held native event survives a key dispatch. */
final class ComputerKeyboard {
    static final int CTRL=1,ALT=2,SHIFT=4,SUPER=8,CAPS=16;
    static final int QWERTY=0, FUNCTIONS=1, SYMBOLS=2;
    private int modifiers;
    private boolean caps;
    int page;
    void toggle(int flag){modifiers^=flag;}
    boolean armed(int flag){return (modifiers&flag)!=0;}
    boolean caps(){return caps;}
    void toggleCaps(){caps=!caps;}
    int consume(){int result=modifiers;modifiers=0;return result;}
    void reset(){modifiers=0;caps=false;page=QWERTY;}
    static boolean wideLayout(int availableWidthDp,int availableHeightDp,boolean landscape){
        return landscape?availableWidthDp>=480:availableWidthDp>=600&&availableHeightDp>=480;
    }
    /** Keep seven rows, including the taller arrow cluster, inside a landscape input budget. */
    static int landscapeKeyHeight(int availableHeightDp){
        int budget=Math.min(250,availableHeightDp*2/3);
        return Math.max(19,Math.min(29,(budget-64)/6-4));
    }
    static int landscapeArrowHeight(int availableHeightDp){
        return Math.max(17,Math.min(23,landscapeKeyHeight(availableHeightDp)-2));
    }
    static int meta(int flags){
        return ((flags&CTRL)!=0?KeyEvent.META_CTRL_ON|KeyEvent.META_CTRL_LEFT_ON:0)
                |((flags&ALT)!=0?KeyEvent.META_ALT_ON|KeyEvent.META_ALT_LEFT_ON:0)
                |((flags&SHIFT)!=0?KeyEvent.META_SHIFT_ON|KeyEvent.META_SHIFT_LEFT_ON:0)
                |((flags&SUPER)!=0?KeyEvent.META_META_ON|KeyEvent.META_META_LEFT_ON:0)
                |((flags&CAPS)!=0?KeyEvent.META_CAPS_LOCK_ON:0);
    }
    static int modifierKey(int flag){
        if(flag==CTRL)return KeyEvent.KEYCODE_CTRL_LEFT;
        if(flag==ALT)return KeyEvent.KEYCODE_ALT_LEFT;
        if(flag==SUPER)return KeyEvent.KEYCODE_META_LEFT;
        return KeyEvent.KEYCODE_SHIFT_LEFT;
    }
    static char landscapeLetter(KeyLayout.Language language,char physical){
        String positions="qwertyuiop[]\\asdfghjkl;'zxcvbnm,./";
        int index=positions.indexOf(physical);
        if(index<0||language==KeyLayout.Language.EN)return physical;
        String mapped=language==KeyLayout.Language.RU
                ?"йцукенгшщзхъ\\фывапролджэячсмитьбю."
                :"/'קראטוןםפ][\\שדגכעיחלךף,זסבהנמצתץ.";
        return mapped.charAt(index);
    }
    static int keyCode(char c){
        if(c>='a'&&c<='z')return KeyEvent.KEYCODE_A+c-'a';
        if(c>='0'&&c<='9')return KeyEvent.KEYCODE_0+c-'0';
        switch(c){
            case '-':return KeyEvent.KEYCODE_MINUS;
            case '=':return KeyEvent.KEYCODE_EQUALS;
            case '[':return KeyEvent.KEYCODE_LEFT_BRACKET;
            case ']':return KeyEvent.KEYCODE_RIGHT_BRACKET;
            case '\\':return KeyEvent.KEYCODE_BACKSLASH;
            case ';':return KeyEvent.KEYCODE_SEMICOLON;
            case '\'':return KeyEvent.KEYCODE_APOSTROPHE;
            case ',':return KeyEvent.KEYCODE_COMMA;
            case '.':return KeyEvent.KEYCODE_PERIOD;
            case '/':return KeyEvent.KEYCODE_SLASH;
            case '`':return KeyEvent.KEYCODE_GRAVE;
            default:throw new IllegalArgumentException("Unsupported keyboard key");
        }
    }
}
