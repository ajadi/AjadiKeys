package com.ajadi.keys;

/** Per-pointer timing; a successful tap+hold word deletion consumes the entire press. */
final class BackspacePress {
    static final long REPEAT_MS=350, CHARACTER_INTERVAL_MS=75, WORD_START_MS=2000, WORD_INTERVAL_MS=300;
    enum Repeat { NONE, CHARACTER, WORD }
    // Accepted for version 1 settings backups only. These preferences no longer control input.
    static final int DEFAULT_CLEAR_MS=2000;
    static final String CLEAR_PREF="clearFieldHoldMs";
    static final String MODE_PREF="clearFieldGesture", HOLD_MODE="hold", TRIPLE_MODE="triple";
    static final int[] CLEAR_OPTIONS_MS={800,1000,1500,2000,2500,3000,4000,5000};
    static int clearDelay(int saved){
        for(int value:CLEAR_OPTIONS_MS)if(saved==value)return value;
        return DEFAULT_CLEAR_MS;
    }
    private long down;
    private boolean active,acted,word,allowWordRepeat;
    void begin(long time,boolean allowWordRepeat){
        down=time;this.allowWordRepeat=allowWordRepeat;active=true;acted=word=false;
    }
    boolean active(){return active;}
    long down(){return down;}
    boolean canTryWord(){return active&&!acted;}
    void wordDone(){if(canTryWord()){acted=word=true;}}
    Repeat repeat(long now){
        if(!active||word||now-down<REPEAT_MS)return Repeat.NONE;
        acted=true;
        return allowWordRepeat&&now-down>=WORD_START_MS?Repeat.WORD:Repeat.CHARACTER;
    }
    long nextDelay(long now){
        if(!allowWordRepeat)return CHARACTER_INTERVAL_MS;
        long untilWords=WORD_START_MS-(now-down);
        return untilWords<=0?WORD_INTERVAL_MS:Math.min(CHARACTER_INTERVAL_MS,untilWords);
    }
    boolean release(){boolean tap=active&&!acted;cancel();return tap;}
    void cancel(){active=false;}
}
