package com.ajadi.keys;

/** Direction-only recognition and an editor-bound, text-free confirmation. */
final class BackspaceSwipe {
    static final int NONE=0, LEFT=-1, RIGHT=1, UP=2;
    private static final float DOMINANCE=1.5f;
    static int direction(float dx,float dy,boolean allowUp) {
        if(Math.abs(dx)>Math.abs(dy)*DOMINANCE)return dx<0?LEFT:RIGHT;
        if(allowUp&&-dy>Math.abs(dx)*DOMINANCE)return UP;
        return NONE;
    }
    static boolean complete(int intent,float dx,float dy,float horizontalMin,float upMin,boolean allowUp) {
        if(intent==NONE||direction(dx,dy,allowUp)!=intent)return false;
        return intent==UP?-dy>=upMin:Math.abs(dx)>=horizontalMin;
    }
    static final class ClearRequest {
        private final Object editor,connection;
        private final int start,end;
        ClearRequest(Object editor,Object connection,int start,int end){
            this.editor=editor;this.connection=connection;this.start=start;this.end=end;
        }
        boolean matches(Object editor,Object connection,int start,int end,boolean eligible){
            return eligible&&this.editor!=null&&this.connection!=null&&this.editor==editor
                    &&this.connection==connection&&this.start>=0&&this.end>=0&&this.start==start&&this.end==end;
        }
    }
}
