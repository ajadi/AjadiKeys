package com.ajadi.keys;

import android.content.SharedPreferences;
import android.content.ComponentName;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.Context;
import android.content.res.Configuration;
import android.view.inputmethod.InputMethodManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.Window;
import android.text.InputType;
import android.text.TextUtils;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Supplier;
import java.util.ArrayDeque;
import java.util.List;

/** A native IME: all keystrokes go exclusively to the active editor. */
public final class AjadiImeService extends InputMethodService {
    private KeyboardSurface keyboard;
    private CompactKeyboardFrame keyboardFrame;
    private KeyButton shiftKey;
    private LanguageCycle cycle;
    private KeyboardPalette palette = KeyboardPalette.LIGHT;
    private boolean transparentTheme;
    private int surfaceColor;
    private android.graphics.drawable.Drawable normalWindowBackground;
    private boolean windowBackgroundSaved;
    private final Handler touchHandler = new Handler(Looper.getMainLooper());
    private final Handler digitPasteHandler=new Handler(Looper.getMainLooper());
    private String digitPasteText,digitPastePackage;
    private int digitPasteIndex;
    private long digitPasteDeadline;
    private final Runnable digitPasteStep=this::sendNextPastedDigit;
    private AlternatePopup alternatePopup;
    private boolean textEditPanel,textEditSelect;
    private int placementDragWidth=-1,placementDragX=-1,placementDragLift=-1,placementDragGap=-1;
    private final java.util.List<View> placementGaps=new java.util.ArrayList<>();

    private EditorInfo textEditEditor;
    private InputConnection textEditConnection;

    private KeyPreview keyPreview;
    private boolean holdActive;
    private long touchEpoch;
    private BackspaceSwipe.ClearRequest pendingClear;
    private final WordDeleteGesture wordDelete=new WordDeleteGesture();
    private ClipboardHistory clipboardHistory;
    private boolean clipboardPanel, loginConfirmPanel, translationMode, emojiPanel, computerPanel;
    private final ComputerKeyboard computer=new ComputerKeyboard();
    private boolean computerWideRendered,computerCompactPanel;
    private boolean manualCase;
    private boolean layoutPanel,languagePickerPanel;
    private String layoutOriginal;
    private CursorWord layoutWord;
    private EditorInfo layoutOrigin;
    private InputConnection layoutConnection;
    private int layoutStart,layoutEnd;
    private DeleteUndo deleteUndo;
    private static final class DeleteUndo {
        final InputConnection connection; final EditorInfo editor;final String text;final int caret;
        final String before,after;
        DeleteUndo(InputConnection connection,EditorInfo editor,String text,int caret,String before,String after){
            this.connection=connection;this.editor=editor;this.text=text;this.caret=caret;this.before=before;this.after=after;
        }
    }
    private int emojiCategory;
    private boolean emojiSearch,clipboardSaved;
    private String emojiQuery="";
    private KeyLayout.Language emojiSearchLanguage=KeyLayout.Language.RU;
    private int emojiSuggestionIndex=-1,shortcutSuggestionIndex=-1;
    private PersonalEntries personalEntries;
    private EmojiCatalog emojiCatalog;
    private TranslationController translationController;
    private VoiceController voiceController;
    private VoiceRecorder voiceRecorder;
    private VoicePanel voicePanel;
    private boolean voiceMode,voiceRecording,voiceBusy;
    private long voiceGeneration;
    private String voiceLanguage="auto",voiceStatus="",voiceResult="";
    private EditorInfo voiceOrigin;
    private int voiceAnchorStart,voiceAnchorEnd;
    private TranslationPanel translationPanel;
    private final StringBuilder translationDraft=new StringBuilder();
    private String draftDeleted;
    private String translationOutput="",translationStatus="",translationSelected;
    private KeyLayout.Language translationFrom=KeyLayout.Language.RU,translationTo=KeyLayout.Language.EN;
    private EditorInfo translationOrigin;
    private int translationAnchorStart,translationAnchorEnd;
    private boolean translationBusy,translationModelsReady;
    private SavedLogins savedLogins;
    private SystemInlineAutofill systemInline;
    private final WordSession wordSession = new WordSession();
    private CursorWord editingWord;
    private final ArrayDeque<Integer> expectedSelections = new ArrayDeque<>();
    private SuggestionRepository predictionRepository;
    private SuggestionStrip suggestionStrip;
    private final KeyButton[] suggestionKeys = new KeyButton[3];
    private final String[] suggestedWords = new String[3];
    private CorrectionEngine.Candidate correctionCandidate;
    private int correctionIndex=-1, keepIndex=-1;
    private String suppressedCorrection;
    private UndoCorrection undoCorrection;
    private static final class UndoCorrection {
        final WordSession.Snapshot before;
        final KeyLayout.Language oldLayout, target;
        final String replacement, word,original;
        final CorrectionEngine.Kind kind;
        final int editingCaretOffset;
        UndoCorrection(WordSession.Snapshot before,KeyLayout.Language oldLayout,
                       KeyLayout.Language target,String replacement,String word,String original,CorrectionEngine.Kind kind,int editingCaretOffset) {
            this.before=before;this.oldLayout=oldLayout;this.target=target;
            this.replacement=replacement;this.word=word;this.original=original;this.kind=kind;this.editingCaretOffset=editingCaretOffset;
        }
    }
    private final android.content.BroadcastReceiver packChanges=new android.content.BroadcastReceiver(){
        @Override public void onReceive(android.content.Context context,android.content.Intent intent){
            android.net.Uri uri=intent.getData();
            if(uri==null)return;
            String name=uri.getSchemeSpecificPart();
            if(name==null)return;
            if(name.startsWith(LanguagePack.PREFIX))refreshLanguagePacks();
            else if((EngineContract.VOICE.equals(name)&&voiceMode)||(EngineContract.TRANSLATION.equals(name)&&translationMode)){
                clearVoice();clearTranslation();
                if(keyboard!=null&&isInputViewShown())render();
            }
        }
    };
    private void refreshLanguagePacks(){
        if(predictionRepository!=null&&predictionRepository.refreshPacks()){
            resetWordSession();
            if(keyboard!=null&&isInputViewShown()&&!clipboardPanel&&!voiceMode&&!translationMode&&!loginConfirmPanel&&!emojiPanel&&!computerPanel)render();
        }
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener clipboardPreference = (prefs, key) -> {
        if ("clipboardHistory".equals(key) && clipboardHistory != null) {
            clipboardHistory.setEnabled(prefs.getBoolean("clipboardHistory", true));
            if (clipboardPanel) renderClipboardPanel();
        } else if("compactLandscape".equals(key)||"compactWidth".equals(key)||"compactRight".equals(key)||"placementMode".equals(key)||"showTextEditor".equals(key)) {
            configureKeyboardFrame();
            if(keyboard!=null&&isInputViewShown()&&!clipboardPanel&&!voiceMode&&!translationMode&&!loginConfirmPanel&&!emojiPanel&&!computerPanel)render();
        } else if("systemAutofill".equals(key)) {
            if(Build.VERSION.SDK_INT>=30 && systemInline!=null && !prefs.getBoolean("systemAutofill",true))systemInline.clear();
        } else if(key!=null&&key.startsWith("languagePackEnabled_")){
            refreshLanguagePacks();
        } else if ("suggestions".equals(key) || "learnStyle".equals(key) || "suggestionDisplay".equals(key)
                || "autocorrect".equals(key) || "wrongLayout".equals(key) || "autoLanguage".equals(key)
                || "savedLogins".equals(key) || "showTranslator".equals(key) || "showVoice".equals(key) || "showAiButton".equals(key) || "showGlobe".equals(key) || "showEmoji".equals(key) || "showComputer".equals(key) || "autoCapitalize".equals(key)) {
            if("showTranslator".equals(key)&&!prefs.getBoolean("showTranslator",true))clearTranslation();
            if("showVoice".equals(key)&&!prefs.getBoolean("showVoice",true))clearVoice();
            if("showComputer".equals(key)&&!prefs.getBoolean("showComputer",false))closeComputer();
            if("autoCapitalize".equals(key)){manualCase=false;if(!prefs.getBoolean("autoCapitalize",false)&&!this.capsLock)this.shifted=false;}
            resetWordSession();
            if (keyboard != null && isInputViewShown() && !clipboardPanel) render();
        }
    };
    private KeyLayout.Language language = KeyLayout.Language.RU;
    private boolean symbols, secondSymbols, shifted, capsLock;
    private long lastShift;
    private EditorInfo editor;
    private int selectionStart = -1, selectionEnd = -1;
    private static final int KEY = 0, ACTION = 1, ACCENT = 2;
    private SharedPreferences preferences() {
        return getSharedPreferences("appearance", MODE_PRIVATE);
    }

    @Override public void onCreate() {
        super.onCreate();
        SharedPreferences prefs = preferences();
        language = KeyLayout.parse(prefs.getString("language", "RU"));
        cycle = new LanguageCycle(language,
                KeyLayout.parse(prefs.getString("primaryA", "RU")),
                KeyLayout.parse(prefs.getString("primaryB", "EN")),
                KeyLayout.parse(prefs.getString("lastPrimary", language.name())));
        loadAppearance();
        savedLogins=new SavedLogins(this);personalEntries=new PersonalEntries(this);emojiCatalog=new EmojiCatalog(this);
        translationController=new TranslationController(this);
        voiceController=new VoiceController(this);
        if(Build.VERSION.SDK_INT>=30)systemInline=new SystemInlineAutofill(this);
        clipboardHistory = new ClipboardHistory(this, this::isSelectedIme, this::localToolsEligible, () -> {
            if (clipboardPanel && keyboard != null) renderClipboardPanel();
        });
        clipboardHistory.setEnabled(prefs.getBoolean("clipboardHistory", true));
        prefs.registerOnSharedPreferenceChangeListener(clipboardPreference);
        android.content.IntentFilter packages=new android.content.IntentFilter();
        packages.addAction(android.content.Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(android.content.Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(android.content.Intent.ACTION_PACKAGE_REPLACED);
        packages.addAction(android.content.Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        if(Build.VERSION.SDK_INT>=33)registerReceiver(packChanges,packages,android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(packChanges,packages);
    }
    private boolean isSelectedIme() {
        String selected = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName component = selected == null ? null : ComponentName.unflattenFromString(selected);
        return isInputViewShown() || (component != null && getPackageName().equals(component.getPackageName()));
    }
    private void loadAppearance() {
        SharedPreferences prefs = preferences();
        cycle.configure(KeyLayout.parse(prefs.getString("primaryA", "RU")),
                KeyLayout.parse(prefs.getString("primaryB", "EN")));
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        String choice=prefs.getString("theme","light");
        palette = KeyboardPalette.resolve(choice,dark);
        boolean custom="custom".equals(choice);
        if(custom)palette=KeyboardPalette.custom(
                KeyboardPalette.color(prefs.getString("customBackground","#E1E8E7"),KeyboardPalette.LIGHT.background),
                KeyboardPalette.color(prefs.getString("customKey","#FCFDF9"),KeyboardPalette.LIGHT.key),
                KeyboardPalette.color(prefs.getString("customText","#192D30"),KeyboardPalette.LIGHT.text),
                KeyboardPalette.color(prefs.getString("customAccent","#147E80"),KeyboardPalette.LIGHT.accent));
        transparentTheme="transparent".equals(choice)||custom;
        int opacity=Math.max(0,Math.min(100,prefs.getInt(custom?"customOpacity":"transparentOpacity",custom?100:45)));
        surfaceColor=transparentTheme?(palette.background&0xffffff)|(Math.round(opacity*255/100f)<<24):palette.background;
        if("adaptive".equals(choice)&&Build.VERSION.SDK_INT>=31){palette=systemPalette(dark);surfaceColor=palette.background;}
        if (keyboard != null) keyboard.setBackgroundColor(surfaceColor);
        if (keyboardFrame != null) keyboardFrame.setBackgroundColor(transparentTheme?android.graphics.Color.TRANSPARENT:palette.background);
        configureKeyboardFrame();
        if (getWindow() != null) {
            Window w = getWindow().getWindow();
            if (w != null) {
                if(!windowBackgroundSaved){normalWindowBackground=w.getDecorView().getBackground();windowBackgroundSaved=true;}
                if(transparentTheme)w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                else if(windowBackgroundSaved&&normalWindowBackground!=null)w.setBackgroundDrawable(normalWindowBackground);
                w.setNavigationBarColor(palette.background);
                boolean light = palette.lightBackground();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowInsetsController controller = w.getInsetsController();
                    if (controller != null) controller.setSystemBarsAppearance(
                            light ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0,
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                } else {
                    View decor = w.getDecorView();
                    int flags = decor.getSystemUiVisibility();
                    decor.setSystemUiVisibility(light ? flags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                            : flags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                }
            }
        }
    }
    @android.annotation.TargetApi(31)
    private KeyboardPalette systemPalette(boolean dark){
        try{
            return KeyboardPalette.adaptive(dark,
                    getColor(dark?android.R.color.system_neutral1_900:android.R.color.system_neutral1_100),
                    getColor(dark?android.R.color.system_neutral1_800:android.R.color.system_neutral1_10),
                    getColor(dark?android.R.color.system_accent2_800:android.R.color.system_accent2_100),
                    getColor(dark?android.R.color.system_accent1_200:android.R.color.system_accent1_600),
                    getColor(dark?android.R.color.system_neutral1_50:android.R.color.system_neutral1_900),
                    getColor(dark?android.R.color.system_neutral1_900:android.R.color.system_neutral1_10),
                    getColor(dark?android.R.color.system_neutral1_700:android.R.color.system_neutral1_100),
                    getColor(dark?android.R.color.system_accent2_700:android.R.color.system_accent2_200),
                    getColor(dark?android.R.color.system_accent1_100:android.R.color.system_accent1_700));
        }catch(android.content.res.Resources.NotFoundException unavailable){return dark?KeyboardPalette.DARK:KeyboardPalette.LIGHT;}
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        if(computerPanel||"adaptive".equals(preferences().getString("theme","light"))||"transparent".equals(preferences().getString("theme","light"))||"custom".equals(preferences().getString("theme","light"))){loadAppearance();if(keyboard!=null&&isInputViewShown())render();}
    }
    private boolean compactLandscape(){
        return getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE
                &&preferences().getBoolean("compactLandscape",false);
    }
    private int normalPlacement(){
        if(editor==null||!localToolsEligible()||translationMode||voiceMode||computerPanel||layoutPanel
                ||textEditPanel||languagePickerPanel||pendingClear!=null||clipboardPanel||emojiPanel)return KeyboardPlacement.STANDARD;
        return KeyboardPlacement.mode(preferences().getInt("placementMode",KeyboardPlacement.STANDARD));
    }
    private int fieldValue(int transientValue,String pref,int fallback){
        return transientValue<0?preferences().getInt(pref,fallback):transientValue;
    }
    private int placementLiftLimit(){
        return getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE?32:80;
    }
    private void configureKeyboardFrame(){
        if(keyboardFrame==null)return;
        SharedPreferences prefs=preferences();
        int mode=normalPlacement();
        int width=KeyboardPlacement.widthPercent(fieldValue(placementDragWidth,"placementWidth",78));
        int x=mode==KeyboardPlacement.ONE_HAND?(prefs.getBoolean("placementRight",true)?100:0)
                :KeyboardPlacement.position(fieldValue(placementDragX,"placementX",50));
        int lift=KeyboardPlacement.liftDp(fieldValue(placementDragLift,"placementLift",16),placementLiftLimit());
        keyboardFrame.configure(mode==KeyboardPlacement.STANDARD&&compactLandscape()&&!computerPanel,
                mode==KeyboardPlacement.STANDARD?prefs.getInt("compactWidth",CompactLayout.DEFAULT_PERCENT):width,
                prefs.getBoolean("compactRight",true));
        keyboardFrame.setPlacement(mode,x,dp(lift));
        keyboardFrame.setBackgroundColor(mode==KeyboardPlacement.FLOATING||transparentTheme
                ?android.graphics.Color.TRANSPARENT:palette.background);
    }
    @Override public void onComputeInsets(Insets outInsets){
        super.onComputeInsets(outInsets);
        if(normalPlacement()!=KeyboardPlacement.FLOATING||keyboard==null||!keyboard.isShown())return;
        int[] location=new int[2];keyboard.getLocationInWindow(location);
        outInsets.touchableInsets=Insets.TOUCHABLE_INSETS_REGION;
        outInsets.touchableRegion.set(location[0],location[1],location[0]+keyboard.getWidth(),location[1]+keyboard.getHeight());
    }
    private void renderPlacementControls(){
        int mode=normalPlacement();
        if(mode==KeyboardPlacement.STANDARD)return;
        LinearLayout tools=row();
        KeyButton standard=key(tools,"↙",editLabel("Обычная клавиатура","Standard keyboard","מקלדת רגילה"),1f,ACTION,14,
                ()->preferences().edit().putInt("placementMode",0).apply());
        setPlacementControlHeight(standard);
        if(mode==KeyboardPlacement.ONE_HAND){
            KeyButton side=key(tools,"⇆",editLabel("Сменить сторону","Switch side","החלפת צד"),1f,ACTION,14,()->{
                preferences().edit().putBoolean("placementRight",!preferences().getBoolean("placementRight",true)).apply();
                configureKeyboardFrame();
            });
            setPlacementControlHeight(side);
        }
        if(mode==KeyboardPlacement.FLOATING){
            KeyButton move=key(tools,"✥",editLabel("Передвинуть в пределах окна клавиатуры","Move within keyboard window","הזזה בתוך חלון המקלדת"),1f,ACTION,14,
                    ()->{preferences().edit().putInt("placementX",50).putInt("placementLift",16).apply();configureKeyboardFrame();});
            setPlacementControlHeight(move);attachPlacementDrag(move,0);
        }
        KeyButton size=key(tools,"↔",editLabel("Изменить ширину","Adjust width","שינוי רוחב"),1f,ACTION,14,()->{
            if(mode==KeyboardPlacement.SPLIT){preferences().edit().putInt("placementGap",36).apply();updatePlacementGaps();}
            else{preferences().edit().putInt("placementWidth",78).apply();configureKeyboardFrame();}
        });
        setPlacementControlHeight(size);attachPlacementDrag(size,mode==KeyboardPlacement.SPLIT?2:1);
    }
    private void setPlacementControlHeight(View view){
        view.getLayoutParams().height=dp(34);
    }
    private void attachPlacementDrag(KeyButton key,int action){
        key.setOnTouchListener(new View.OnTouchListener(){
            float x,y;boolean moved;int width,horizontal,lift,gap;
            public boolean onTouch(View view,MotionEvent event){
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        x=event.getRawX();y=event.getRawY();moved=false;
                        width=KeyboardPlacement.widthPercent(preferences().getInt("placementWidth",78));
                        horizontal=KeyboardPlacement.position(preferences().getInt("placementX",50));
                        lift=KeyboardPlacement.liftDp(preferences().getInt("placementLift",16),placementLiftLimit());
                        gap=KeyboardPlacement.gapDp(preferences().getInt("placementGap",36));
                        // Own this gesture even when the handle moves under the pointer.
                        key.getParent().requestDisallowInterceptTouchEvent(true);
                        key.setPressed(true);return true;
                    case MotionEvent.ACTION_MOVE:
                        if(event.getPointerCount()!=1)return true;
                        float dx=event.getRawX()-x,dy=event.getRawY()-y;
                        if(!moved&&Math.max(Math.abs(dx),Math.abs(dy))<dp(6))return true;
                        moved=true;
                        int frameWidth=Math.max(1,keyboardFrame.getWidth()-keyboardFrame.getPaddingLeft()-keyboardFrame.getPaddingRight());
                        if(action==0){
                            int travel=Math.max(dp(16),frameWidth-keyboard.getWidth());
                            placementDragX=KeyboardPlacement.position(horizontal+Math.round(dx*100/travel));
                            placementDragLift=KeyboardPlacement.liftDp(lift-Math.round(dy/getResources().getDisplayMetrics().density),placementLiftLimit());
                        }else if(action==1){
                            int direction=normalPlacement()==KeyboardPlacement.ONE_HAND&&preferences().getBoolean("placementRight",true)?-1:1;
                            placementDragWidth=KeyboardPlacement.widthPercent(width+direction*Math.round(dx*100/frameWidth));
                        }else placementDragGap=KeyboardPlacement.gapDp(gap+Math.round(dx/getResources().getDisplayMetrics().density));
                        configureKeyboardFrame();updatePlacementGaps();return true;
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_UP:
                        key.setPressed(false);
                        key.getParent().requestDisallowInterceptTouchEvent(false);
                        if(moved&&event.getActionMasked()==MotionEvent.ACTION_UP){
                            SharedPreferences.Editor changes=preferences().edit();
                            if(placementDragX>=0)changes.putInt("placementX",placementDragX).putInt("placementLift",placementDragLift);
                            if(placementDragWidth>=0)changes.putInt("placementWidth",placementDragWidth);
                            if(placementDragGap>=0)changes.putInt("placementGap",placementDragGap);
                            changes.apply();
                        }
                        placementDragWidth=placementDragX=placementDragLift=placementDragGap=-1;
                        if(!moved&&event.getActionMasked()==MotionEvent.ACTION_UP)key.performClick();
                        configureKeyboardFrame();updatePlacementGaps();return true;
                }
                return true;
            }
        });
    }
    private void addPlacementGap(LinearLayout row){
        if(normalPlacement()!=KeyboardPlacement.SPLIT)return;
        View gap=new View(this);
        row.addView(gap,new LinearLayout.LayoutParams(placementGapPixels(),1));
        placementGaps.add(gap);
    }
    private void updatePlacementGaps(){
        for(View gap:placementGaps){
            android.view.ViewGroup.LayoutParams params=gap.getLayoutParams();
            params.width=placementGapPixels();gap.setLayoutParams(params);
        }
    }
    private void centerPlacementGaps(){
        for(View gap:placementGaps){
            LinearLayout row=(LinearLayout)gap.getParent();
            int middle=row.indexOfChild(gap);
            float left=0,right=0;
            for(int j=0;j<row.getChildCount();j++){
                float weight=((LinearLayout.LayoutParams)row.getChildAt(j).getLayoutParams()).weight;
                if(j<middle)left+=weight;
                else if(j>middle)right+=weight;
            }
            if(left<=0||right<=0)continue;
            for(int j=0;j<row.getChildCount();j++){
                if(j==middle)continue;
                View child=row.getChildAt(j);
                LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)child.getLayoutParams();
                p.weight /= j<middle?left:right;
                child.setLayoutParams(p);
            }
        }
    }
    private int placementGapPixels(){
        return dp(Math.min(getResources().getConfiguration().screenWidthDp<390?44:84,
                KeyboardPlacement.gapDp(fieldValue(placementDragGap,"placementGap",36))));
    }
    @Override public View onCreateInputView() {
        loadAppearance();
        keyboard = new KeyboardSurface(this, () -> !voiceMode && !holdActive && !clipboardPanel && !loginConfirmPanel && !emojiPanel && !computerPanel && !layoutPanel && !languagePickerPanel && !textEditPanel && pendingClear==null, this::switchLanguage,this::cancelDigitPaste);
        keyboard.setOrientation(LinearLayout.VERTICAL);
        keyboard.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            if(computerPanel&&right>left&&shouldUseWideComputer()!=computerWideRendered)
                keyboard.post(()->{if(computerPanel&&shouldUseWideComputer()!=computerWideRendered)render();});
        });
        keyboard.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        keyboard.setBackgroundColor(surfaceColor);
        keyboard.setPadding(dp(3), dp(7), dp(3), dp(7));
        keyboardFrame=new CompactKeyboardFrame(this);
        keyboardFrame.setBackgroundColor(transparentTheme?android.graphics.Color.TRANSPARENT:palette.background);
        keyboardFrame.addView(keyboard,new android.widget.FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM|Gravity.START));
        // Keep navigation space on the full-width frame, not on the narrowed keyboard.
        keyboardFrame.setOnApplyWindowInsetsListener((view,insets)->{
            int left=0,right=0,bottom;
            boolean landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
            if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.navigationBars()|WindowInsets.Type.mandatorySystemGestures());
                bottom=bars.bottom;
                if(landscape){android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.navigationBars()|WindowInsets.Type.displayCutout());left=safe.left;right=safe.right;}
            }else{
                bottom=insets.getSystemWindowInsetBottom();
                if(landscape){left=insets.getSystemWindowInsetLeft();right=insets.getSystemWindowInsetRight();}
            }
            view.setPadding(left,0,right,bottom);
            return insets;
        });
        configureKeyboardFrame();
        render();
        return keyboardFrame;
    }

    @Override public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        cancelHeldKey();clearVoice();clearTranslation();closeComputer();closeLayoutPanel();languagePickerPanel=false;pendingClear=null;clearTextEdit();deleteUndo=null;manualCase=false;editor = attribute;
        if(digitPasteText!=null&&(!numericKeyEditor()||!digitPastePackage.equals(attribute.packageName)))cancelDigitPaste();
        clearInlineAutofill();
        loginConfirmPanel=false;
        resetWordSession();
        selectionStart = attribute.initialSelStart;
        selectionEnd = attribute.initialSelEnd;
        shifted = capsLock = secondSymbols = false;
        lastShift = 0;
        if (cycle != null) cycle.reset();
        int type = attribute.inputType & InputType.TYPE_MASK_CLASS;
        symbols = type == InputType.TYPE_CLASS_NUMBER || type == InputType.TYPE_CLASS_PHONE
                || type == InputType.TYPE_CLASS_DATETIME;
    }
    @Override public void onStartInputView(EditorInfo attribute, boolean restarting) {
        super.onStartInputView(attribute, restarting);
        loadAppearance();
        if(predictionRepository!=null)predictionRepository.refreshPacks();
        if (clipboardHistory != null) clipboardHistory.captureCurrent();
        captureCursorContext();
        if (keyboard != null) render();
    }
    @Override public void onDestroy() {
        clearVoice();clearTranslation();cancelDigitPaste();
        preferences().unregisterOnSharedPreferenceChangeListener(clipboardPreference);
        unregisterReceiver(packChanges);
        if (clipboardHistory != null) clipboardHistory.close();
        clearInlineAutofill();
        flushPredictions();
        resetWordSession();
        cancelHeldKey();
        closeComputer();
        super.onDestroy();
    }
    @Override public void onFinishInputView(boolean finishingInput) {
        clearVoice();clearTranslation();clearInlineAutofill();
        flushPredictions();
        resetWordSession();
        clipboardPanel = loginConfirmPanel = emojiPanel = false;
        closeComputer();closeLayoutPanel();deleteUndo=null;manualCase=false;
        cancelHeldKey();
        languagePickerPanel=false;pendingClear=null;clearTextEdit();
        super.onFinishInputView(finishingInput);
    }
    @Override public void onFinishInput() {
        clearVoice();clearTranslation();clearInlineAutofill();
        flushPredictions();
        resetWordSession();
        cancelHeldKey();
        closeComputer();closeLayoutPanel();deleteUndo=null;manualCase=false;
        languagePickerPanel=false;pendingClear=null;clearTextEdit();
        super.onFinishInput();
        if (cycle != null) cycle.reset();
        editor = null;
        selectionStart = selectionEnd = -1;
    }
    @Override public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart,
                                            int newSelEnd, int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        if(pendingClear!=null&&!pendingClear.matches(editor,getCurrentInputConnection(),newSelStart,newSelEnd,canOfferFieldClear())){
            pendingClear=null;
            if(keyboard!=null&&isInputViewShown())render();
        }
        if(voiceMode&&voiceAnchorStart>=0&&(newSelStart!=voiceAnchorStart||newSelEnd!=voiceAnchorEnd)){
            clearVoice();if(keyboard!=null&&isInputViewShown())render();
        }
        if(translationMode&&translationAnchorStart>=0&&(newSelStart!=translationAnchorStart||newSelEnd!=translationAnchorEnd)) {
            clearTranslation();if(keyboard!=null&&isInputViewShown())render();
        }
        boolean ownCommit = newSelStart >= 0 && newSelStart == newSelEnd
                && expectedSelections.contains(newSelStart);
        boolean external=!ownCommit&&(newSelStart!=selectionStart||newSelEnd!=selectionEnd);
        if (ownCommit) {
            while (!expectedSelections.isEmpty()) {
                if (expectedSelections.removeFirst() == newSelStart) break;
            }
        } else if(external)resetWordSession();
        if (!ownCommit || expectedSelections.isEmpty()) {
            selectionStart = newSelStart;
            selectionEnd = newSelEnd;
            if(external||editingWord!=null){
                if(external){manualCase=false;deleteUndo=null;if(layoutPanel){closeLayoutPanel();render();}}
                captureCursorContext();refreshSuggestions();
            }else updateAutoCapitalization();
        }
    }
    @android.annotation.TargetApi(30)
    @Override public android.view.inputmethod.InlineSuggestionsRequest onCreateInlineSuggestionsRequest(android.os.Bundle uiExtras) {
        if(Build.VERSION.SDK_INT<30||systemInline==null||!preferences().getBoolean("systemAutofill",true))return null;
        return systemInline.request();
    }
    @android.annotation.TargetApi(30)
    @Override public boolean onInlineSuggestionsResponse(android.view.inputmethod.InlineSuggestionsResponse response) {
        if(Build.VERSION.SDK_INT<30||systemInline==null||!preferences().getBoolean("systemAutofill",true))return false;
        systemInline.receive(response,this::showInlineAutofill);return true;
    }
    private void showInlineAutofill() {
        if(Build.VERSION.SDK_INT>=30&&systemInline!=null&&keyboard!=null&&!clipboardPanel&&!loginConfirmPanel&&!translationMode&&!voiceMode&&!emojiPanel
                &&!languagePickerPanel&&!textEditPanel&&pendingClear==null&&preferences().getBoolean("systemAutofill",true))systemInline.attach(keyboard);
    }
    private void clearInlineAutofill() {
        if(Build.VERSION.SDK_INT>=30&&systemInline!=null)systemInline.clear();
    }
    @Override public void onWindowHidden() {
        languagePickerPanel=false;pendingClear=null;clearTextEdit();clearVoice();clearTranslation();cancelDigitPaste();cancelHeldKey();super.onWindowHidden();
    }
    @Override public void onUnbindInput() {
        languagePickerPanel=false;pendingClear=null;clearTextEdit();clearVoice();clearTranslation();cancelDigitPaste();cancelHeldKey();super.onUnbindInput();
    }
    @Override public boolean onEvaluateFullscreenMode() { return false; }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private LinearLayout row() {
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.HORIZONTAL);
        result.setGravity(Gravity.CENTER);
        keyboard.addView(result, new LinearLayout.LayoutParams(-1,-2));
        return result;
    }
    private KeyButton key(LinearLayout row, String label, String description, float weight, int kind,
                     float fontSize, Runnable action) {
        KeyButton k = new KeyButton(this);
        k.setGravity(Gravity.CENTER);
        k.setText(label);
        k.setTextSize(fontSize);
        k.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        k.setSingleLine(true);
        k.setContentDescription(description);
        k.setFocusable(true);
        k.setClickable(true);
        styleKey(k, kind);
        k.setOnClickListener(v -> {wordDelete.clear();action.run();});
        int h = Math.max(40, Math.min(64, preferences().getInt("height", 48)));
        Configuration config=getResources().getConfiguration();
        if(computerPanel&&computerCompactPanel)h=config.orientation==Configuration.ORIENTATION_LANDSCAPE?27:34;
        else if (config.orientation == Configuration.ORIENTATION_LANDSCAPE)
            h = computerPanel?ComputerKeyboard.landscapeKeyHeight(config.screenHeightDp):Math.min(h,36);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(h), weight);
        p.setMargins(dp(1.5f), dp(2), dp(1.5f), dp(2));
        row.addView(k,p);
        return k;
    }
    private void styleKey(KeyButton k, int kind) {
        int normalColor = kind == ACCENT ? palette.accent : kind == ACTION ? palette.action : palette.key;
        int pressedColor = kind == ACCENT ? palette.accentPressed
                : kind == ACTION ? palette.actionPressed : palette.pressed;
        k.setTextColor(kind == ACCENT ? palette.accentText : palette.text);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalColor);
        normal.setCornerRadius(dp(8));
        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(pressedColor);
        pressed.setCornerRadius(dp(8));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},pressed);
        states.addState(new int[]{},normal);
        k.setBackground(states);
    }
    private static final class Glyph {
        final String primary;
        final String[] alternatives;
        Glyph(String primary, String[] alternatives) {
            this.primary = primary; this.alternatives = alternatives;
        }
    }
    private String label(String value) {
        return !symbols ? KeyLayout.shifted(value, language, shifted) : value;
    }
    private String[] alternateLabels(String[] values) {
        String[] result = new String[values.length];
        for (int i = 0; i < values.length; i++) result[i] = label(values[i]);
        return result;
    }
    private void updateGlyph(KeyButton key, Glyph glyph) {
        String main = label(glyph.primary);
        String[] alt = alternateLabels(glyph.alternatives);
        key.setText(main);
        key.setKeyHint(alt.length == 0 ? "" : alt[0], palette.hint);
        key.setContentDescription(alt.length == 0 ? main : main + "; hold " + String.join(", ", alt));
    }
    private void glyph(LinearLayout row, String character, String[] alternatives, float fontSize) {
        Glyph data = new Glyph(character, alternatives);
        KeyButton k = key(row,label(character),label(character),1,KEY,fontSize,
                () -> input(label(character)));
        k.setTag(data);
        updateGlyph(k, data);
        if (alternatives.length != 0) attachHold(k, () -> alternateLabels(alternatives), null,
                ViewConfiguration.getLongPressTimeout(),true);
        else attachPreview(k);
    }
    private void punctuation(LinearLayout row, String primary, String description, String[] alternatives) {
        KeyButton k = key(row,primary,description,0.8f,KEY,21,() -> input(primary));
        k.setKeyHint(alternatives[0], palette.hint);
        k.setContentDescription(description + "; hold " + String.join(", ", alternatives));
        attachHold(k, () -> alternatives, null,ViewConfiguration.getLongPressTimeout(),true);
    }
    private void showKeyPreview(KeyButton key) {
        dismissKeyPreview(null);
        if (!localToolsEligible() || keyboard == null || !key.isAttachedToWindow()) return;
        try {
            keyPreview = new KeyPreview(key,keyboard,palette);
        } catch (WindowManager.BadTokenException ignored) {
            // The IME window closed before the preview was attached.
        }
    }
    private void dismissKeyPreview(KeyButton owner) {
        if (keyPreview != null && (owner == null || keyPreview.isFor(owner))) {
            keyPreview.dismiss();
            keyPreview = null;
        }
    }
    private void attachPreview(KeyButton key) {
        key.setOnTouchListener(new View.OnTouchListener() {
            private float x,y;
            @Override public boolean onTouch(View view,MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x=event.getRawX();y=event.getRawY();showKeyPreview(key);break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(event.getRawX()-x)>dp(10)||Math.abs(event.getRawY()-y)>dp(10))
                            dismissKeyPreview(key);
                        break;
                    case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:case MotionEvent.ACTION_POINTER_DOWN:
                        dismissKeyPreview(key);break;
                    default:break;
                }
                return false; // Keep native click handling and hitbox.
            }
        });
    }
    private void cancelHeldKey() {
        dismissKeyPreview(null);
        touchEpoch++;
        touchHandler.removeCallbacksAndMessages(null);
        if (alternatePopup != null) {
            alternatePopup.dismiss();
            alternatePopup = null;
        }
        holdActive = false;
    }
    private void attachHold(KeyButton key,Supplier<String[]> alternatives,Runnable specialHold){
        attachHold(key,alternatives,specialHold,ViewConfiguration.getLongPressTimeout(),false);
    }
    private void attachHold(KeyButton key, Supplier<String[]> alternatives, Runnable specialHold,long delayMs,boolean preview) {
        // Native accessibility long-click has the same default alternate or picker action.
        key.setOnLongClickListener(v -> {
            if (specialHold != null) specialHold.run();
            else input(alternatives.get()[0]);
            return true;
        });
        key.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private boolean held, cancelled;
            private String fallback;
            private Runnable hold;
            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        wordDelete.clear();cancelHeldKey();
                        startX = event.getRawX(); startY = event.getRawY();
                        held = cancelled = false; fallback = null;
                        key.setPressed(true);
                        if (preview) showKeyPreview(key);
                        hold = () -> {
                            if (cancelled || !key.isAttachedToWindow()) return;
                            dismissKeyPreview(key);
                            held = holdActive = true;
                            if (specialHold != null) {
                                specialHold.run();
                            } else {
                                String[] values = alternatives.get();
                                fallback = values[0];
                                try { alternatePopup = new AlternatePopup(key, keyboard, values, palette); }
                                catch (WindowManager.BadTokenException ignored) {
                                    // Still allow the default hold character if the IME window closes.
                                }
                            }
                        };
                        touchHandler.postDelayed(hold,delayMs);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - startX, dy = event.getRawY() - startY;
                        if (held) {
                            if (alternatePopup != null && Math.abs(dx) > dp(7))
                                alternatePopup.move(event.getRawX());
                        } else {
                            if (Math.abs(dx) > dp(10) || Math.abs(dy) > dp(10)) {
                                touchHandler.removeCallbacks(hold);
                                dismissKeyPreview(key);
                            }
                            if (Math.abs(dx) > dp(24) || Math.abs(dy) > dp(24))
                                cancelled = true;
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        touchHandler.removeCallbacks(hold);
                        dismissKeyPreview(key);
                        key.setPressed(false);
                        if (held) {
                            String chosen = alternatePopup != null ? alternatePopup.value() : fallback;
                            cancelHeldKey();
                            if (chosen != null) input(chosen);
                        } else if (!cancelled) {
                            key.performClick();
                        }
                        return true;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        cancelled = true;
                        key.setPressed(false);
                        cancelHeldKey();
                        return true;
                    default:
                        return true;
                }
            }
        });
    }
    /** Taps never clear a field; an upward swipe opens a separate confirmation. */
    private void attachRepeatDelete(KeyButton key) {
        key.setContentDescription(canOfferFieldClear()
                ? "Delete; hold for characters, then words; swipe up for a clear confirmation"
                : "Delete; hold to repeat");
        key.setOnClickListener(v->tapDelete());
        key.setOnLongClickListener(v->{delete();return true;});
        key.setOnTouchListener(new View.OnTouchListener() {
            private final BackspacePress press=new BackspacePress();
            private float downX,downY;
            private int swipe;
            private boolean moved;
            private long epoch;
            private EditorInfo origin;
            private InputConnection originConnection;
            private boolean inDraft;
            private boolean valid(){
                return press.active()&&epoch==touchEpoch&&key.isAttachedToWindow()&&isInputViewShown()
                        &&origin!=null&&editor==origin&&translationMode==inDraft
                        &&getCurrentInputConnection()==originConnection;
            }
            private final Runnable wordHold=()->{
                if(valid()&&press.canTryWord()&&tryDeleteWord(press.down())){
                    press.wordDone();holdActive=true;touchHandler.removeCallbacks(this.repeat);
                }
            };
            private final Runnable repeat=new Runnable() {
                @Override public void run() {
                    if(!valid())return;
                    long now=android.os.SystemClock.uptimeMillis();
                    BackspacePress.Repeat action=press.repeat(now);
                    if(action==BackspacePress.Repeat.NONE)return;
                    holdActive=true;
                    if(action==BackspacePress.Repeat.WORD)repeatDeleteWord(originConnection,inDraft);
                    else delete();
                    if(valid())touchHandler.postDelayed(this,press.nextDelay(now));
                }
            };
            private void stop() {
                press.cancel();touchHandler.removeCallbacks(repeat);touchHandler.removeCallbacks(wordHold);
                if(epoch==touchEpoch)holdActive=false;
                if(key.getParent()!=null)key.getParent().requestDisallowInterceptTouchEvent(false);
                key.setPressed(false);origin=null;originConnection=null;
            }
            @Override public boolean onTouch(View view,MotionEvent event) {
                switch(event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        key.getParent().requestDisallowInterceptTouchEvent(true);
                        swipe=0;moved=false;
                        cancelHeldKey();epoch=touchEpoch;origin=editor;originConnection=getCurrentInputConnection();inDraft=translationMode;
                        press.begin(android.os.SystemClock.uptimeMillis(),inDraft||localToolsEligible()&&editorEligible());
                        downX=event.getRawX();downY=event.getRawY();
                        key.setPressed(true);touchHandler.postDelayed(wordHold,WordDeleteGesture.HOLD_MS);
                        touchHandler.postDelayed(repeat,BackspacePress.REPEAT_MS);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx=event.getRawX()-downX,dy=event.getRawY()-downY;
                        if(!moved&&(Math.abs(dx)>dp(12)||Math.abs(dy)>dp(12))){
                            moved=true;
                            swipe=valid()&&!holdActive?BackspaceSwipe.direction(dx,dy,canOfferFieldClear()):BackspaceSwipe.NONE;
                            wordDelete.clear();press.cancel();
                            touchHandler.removeCallbacks(repeat);touchHandler.removeCallbacks(wordHold);
                            key.setPressed(false);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        float finalDx=event.getRawX()-downX,finalDy=event.getRawY()-downY;
                        if(moved){
                            boolean act=epoch==touchEpoch&&key.isAttachedToWindow()&&isInputViewShown()
                                    &&origin==editor&&originConnection==getCurrentInputConnection()&&translationMode==inDraft
                                    &&BackspaceSwipe.complete(swipe,finalDx,finalDy,dp(18),dp(34),canOfferFieldClear());
                            int direction=swipe;InputConnection c=originConnection;boolean draft=inDraft;
                            EditorInfo target=origin;
                            stop();
                            if(act){
                                if(direction==BackspaceSwipe.UP)openFieldClear(target,c);
                                else swipeBackspace(direction,c,draft);
                            }
                            return true;
                        }
                        boolean tap=Math.abs(finalDx)<=dp(12)&&Math.abs(finalDy)<=dp(12)&&valid()&&press.release();
                        stop();
                        if(tap)key.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:case MotionEvent.ACTION_POINTER_DOWN:
                        wordDelete.clear();stop();return true;
                    default:return true;
                }
            }
        });
    }
    private boolean canOfferFieldClear(){
        return !translationMode&&localToolsEligible();
    }
    private void openFieldClear(EditorInfo target,InputConnection connection){
        if(target==null||target!=editor||connection==null||connection!=getCurrentInputConnection()
                ||!canOfferFieldClear()||selectionStart<0||selectionEnd<0)return;
        pendingClear=new BackspaceSwipe.ClearRequest(target,connection,selectionStart,selectionEnd);
        render();
    }
    private void renderClearFieldConfirm(){
        boolean ru=language==KeyLayout.Language.RU,he=language==KeyLayout.Language.HE;
        LinearLayout heading=row();
        android.widget.TextView title=new android.widget.TextView(this);
        title.setText(ru?"Очистить всё?":he?"למחוק את כל הטקסט?":"Clear all text?");
        title.setTextSize(17);title.setTextColor(palette.text);title.setGravity(Gravity.CENTER);
        heading.addView(title,new LinearLayout.LayoutParams(-1,dp(46)));
        LinearLayout actions=row();
        String cancel=ru?"Отмена":he?"ביטול":"Cancel";
        String clear=ru?"Очистить":he?"מחיקה":"Clear";
        key(actions,cancel,cancel,1,ACTION,16,()->dismissFieldClear(false));
        key(actions,clear,clear,1,ACCENT,16,()->dismissFieldClear(true));
    }
    private void dismissFieldClear(boolean confirmed){
        BackspaceSwipe.ClearRequest request=pendingClear;
        pendingClear=null;
        InputConnection connection=getCurrentInputConnection();
        if(confirmed&&request!=null&&request.matches(editor,connection,selectionStart,selectionEnd,
                isInputViewShown()&&canOfferFieldClear()))clearCurrentField(connection);
        render();
    }
    /** Only the confirmed current editor; never read, cache, or copy field contents. */
    private void clearCurrentField(InputConnection connection){
        deleteUndo=null;
        cancelDigitPaste();resetWordSession();recordInteraction();
        boolean batch=connection.beginBatchEdit();
        try{
            if(connection.performContextMenuAction(android.R.id.selectAll))connection.commitText("",1);
        }finally{if(batch)connection.endBatchEdit();}
        selectionStart=selectionEnd=-1;
    }
    private void renderClipboardToolbar() {
        LinearLayout toolbar = row();
        toolbar.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        KeyButton paste=key(toolbar,"","Paste current system clipboard; hold for recent copied text",
                1,ACTION,14,this::pasteCurrent);
        paste.setIcon(KeyButton.Icon.CLIPBOARD);
        LinearLayout.LayoutParams size=(LinearLayout.LayoutParams)paste.getLayoutParams();
        size.height=dp(getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE?26:33);
        size.width=dp(compactLandscape()?34:42);size.weight=0;
        paste.setLayoutParams(size);
        attachHold(paste, null, this::openClipboardPanel);
        if(localToolsEligible()&&preferences().getBoolean("showTranslator",true)) {
            KeyButton trans=key(toolbar,"","Open offline translator",1,ACTION,15,this::openTranslation);
            trans.setIcon(KeyButton.Icon.TRANSLATE);
            LinearLayout.LayoutParams tr=(LinearLayout.LayoutParams)trans.getLayoutParams();tr.width=dp(compactLandscape()?42:48);tr.weight=0;tr.height=size.height;trans.setLayoutParams(tr);
        }
        if(localToolsEligible()&&preferences().getBoolean("showEmoji",true)){
            KeyButton emoji=key(toolbar,"","Open emoji picker",1,ACTION,15,this::openEmoji);
            emoji.setIcon(KeyButton.Icon.EMOJI);
            LinearLayout.LayoutParams ep=(LinearLayout.LayoutParams)emoji.getLayoutParams();
            ep.width=dp(compactLandscape()?34:38);ep.weight=0;ep.height=size.height;emoji.setLayoutParams(ep);
        }
        if(editorEligible()&&preferences().getBoolean("wrongLayout",true)){
            KeyButton fix=key(toolbar,"⇄","Исправить раскладку выделения или слова",.85f,ACTION,17,this::openLayoutPanel);
            fix.setLayoutParams(new LinearLayout.LayoutParams(dp(42),size.height));
        }
        if(editorEligible()&&preferences().getBoolean("showAiButton",false)){
            KeyButton ai=key(toolbar,"AI","Process explicitly selected text",1,ACTION,14,this::openAiSelected);
            LinearLayout.LayoutParams ap=(LinearLayout.LayoutParams)ai.getLayoutParams();ap.width=dp(compactLandscape()?34:38);ap.weight=0;ap.height=size.height;ai.setLayoutParams(ap);
        }
        java.util.Arrays.fill(suggestionKeys,null);
        java.util.Arrays.fill(suggestedWords,null);
        suggestionStrip=null;
        if(numericKeyEditor()&&editor.inputType!=InputType.TYPE_NULL&&preferences().getBoolean("digitPaste",true)) {
            String label=language==KeyLayout.Language.RU?"\u041f\u043e \u0446\u0438\u0444\u0440\u0430\u043c":language==KeyLayout.Language.HE?"\u05e1\u05e4\u05e8\u05d5\u05ea \u05d1\u05e0\u05e4\u05e8\u05d3":"Paste digits";
            KeyButton digits=key(toolbar,label,"Paste digits as individual keys",2.6f,ACTION,14,this::pasteDigits);
            LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)digits.getLayoutParams();lp.height=size.height;digits.setLayoutParams(lp);
            toolbar.addView(new View(this),new LinearLayout.LayoutParams(0,1,1.8f));return;
        }
        if(loginMode()) {
            renderLoginChips(toolbar,paste,size);
            return;
        }
        if (predictionAllowed() && !symbols) {
            String mode=preferences().getString("suggestionDisplay","adaptive");
            boolean adaptive="adaptive".equals(mode);
            LinearLayout chips=toolbar;
            if(adaptive) {
                suggestionStrip=new SuggestionStrip(this);
                toolbar.addView(suggestionStrip,new LinearLayout.LayoutParams(0,-2,1));
                chips=new LinearLayout(this);
                chips.setOrientation(LinearLayout.HORIZONTAL);
                chips.setGravity(Gravity.CENTER_VERTICAL);
                suggestionStrip.addView(chips,new android.widget.FrameLayout.LayoutParams(-2,-2));
            }
            for (int i=0; i<suggestionKeys.length; i++) {
                final int index=i;
                KeyButton suggestion=key(chips,"","Suggestion",adaptive?1:4.4f/3f,KEY,13,
                        () -> chooseSuggestion(index));
                LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)suggestion.getLayoutParams();
                params.height=size.height;
                suggestion.setLayoutParams(params);
                if(adaptive) {
                    params.width=-2;
                    suggestion.setLayoutParams(params);
                    suggestion.setMinWidth(dp(56));
                    suggestion.setPadding(dp(9),0,dp(9),0);
                    suggestion.setEllipsize(null);
                } else if("marquee".equals(mode)) {
                    suggestion.setEllipsize(TextUtils.TruncateAt.MARQUEE);
                    suggestion.setMarqueeRepeatLimit(-1);
                    suggestion.setHorizontallyScrolling(true);
                    suggestion.setSelected(true);
                    suggestion.setPadding(dp(4),0,dp(4),0);
                } else suggestion.setEllipsize(TextUtils.TruncateAt.END);
                suggestion.setOnLongClickListener(v->blockSuggestion(index));
                suggestionKeys[i]=suggestion;
            }
        } else {
            View spacer = new View(this);
            toolbar.addView(spacer, new LinearLayout.LayoutParams(0,1,4.4f));
        }
    }
    private void openAiSelected(){
        if(!editorEligible()||!preferences().getBoolean("showAiButton",false))return;
        if(!EngineAvailability.aiReady(this)){
            startActivity(new android.content.Intent(this,SettingsActivity.class).putExtra("show_ai",true)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));return;
        }
        InputConnection c=getCurrentInputConnection();
        if(c==null||selectionStart<0||selectionEnd<0||selectionStart==selectionEnd||Math.abs(selectionStart-selectionEnd)>4000){
            android.widget.Toast.makeText(this,"Выделите текст (до 4000 символов) для AI",android.widget.Toast.LENGTH_SHORT).show();return;
        }
        CharSequence text=c.getSelectedText(0);
        if(text==null||text.length()==0||text.length()>4000)return;
        android.content.Intent intent=EngineAvailability.aiIntent().setAction(android.content.Intent.ACTION_PROCESS_TEXT)
                .setType("text/plain").putExtra(android.content.Intent.EXTRA_PROCESS_TEXT,text.toString())
                .putExtra(android.content.Intent.EXTRA_PROCESS_TEXT_READONLY,true)
                // Separate transient task: finishing returns to the source editor, not an existing AI settings task.
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK|android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                        |android.content.Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        try{startActivity(intent);}catch(RuntimeException denied){android.widget.Toast.makeText(this,"Модуль AI недоступен",android.widget.Toast.LENGTH_SHORT).show();}
    }
    private void clearVoice(){
        voiceGeneration++;
        if(voiceRecorder!=null){voiceRecorder.cancel();voiceRecorder=null;}
        if(voiceController!=null)voiceController.cancel();
        voiceMode=voiceRecording=voiceBusy=false;voiceResult="";voiceStatus="";voiceOrigin=null;voicePanel=null;
    }
    private void closeVoice(){clearVoice();if(keyboard!=null&&isInputViewShown())render();}
    private boolean translationReady(){return EngineAvailability.ready(this,false)&&TranslationModelStore.installed(this);}
    private boolean voiceReady(){return EngineAvailability.ready(this,true)&&activeVoiceModel()!=null&&micAllowed();}
    private VoiceModelStore.Model activeVoiceModel(){
        return new VoiceModelStore(this).active(preferences().getString("voiceModel","small"));
    }
    private boolean micAllowed(){return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED;}
    private String voiceMessage(String ru,String en){return language==KeyLayout.Language.RU?ru:en;}
    private void openVoice(){
        if(!localToolsEligible()||!preferences().getBoolean("showVoice",true)||getCurrentInputConnection()==null)return;
        clearVoice();clearTranslation();resetWordSession();cancelHeldKey();voiceMode=true;
        voiceOrigin=editor;voiceAnchorStart=selectionStart;voiceAnchorEnd=selectionEnd;
        voiceLanguage=preferences().getString("voiceLanguage",language.name().toLowerCase(java.util.Locale.ROOT));
        if(!VoiceAudio.languageAllowed(voiceLanguage))voiceLanguage="auto";
        voiceStatus=!EngineAvailability.ready(this,true)?voiceMessage("\u0423\u0441\u0442\u0430\u043d\u043e\u0432\u0438 \u0434\u0432\u0438\u0436\u043e\u043a \u0440\u0430\u0441\u043f\u043e\u0437\u043d\u0430\u0432\u0430\u043d\u0438\u044f \u0432 \u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0430\u0445","Install the speech engine in settings")
                :activeVoiceModel()==null?voiceMessage("Установи модель речи","Import a speech model in settings")
                :!micAllowed()?voiceMessage("Разреши микрофон в настройках","Grant microphone permission in settings")
                :voiceMessage("Локальная запись","Ready for local voice input");
        render();
        if(voiceReady())startVoiceRecording();
    }
    private void renderVoicePanel(){
        java.util.Arrays.fill(suggestionKeys,null);java.util.Arrays.fill(suggestedWords,null);suggestionStrip=null;
        voicePanel=new VoicePanel(this,palette,language==KeyLayout.Language.RU,this::closeVoice,()->{
            if(voiceBusy)return;
            String[] options={"auto","ru","en","he"};int index=java.util.Arrays.asList(options).indexOf(voiceLanguage);
            voiceLanguage=options[(index+1)%options.length];preferences().edit().putString("voiceLanguage",voiceLanguage).apply();updateVoicePanel();
        },this::voiceAction,this::insertVoice);
        keyboard.addView(voicePanel.view(),new LinearLayout.LayoutParams(-1,-2));updateVoicePanel();
    }
    private void updateVoicePanel(){
        if(voicePanel!=null)voicePanel.update(voiceLanguage,voiceStatus,voiceResult,voiceRecording,voiceBusy,voiceReady());
    }
    private void voiceAction(){
        if(!voiceMode||voiceBusy)return;
        if(voiceRecording){
            voiceRecording=false;voiceBusy=true;voiceStatus=voiceMessage("Завершаю запись...","Stopping recording...");
            if(voiceRecorder!=null)voiceRecorder.stop();updateVoicePanel();return;
        }
        if(!voiceReady()){
            closeVoice();startActivity(new android.content.Intent(this,SettingsActivity.class)
                    .putExtra("show_voice",true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));return;
        }
        startVoiceRecording();
    }
    private void startVoiceRecording(){
        VoiceModelStore.Model model=activeVoiceModel();
        if(!voiceMode||!isInputViewShown()||!localToolsEligible()||model==null||!voiceReady())return;
        if(voiceRecorder!=null)voiceRecorder.cancel();
        voiceController.cancel();long task=++voiceGeneration;
        voiceResult="";voiceRecording=true;voiceBusy=false;
        voiceStatus=voiceMessage("● Запись • до 20 секунд • Стоп для распознавания","\u25cf Recording - up to 20 seconds - tap Stop");
        updateVoicePanel();
        voiceRecorder=new VoiceRecorder(this);
        voiceRecorder.start((pcm,error)->{
            if(!voiceMode||task!=voiceGeneration){if(pcm!=null)java.util.Arrays.fill(pcm,(byte)0);return;}
            voiceRecorder=null;voiceRecording=false;
            if(error!=null||pcm==null){voiceBusy=false;voiceStatus=error==null?"No audio detected":error;updateVoicePanel();return;}
            voiceBusy=true;voiceStatus=voiceMessage("Распознавание без сети...","Recognizing on this device...");updateVoicePanel();
            voiceController.start(pcm,voiceLanguage,model.id,(text,failure)->{
                if(!voiceMode||task!=voiceGeneration)return;
                voiceBusy=false;voiceResult=text==null?"":text;
                voiceStatus=failure==null?voiceMessage("Проверь текст и нажми «Вставить»","Preview - insert if correct"):failure;updateVoicePanel();
            });
        });
    }
    private void insertVoice(){
        if(!voiceMode||voiceRecording||voiceBusy||voiceResult.isEmpty()||editor!=voiceOrigin||!localToolsEligible())return;
        if(voiceAnchorStart>=0&&(selectionStart!=voiceAnchorStart||selectionEnd!=voiceAnchorEnd)){closeVoice();return;}
        if(getCurrentInputConnection()==null)return;
        String text=voiceResult;clearVoice();render();commitInput(text,false);
    }
    private void clearTranslation() {
        draftDeleted=null;
        wordDelete.clear();
        if(translationController!=null)translationController.cancel();translationMode=false;translationBusy=false;
        translationDraft.setLength(0);translationOutput="";translationStatus="";translationSelected=null;
        translationOrigin=null;translationPanel=null;
    }
    private void closeTranslation(){clearTranslation();if(keyboard!=null)render();}
    private void openTranslation() {
        if(!localToolsEligible()||!preferences().getBoolean("showTranslator",true)||getCurrentInputConnection()==null)return;
        clearTranslation();resetWordSession();cancelHeldKey();
        translationOrigin=editor;translationAnchorStart=selectionStart;translationAnchorEnd=selectionEnd;
        if(selectionStart>=0&&selectionEnd>=0&&selectionStart!=selectionEnd) {
            if(Math.abs(selectionStart-selectionEnd)>1000){android.widget.Toast.makeText(this,"Select up to 1000 characters",android.widget.Toast.LENGTH_SHORT).show();return;}
            CharSequence selected=getCurrentInputConnection().getSelectedText(0);
            if(selected==null||selected.length()==0||selected.length()>1000){android.widget.Toast.makeText(this,"Cannot read selected text",android.widget.Toast.LENGTH_SHORT).show();return;}
            translationSelected=selected.toString();translationDraft.append(translationSelected);
        }
        KeyLayout.Language detected=CorrectionEngine.detectScript(translationDraft.toString());
        translationFrom=detected==null?language:detected;
        translationTo=KeyLayout.parse(preferences().getString("translationTarget",translationFrom==KeyLayout.Language.EN?"RU":"EN"));
        if(translationTo==translationFrom)translationTo=translationFrom.next();
        translationModelsReady=translationReady();translationMode=true;
        translationStatus=translationModelsReady?"Offline on this device":(!EngineAvailability.ready(this,false)?"Install the translation engine in settings first":"Import models in settings first");
        render();
    }
    private void renderTranslationToolbar(){
        java.util.Arrays.fill(suggestionKeys,null);java.util.Arrays.fill(suggestedWords,null);suggestionStrip=null;
        translationPanel=new TranslationPanel(this,palette,language==KeyLayout.Language.RU,this::closeTranslation,
            ()->{translationFrom=translationFrom.next();if(translationFrom==translationTo)translationFrom=translationFrom.next();draftChanged();},
            ()->{translationTo=translationTo.next();if(translationTo==translationFrom)translationTo=translationTo.next();preferences().edit().putString("translationTarget",translationTo.name()).apply();draftChanged();},
            this::pasteTranslationText,this::runTranslation,this::insertTranslation);
        keyboard.addView(translationPanel.view(),new LinearLayout.LayoutParams(-1,-2));updateTranslationPanel();
    }
    private void updateTranslationPanel(){
        if(translationPanel!=null)translationPanel.update(translationFrom,translationTo,translationDraft.toString(),translationOutput,translationStatus,translationBusy,translationModelsReady);
    }
    private void draftChanged(){
        wordDelete.clear();
        if(translationBusy&&translationController!=null)translationController.cancel();translationBusy=false;translationOutput="";
        translationStatus=translationModelsReady?"Offline on this device":(!EngineAvailability.ready(this,false)?"Install the translation engine in settings first":"Import models in settings first");updateTranslationPanel();
    }
    private void appendTranslation(String text){
        draftDeleted=null;
        if(translationDraft.length()+text.length()>1000){translationStatus="Maximum 1000 characters";updateTranslationPanel();return;}
        translationDraft.append(text);draftChanged();
        if(shifted&&!capsLock&&!symbols){shifted=false;refreshShiftState();}
    }
    private void deleteTranslation(){
        if(translationDraft.length()>0){int end=translationDraft.length(),start=translationDraft.offsetByCodePoints(end,-1);draftDeleted=translationDraft.substring(start);translationDraft.delete(start,end);draftChanged();}
    }
    private void pasteTranslationText(){
        // Explicit Paste action into the local draft; never capture editor or clipboard text in the background.
        android.content.ClipboardManager manager=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        try{android.content.ClipData clip=manager==null?null:manager.getPrimaryClip();if(clip==null||clip.getItemCount()<1)return;
            CharSequence text=clip.getItemAt(0).getText();if(text!=null)appendTranslation(text.toString());
        }catch(SecurityException ignored){}
    }
    private void runTranslation(){
        if(!translationMode||translationBusy)return;
        translationModelsReady=translationReady();
        if(!translationModelsReady){closeTranslation();startActivity(new android.content.Intent(this,SettingsActivity.class).putExtra("show_translation",true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));return;}
        if(translationDraft.toString().trim().isEmpty())return;
        translationBusy=true;translationOutput="";translationStatus="Translating locally...";updateTranslationPanel();
        translationController.start(translationFrom,translationTo,translationDraft.toString(),(result,error)->{
            if(!translationMode)return;translationBusy=false;translationOutput=result==null?"":result;
            translationStatus=error==null?(translationSelected!=null?"Preview - replace selection":"Preview - insert if correct"):error;
            updateTranslationPanel();
        });
    }
    private void insertTranslation(){
        if(!translationMode||translationBusy||translationOutput.isEmpty()||editor!=translationOrigin||!localToolsEligible())return;
        if(translationAnchorStart>=0&&(selectionStart!=translationAnchorStart||selectionEnd!=translationAnchorEnd)){closeTranslation();return;}
        InputConnection connection=getCurrentInputConnection();if(connection==null)return;
        if(translationSelected!=null&&!TextUtils.equals(translationSelected,connection.getSelectedText(0))){closeTranslation();return;}
        String output=translationOutput;clearTranslation();render();commitInput(output,false);
    }
    private boolean declaredLogin() {
        return editor!=null && LoginFieldPolicy.declaredLogin(editor.inputType,editor.hintText,editor.fieldName);
    }
    private boolean loginMode() {
        return editor!=null && editor.packageName!=null && preferences().getBoolean("savedLogins",false)
                && LoginFieldPolicy.allowed(editor.inputType,editor.imeOptions,editor.hintText,editor.fieldName);
    }
    private void renderLoginChips(LinearLayout toolbar,KeyButton paste,LinearLayout.LayoutParams size) {
        SuggestionStrip strip=new SuggestionStrip(this);
        toolbar.addView(strip,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout chips=new LinearLayout(this);chips.setOrientation(LinearLayout.HORIZONTAL);chips.setGravity(Gravity.CENTER_VERTICAL);
        strip.addView(chips,new android.widget.FrameLayout.LayoutParams(-2,-2));
        String caption=language==KeyLayout.Language.RU?"+ \u041b\u043e\u0433\u0438\u043d":language==KeyLayout.Language.HE?"+ \u05e9\u05de\u05d5\u05e8":"+ Save login";
        KeyButton save=key(chips,caption,"Offer to save current username",1,ACTION,13,this::offerSaveLogin);
        wrapLoginChip(save,size.height);
        String app=editor.packageName;
        for(String value:savedLogins.list(app)) {
            KeyButton item=key(chips,value,"Fill saved username "+value,1,KEY,13,()->fillSavedLogin(value));
            wrapLoginChip(item,size.height);
            item.setOnLongClickListener(v->{savedLogins.remove(app,value);render();return true;});
        }
    }
    private void wrapLoginChip(KeyButton chip,int height) {
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)chip.getLayoutParams();
        lp.width=-2;lp.height=height;lp.weight=1;chip.setLayoutParams(lp);
        chip.setMinWidth(dp(65));chip.setPadding(dp(9),0,dp(9),0);chip.setEllipsize(null);
    }
    /** Read only the explicitly selected login editor, and only after a user tap on Save/Fill. */
    private String readLoginField() {
        if(!loginMode()||selectionStart<0||selectionStart!=selectionEnd)return null;
        InputConnection connection=getCurrentInputConnection();if(connection==null)return null;
        int max=LoginFieldPolicy.MAX_LENGTH;
        CharSequence before=connection.getTextBeforeCursor(max+1,0),after=connection.getTextAfterCursor(max+1,0);
        if(before==null||after==null||before.length()!=selectionStart||before.length()+after.length()>max)return null;
        return before.toString()+after;
    }
    private void offerSaveLogin() {
        // The Save chip appears automatically in supported fields, but typing alone never saves or reads a username.
        String value=readLoginField();
        if(!LoginFieldPolicy.validLogin(value)) {
            android.widget.Toast.makeText(this,"Enter a username or email first",android.widget.Toast.LENGTH_SHORT).show();return;
        }
        EditorInfo origin=editor;String app=origin.packageName;
        cancelHeldKey();loginConfirmPanel=true;clipboardPanel=false;keyboard.removeAllViews();
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(8),dp(12),dp(8),dp(12));
        android.widget.TextView title=new android.widget.TextView(this);title.setText("Save this login on this device for this app?");
        title.setTextColor(palette.text);title.setTextSize(18);panel.addView(title);
        android.widget.TextView current=new android.widget.TextView(this);current.setText(value);current.setTextColor(palette.text);
        current.setTextSize(18);current.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);current.setPadding(0,dp(16),0,dp(16));
        panel.addView(current,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);panel.addView(actions);
        key(actions,"Cancel","Cancel saving login",1,ACTION,16,this::render);
        key(actions,"Save","Confirm save login",1,ACCENT,16,()->{
            if(editor==origin&&loginMode())savedLogins.save(app,value);
            render();
        });
        keyboard.addView(panel,new LinearLayout.LayoutParams(-1,-2));
    }
    private void fillSavedLogin(String value) {
        if(!loginMode()||!savedLogins.list(editor.packageName).contains(value))return;
        // User chose a saved username; replace only this declared field, never a password or other editor.
        String existing=readLoginField();InputConnection connection=getCurrentInputConnection();
        if(existing==null||connection==null||!connection.beginBatchEdit())return;
        int caret=selectionEnd;boolean changed=false;
        try {
            if(!connection.setSelection(0,existing.length()))return;
            changed=connection.commitText(value,1);
            if(!changed)connection.setSelection(caret,caret);
            if(changed){resetWordSession();selectionStart=selectionEnd=value.length();rememberCaret(selectionEnd);recordInteraction();}
        }finally{connection.endBatchEdit();}
    }
    private boolean editorEligible() {
        return editor != null && !declaredLogin() && PredictionEligibility.allowed(editor.inputType, editor.imeOptions);
    }
    private boolean localToolsEligible() {
        return editor != null && PredictionEligibility.localToolsAllowed(editor.inputType,editor.imeOptions,
                editor.hintText,editor.fieldName);
    }
    private boolean predictionAllowed() {
        return editor!=null&&PredictionEligibility.manualSuggestionsAllowed(editor.inputType,editor.imeOptions,
                editor.hintText,editor.fieldName)&&preferences().getBoolean("suggestions",true);
    }
    // Keep only newly typed words in RAM for manual completions. Automatic processing and learning stay strict.
    private boolean shortcutsActive(){return editorEligible()&&personalEntries!=null&&personalEntries.hasShortcuts()
            &&preferences().getBoolean("expandShortcuts",true);}
    private boolean trackTypedWords(){return trackWords()||predictionAllowed()||shortcutsActive();}
    private boolean trackWords() {
        return editorEligible() && (preferences().getBoolean("suggestions",true)
                || preferences().getBoolean("autocorrect",true)
                || preferences().getBoolean("learnStyle",false));
    }
    private KeyLayout.Language predictionLanguage() {
        if(preferences().getBoolean("autoLanguage",true)) {
            KeyLayout.Language detected=CorrectionEngine.detectScript(wordSession.prefix());
            if(detected!=null)return detected;
        }
        return language;
    }
    private CorrectionEngine.Candidate findCorrection(boolean typoSuggestions){return findCorrection(typoSuggestions,false);}
    private CorrectionEngine.Candidate findCorrection(boolean typoSuggestions,boolean atBoundary) {
        if(!trackWords() || wordSession.prefix().equals(suppressedCorrection))return null;
        if(personalEntries.containsWord(predictionLanguage(),wordSession.prefix()))return null;
        return predictions().correction(language,wordSession,typoSuggestions,preferences().getBoolean("wrongLayout",true),atBoundary);
    }
    private SuggestionRepository predictions() {
        if (predictionRepository == null) predictionRepository=SuggestionRepository.get(this);
        return predictionRepository;
    }
    private WordSession.Observer observer() {
        return trackWords() && preferences().getBoolean("learnStyle", false)
                ? (lang,p2,p1,word) -> predictions().learn(lang,p2,p1,word) : null;
    }
    private void flushPredictions() {
        if(predictionRepository!=null) predictionRepository.flush();
    }
    private boolean cursorContextAllowed(){
        return editor!=null&&!translationMode&&!voiceMode&&!clipboardPanel&&!loginConfirmPanel&&!emojiPanel&&!symbols
                &&(predictionAllowed()||editorEligible()&&preferences().getBoolean("autocorrect",true)||shortcutsActive())
                &&PredictionEligibility.cursorContextAllowed(editor.inputType,editor.imeOptions,editor.hintText,editor.fieldName);
    }
    private CursorWord readCursorContext(){
        if(!cursorContextAllowed()||selectionStart<0||selectionStart!=selectionEnd)return null;
        InputConnection connection=getCurrentInputConnection();
        if(connection==null)return null;
        try{
            return CursorWord.parse(connection.getTextBeforeCursor(CursorWord.BEFORE_LIMIT,0),
                    connection.getTextAfterCursor(CursorWord.AFTER_LIMIT,0));
        }catch(RuntimeException unavailable){return null;}
    }
    private void captureCursorContext(){
        CursorWord cursor=readCursorContext();
        if(cursor==null||!cursor.hasSurrounding){
            if(editingWord!=null)wordSession.reset();
            editingWord=null;return;
        }
        adoptCursorWord(cursor);
    }
    private void adoptCursorWord(CursorWord cursor){
        editingWord=cursor;
        KeyLayout.Language script=CorrectionEngine.detectScript(cursor.word());
        if(script==null)script=CorrectionEngine.detectScript(cursor.previous1);
        wordSession.loadCursorContext(script==null?language:script,cursor);
    }
    private void captureExistingWordIfNeeded(){
        // Some editors do not send a selection callback when the user taps the already-active caret.
        if(editingWord!=null||wordSession.hasSuggestionContext())return;
        CursorWord cursor=readCursorContext();
        if(cursor!=null&&!cursor.word().isEmpty())adoptCursorWord(cursor);
    }
    private void resetWordSession() {
        editingWord=null;
        wordDelete.clear();
        wordSession.reset();
        expectedSelections.clear();
        undoCorrection=null;
        suppressedCorrection=null;
    }
    private void rememberCaret(int position) {
        if (position<0) return;
        expectedSelections.addLast(position);
        while(expectedSelections.size()>32) expectedSelections.removeFirst();
    }
    private String displaySuggestion(String word) {
        if (capsLock) return word.toUpperCase(language.locale);
        String prefix=wordSession.prefix();
        boolean capital=prefix.isEmpty() ? shifted : Character.isUpperCase(prefix.codePointAt(0));
        if (capital && !word.isEmpty()) {
            int end=Character.charCount(word.codePointAt(0));
            return word.substring(0,end).toUpperCase(language.locale)+word.substring(end);
        }
        return word;
    }
    private void refreshSuggestions() {
        updateAutoCapitalization();
        if (clipboardPanel || loginConfirmPanel || emojiPanel || computerPanel || layoutPanel || translationMode || symbols || suggestionKeys[0]==null) return;
        java.util.ArrayList<String> candidates=new java.util.ArrayList<>();
        correctionCandidate=null; correctionIndex=keepIndex=emojiSuggestionIndex=shortcutSuggestionIndex=-1;
        if(predictionAllowed()&&wordSession.hasSuggestionContext()) {
            correctionCandidate=findCorrection(true);
            if(correctionCandidate!=null) {
                correctionIndex=0;
                candidates.add(correctionCandidate.word);
                String original=SuggestionModel.normalise(predictionLanguage(),wordSession.prefix());
                if(!original.equals(correctionCandidate.word)) { keepIndex=candidates.size(); candidates.add(original); }
            }
            if(editorEligible()){
                String expansion=personalEntries.expansion(wordSession.prefix());
                if(expansion!=null&&candidates.size()<3){shortcutSuggestionIndex=candidates.size();candidates.add(expansion);}
                for(String custom:personalEntries.words(predictionLanguage(),wordSession.prefix()))if(!candidates.contains(custom))candidates.add(custom);
            }
            for(String candidate:predictions().suggest(predictionLanguage(),wordSession,editorEligible()))
                if(!candidates.contains(candidate)) candidates.add(candidate);
            String contextual=wordSession.prefix().isEmpty()?EmojiCatalog.context(wordSession.previous1()):null;
            if(contextual!=null&&preferences().getBoolean("showEmoji",true)&&!candidates.isEmpty()){
                while(candidates.size()>2)candidates.remove(candidates.size()-1);
                if(shortcutSuggestionIndex>=candidates.size())shortcutSuggestionIndex=-1;
                emojiSuggestionIndex=candidates.size();candidates.add(contextual);
            }
        }
        if(suggestionStrip!=null) suggestionStrip.scrollTo(0,0);
        for(int i=0;i<suggestionKeys.length;i++) {
            String word=i<candidates.size()?candidates.get(i):null;
            suggestedWords[i]=word;
            KeyButton button=suggestionKeys[i];
            String displayed=word==null?"":(i==emojiSuggestionIndex||i==shortcutSuggestionIndex?word:displaySuggestion(word));
            if(i==correctionIndex && correctionCandidate!=null)
                displayed=(correctionCandidate.kind==CorrectionEngine.Kind.LAYOUT?"\u21aa ":"\u2248 ")
                        +CorrectionEngine.caseLike(correctionSource(correctionCandidate),word,correctionCandidate.language);
            if(!TextUtils.equals(button.getText(),displayed))button.setText(displayed);
            button.setContentDescription(word==null?"":(i==correctionIndex?"Correct to ":"Suggestion ")+displayed);
            button.setEnabled(word!=null);
            button.setVisibility(word==null?View.INVISIBLE:View.VISIBLE);
        }
    }
    private boolean blockSuggestion(int index) {
        if(!editorEligible()||!predictionAllowed()||symbols||clipboardPanel||index==keepIndex||index==emojiSuggestionIndex||index==shortcutSuggestionIndex||suggestedWords[index]==null)return true;
        KeyLayout.Language lang=index==correctionIndex&&correctionCandidate!=null?correctionCandidate.language:predictionLanguage();
        if(predictions().block(lang,suggestedWords[index])) {
            android.widget.Toast.makeText(this,"Suggestion blocked",android.widget.Toast.LENGTH_SHORT).show();
            refreshSuggestions();
        }
        return true;
    }
    private void chooseSuggestion(int index) {
        deleteUndo=null;
        if (!predictionAllowed() || symbols || clipboardPanel) return;
        String word=suggestedWords[index];
        if (word==null) return;
        if(index==emojiSuggestionIndex){insertEmoji(word);return;}
        if(index==shortcutSuggestionIndex&&editorEligible()){expandShortcut(word,automaticSuggestionBoundary());return;}
        String boundary=automaticSuggestionBoundary();
        if(index==correctionIndex && correctionCandidate!=null) {
            finishPendingCorrection();
            if(!acceptCorrection(correctionCandidate,boundary)) { resetWordSession(); refreshSuggestions(); }
            return;
        }
        if(editingWord!=null&&!editingWord.word().isEmpty()){
            CursorWord expected=editingWord;
            String fixed=displaySuggestion(word);
            if(replaceEditingWord(expected,fixed+boundary)){
                finishPendingCorrection();recordInteraction();captureCursorContext();refreshSuggestions();
            }else{captureCursorContext();refreshSuggestions();}
            return;
        }
        String tail=wordSession.completion(predictionLanguage(),word,capsLock,shifted,boundary);
        // Explicitly choosing the literal typed word or a completion never triggers autocorrection.
        if (tail!=null&&!tail.isEmpty()) commitInput(tail,true,false);
    }
    private String automaticSuggestionBoundary() {
        if(editingWord!=null&&!editingWord.word().isEmpty())return PunctuationSpacing.suggestionBoundary(editingWord.next);
        InputConnection connection=getCurrentInputConnection();
        if(connection==null||selectionStart<0||selectionEnd<0||!predictionAllowed())return " ";
        // Only the immediate following character, in eligible fields and on explicit suggestion selection.
        try{return PunctuationSpacing.suggestionBoundary(connection.getTextAfterCursor(1,0));}
        catch(RuntimeException unavailable){return " ";}
    }
    private void finishPendingCorrection() {
        UndoCorrection pending=undoCorrection;
        undoCorrection=null;
        if(pending==null || pending.editingCaretOffset>=0 || !trackWords() || !preferences().getBoolean("learnStyle",false))return;
        boolean same=pending.oldLayout==pending.target;
        if(pending.kind==CorrectionEngine.Kind.NEGATION_JOIN)
            predictions().learn(pending.target,"",same?pending.before.previous2:"",pending.word);
        else if(pending.kind==CorrectionEngine.Kind.NEGATION_SPLIT){
            String[] words=pending.word.split(" ",2);
            if(words.length==2){
                predictions().learn(pending.target,same?pending.before.previous2:"",same?pending.before.previous1:"",words[0]);
                predictions().learn(pending.target,same?pending.before.previous1:"",words[0],words[1]);
            }
        }else predictions().learn(pending.target,same?pending.before.previous2:"",same?pending.before.previous1:"",pending.word);
    }
    /** Replace a bounded, freshly verified whole word; do not touch neighboring separators. */
    private boolean replaceEditingWord(CursorWord expected,String replacement){
        CursorWord current=readCursorContext();
        if(expected==null||expected.word().isEmpty()||!expected.sameSpan(current))return false;
        InputConnection connection=getCurrentInputConnection();
        if(connection==null||selectionStart<current.left.length())return false;
        int caret=selectionEnd,start=caret-current.left.length(),end=caret+current.right.length();
        boolean batch=connection.beginBatchEdit(),changed=false;
        try{
            if(!connection.setSelection(start,end))return false;
            changed=connection.commitText(replacement,1);
            if(!changed)connection.setSelection(caret,caret);
            return changed;
        }finally{
            if(changed){selectionStart=selectionEnd=start+replacement.length();expectedSelections.clear();rememberCaret(selectionEnd);}
            if(batch)connection.endBatchEdit();
        }
    }
    /** Replace only the verified suffix of our own recent typing; never read other editor content. */
    private boolean replaceTypedSuffix(String expected,String replacement) {
        if(!editorEligible() || expected.isEmpty() || selectionStart<0 || selectionStart!=selectionEnd
                || selectionEnd<expected.length()) return false;
        InputConnection connection=getCurrentInputConnection();
        if(connection==null)return false;
        CharSequence actual=connection.getTextBeforeCursor(expected.length(),0);
        if(!TextUtils.equals(expected,actual))return false;
        int caret=selectionEnd,start=caret-expected.length();
        boolean batch=connection.beginBatchEdit();
        boolean changed=false;
        try {
            if(!connection.setSelection(start,caret))return false;
            changed=connection.commitText(replacement,1);
            if(!changed)connection.setSelection(caret,caret);
            return changed;
        } finally {
            if(changed) {
                selectionStart=selectionEnd=start+replacement.length();
                expectedSelections.clear();
                rememberCaret(selectionEnd);
            }
            if(batch)connection.endBatchEdit();
        }
    }
    private void selectLayout(KeyLayout.Language target) {
        cycle.select(target);language=target;
        preferences().edit().putString("language",target.name()).apply();
        shifted=capsLock=false; symbols=secondSymbols=false; lastShift=0;
    }
    private String correctionSource(CorrectionEngine.Candidate candidate){
        if(candidate.kind==CorrectionEngine.Kind.NEGATION_JOIN)
            return wordSession.negationJoinPrefix()+wordSession.prefix();
        return wordSession.prefix();
    }
    private boolean acceptCorrection(CorrectionEngine.Candidate candidate,String boundary) {
        WordSession.Snapshot before=wordSession.snapshot();
        KeyLayout.Language old=language;
        boolean join=candidate.kind==CorrectionEngine.Kind.NEGATION_JOIN;
        boolean split=candidate.kind==CorrectionEngine.Kind.NEGATION_SPLIT;
        if(join&&wordSession.negationJoinPrefix().isEmpty())return false;
        CursorWord edited=editingWord;
        boolean fromEditor=edited!=null&&!edited.word().isEmpty();
        if(fromEditor&&join)return false;
        String original=correctionSource(candidate);
        String fixed=CorrectionEngine.caseLike(original,candidate.word,candidate.language);
        if(fromEditor?!replaceEditingWord(edited,fixed+boundary):!replaceTypedSuffix(original,fixed+boundary))return false;
        if(old!=candidate.language)wordSession.reset();else wordSession.restore(before);
        if(fromEditor){wordSession.replacePrefix("");wordSession.accept(candidate.language,fixed+boundary,null);}
        else if(join){wordSession.rewindNegationForCorrection();wordSession.accept(candidate.language,fixed+boundary,null);}
        else if(split){wordSession.replacePrefix("");wordSession.accept(candidate.language,fixed+boundary,null);}
        else{
            wordSession.replacePrefix(fixed);
            wordSession.accept(candidate.language,boundary,null);
        } // Learn only after next deliberate typing, not on guess.
        boolean switchLayout=old!=candidate.language&&preferences().getBoolean("autoLanguage",true);
        if(switchLayout)selectLayout(candidate.language);
        else if(old!=candidate.language)wordSession.reset();
        else if(shifted&&!capsLock) { shifted=false; refreshShiftState(); }
        undoCorrection=new UndoCorrection(before,old,candidate.language,fixed+boundary,candidate.word,original,candidate.kind,
                fromEditor?edited.left.length():-1);
        if(fromEditor)captureCursorContext();
        suppressedCorrection=null;
        recordInteraction();
        manualCase=false;
        if(switchLayout)render();else refreshSuggestions();
        return true;
    }
    private boolean undoLastCorrection() {
        UndoCorrection pending=undoCorrection;
        undoCorrection=null;
        if(pending==null || !replaceTypedSuffix(pending.replacement,pending.original))return false;
        boolean changedLayout=language!=pending.oldLayout;
        if(changedLayout)selectLayout(pending.oldLayout);
        wordSession.restore(pending.before);
        if(pending.editingCaretOffset>=0){
            InputConnection connection=getCurrentInputConnection();
            int caret=selectionEnd-pending.original.length()+pending.editingCaretOffset;
            if(connection!=null&&caret>=0&&connection.setSelection(caret,caret)){
                selectionStart=selectionEnd=caret;rememberCaret(caret);
            }
            captureCursorContext();
        }
        suppressedCorrection=pending.before.prefix;
        recordInteraction();
        if(changedLayout)render();else refreshSuggestions();
        return true;
    }
    private void cancelDigitPaste() {
        digitPasteHandler.removeCallbacks(digitPasteStep);digitPasteText=null;digitPastePackage=null;digitPasteIndex=0;
    }
    private void pasteDigits() {
        cancelDigitPaste();
        if(!numericKeyEditor()||editor.inputType==InputType.TYPE_NULL||editor.packageName==null)return;
        // Explicit user chose this separate paste action; no automatic clipboard reads or saved sequence.
        android.content.ClipboardManager manager=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        CharSequence text=null;
        try {
            android.content.ClipData clip=manager==null?null:manager.getPrimaryClip();
            if(clip!=null&&clip.getItemCount()==1)text=clip.getItemAt(0).getText();
        }catch(SecurityException ignored){}
        if(!DigitPastePolicy.accepts(text)) {
            android.widget.Toast.makeText(this,"Clipboard must contain 2-32 digits only",android.widget.Toast.LENGTH_SHORT).show();return;
        }
        digitPasteText=text.toString();digitPastePackage=editor.packageName;digitPasteIndex=0;
        digitPasteDeadline=android.os.SystemClock.uptimeMillis()+6000;
        sendNextPastedDigit();
    }
    private void sendNextPastedDigit() {
        if(digitPasteText==null)return;
        if(android.os.SystemClock.uptimeMillis()>digitPasteDeadline||!isInputViewShown()) {cancelDigitPaste();return;}
        if(editor==null||getCurrentInputConnection()==null) {
            digitPasteHandler.postDelayed(digitPasteStep,80);return;
        }
        if(!numericKeyEditor()||!digitPastePackage.equals(editor.packageName)) {cancelDigitPaste();return;}
        char digit=digitPasteText.charAt(digitPasteIndex++);
        input(String.valueOf(digit));
        if(digitPasteText==null)return;
        if(digitPasteIndex>=digitPasteText.length())cancelDigitPaste();
        else digitPasteHandler.postDelayed(digitPasteStep,130);
    }
    private void pasteCurrent() {
        deleteUndo=null;
        resetWordSession();
        // Explicit user action. Ask the active editor to paste; do not inspect
        // or retain the system clipboard merely to perform an ordinary paste.
        InputConnection connection = getCurrentInputConnection();
        if (connection != null && connection.performContextMenuAction(android.R.id.paste)) {
            recordInteraction();
            selectionStart = selectionEnd = -1;
        }
        refreshSuggestions();
    }
    private void openClipboardPanel() {
        if (clipboardHistory == null || keyboard == null || !localToolsEligible()) return;
        clipboardSaved=false;clipboardHistory.captureCurrent();
        renderClipboardPanel();
    }

    private void renderClipboardPanel() {
        wordDelete.clear();
        if (keyboard == null || clipboardHistory == null || !localToolsEligible()) return;
        cancelHeldKey();
        clipboardPanel = true;
        keyboard.removeAllViews();
        int keyHeight = Math.max(40, Math.min(64, preferences().getInt("height", 48)));
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE)
            keyHeight = Math.min(keyHeight, 36);
        int rows = 4 + (!symbols && preferences().getBoolean("numberRow", false) ? 1 : 0);
        int listHeight = rows * (keyHeight+4) + 33 - 40;
        boolean ru = language == KeyLayout.Language.RU;
        boolean he = language == KeyLayout.Language.HE;
        String title = clipboardSaved?"Сохранённые":ru ? "Недавний буфер" : he ? "לוח אחרון" : "Recent clipboard";
        String clear = ru ? "Очистить" : he ? "נקה" : "Clear";
        boolean enabled = preferences().getBoolean("clipboardHistory", true);
        String empty = enabled
                ? (ru ? "Нет недавних элементов" : he ? "אין פריטים אחרונים" : "No recent copied text")
                : (ru ? "История отключена в настройках" : he ? "ההיסטוריה כבויה בהגדרות" : "History disabled in settings");
        ClipboardPanel panel = new ClipboardPanel(this, palette);
        java.util.Map<String,String> saved=personalEntries.list("phrases");
        java.util.List<String> items=clipboardSaved?new java.util.ArrayList<>(saved.keySet()):clipboardHistory.recent();
        keyboard.addView(panel.create(listHeight, title, clipboardSaved?"Назад":clear, clipboardSaved?"Нет сохранённых фраз":empty, items,
                this::render,
                () -> { if(clipboardSaved)clipboardSaved=false;else clipboardHistory.clear(); renderClipboardPanel(); },
                item -> { String value=clipboardSaved?saved.get(item):item;render();if(value!=null)commitInput(value,false); },
                clipboardSaved,()->{clipboardSaved=!clipboardSaved;renderClipboardPanel();},
                ()->startActivity(new android.content.Intent(this,SettingsActivity.class).putExtra("show_input",true)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)),
                item->{if(clipboardSaved)personalEntries.remove("phrases",item);else clipboardHistory.remove(item);renderClipboardPanel();},
                item->{String name=item.length()>128?item.substring(0,128):item;
                    if(personalEntries.save("phrases",null,name,item))renderClipboardPanel();
                }), new LinearLayout.LayoutParams(-1,-2));
    }

    private void openEmoji(){
        if(!localToolsEligible()||!preferences().getBoolean("showEmoji",true)||getCurrentInputConnection()==null)return;
        resetWordSession();emojiSearch=false;emojiQuery="";renderEmojiPanel();
    }
    private void renderEmojiPanel(){
        if(keyboard==null||!localToolsEligible())return;
        cancelHeldKey();wordDelete.clear();emojiPanel=true;clipboardPanel=loginConfirmPanel=false;
        java.util.Arrays.fill(suggestionKeys,null);java.util.Arrays.fill(suggestedWords,null);suggestionStrip=null;
        keyboard.removeAllViews();
        boolean landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        String title=language==KeyLayout.Language.RU?"Эмодзи":language==KeyLayout.Language.HE?"אימוג׳י":"Emoji";
        if(emojiSearch){renderEmojiSearch();return;}
        EmojiPanel panel=new EmojiPanel(this,palette);
        String frequentTitle=language==KeyLayout.Language.RU?"Часто используемые":language==KeyLayout.Language.HE?"בשימוש תכוף":"Frequently used";
        boolean learn=emojiPersonalization();
        String empty;
        if(language==KeyLayout.Language.RU)empty=learn?"Здесь появятся выбранные эмодзи":"Обучение стиля выключено";
        else if(language==KeyLayout.Language.HE)empty=learn?"כאן יופיעו האימוג׳י שנבחרו":"למידת סגנון כבויה";
        else empty=learn?"Your chosen emojis will appear here":"Style learning is off";
        java.util.function.Consumer<String> insert=new java.util.function.Consumer<String>() {
            @Override public void accept(String emoji) {
                insertEmoji(emoji);
                panel.updateFrequent(emojiCatalog.frequent(emojiPersonalization()),empty,this);
            }
        };
        keyboard.addView(panel.create(emojiCategory,landscape?70:172,title,
                this::render,this::delete,group->{emojiCategory=group;renderEmojiPanel();},
                insert,()->{emojiSearch=true;emojiQuery="";renderEmojiPanel();},
                items->emojiCatalog.rank(items,learn),frequentTitle),new LinearLayout.LayoutParams(-1,-2));
        panel.updateFrequent(emojiCatalog.frequent(learn),empty,insert);
    }

    private boolean emojiPersonalization(){return editorEligible()&&preferences().getBoolean("learnStyle",false);}
    private void insertEmoji(String emoji){if(!localToolsEligible())return;emojiCatalog.used(emoji,emojiPersonalization());commitInput(emoji,false,false);}
    private void renderEmojiSearch(){
        LinearLayout controls=row();
        key(controls,"←","Назад к категориям",1,ACTION,18,()->{emojiSearch=false;emojiQuery="";renderEmojiPanel();});
        key(controls,emojiQuery.isEmpty()?"Поиск RU / EN":emojiQuery,"Поиск эмодзи",4,KEY,15,()->{});
        key(controls,"⌫","Удалить символ поиска",1,ACTION,17,()->{
            if(!emojiQuery.isEmpty())emojiQuery=emojiQuery.substring(0,emojiQuery.offsetByCodePoints(emojiQuery.length(),-1));renderEmojiPanel();
        });
        java.util.List<String> found=emojiCatalog.search(emojiQuery,emojiPersonalization());
        android.widget.HorizontalScrollView results=new android.widget.HorizontalScrollView(this);
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.HORIZONTAL);results.addView(list);
        for(String emoji:found){
            KeyButton item=key(list,emoji,emoji,1,KEY,24,()->insertEmoji(emoji));
            item.setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));
        }
        if(found.isEmpty()){
            android.widget.TextView message=new android.widget.TextView(this);message.setText(emojiQuery.isEmpty()?"Введите запрос":"Ничего не найдено");
            message.setTextColor(palette.text);list.addView(message,new LinearLayout.LayoutParams(-2,dp(36)));
        }
        keyboard.addView(results,new LinearLayout.LayoutParams(-1,dp(44)));
        for(String[] letters:KeyLayout.letters(emojiSearchLanguage)){
            LinearLayout r=row();
            for(String letter:letters)key(r,letter,letter,1,KEY,18,()->{
                if(emojiQuery.length()<64)emojiQuery+=letter;renderEmojiPanel();
            });
        }
        LinearLayout bottom=row();
        key(bottom,emojiSearchLanguage.name(),"Язык поиска",1,ACTION,15,()->{
            emojiSearchLanguage=emojiSearchLanguage==KeyLayout.Language.RU?KeyLayout.Language.EN:KeyLayout.Language.RU;renderEmojiPanel();
        });
        key(bottom,"Пробел","Пробел поиска",3,KEY,15,()->{if(emojiQuery.length()<64)emojiQuery+=" ";renderEmojiPanel();});
        key(bottom,"Очистить","Очистить поиск",1.3f,ACTION,13,()->{emojiQuery="";renderEmojiPanel();});
    }
    private void closeLayoutPanel(){layoutPanel=false;layoutOriginal=null;layoutWord=null;layoutOrigin=null;layoutConnection=null;}
    private void openLayoutPanel(){
        if(!editorEligible()||!preferences().getBoolean("wrongLayout",true)||selectionStart<0||selectionEnd<0)return;
        InputConnection connection=getCurrentInputConnection();if(connection==null)return;
        int length=Math.abs(selectionEnd-selectionStart);if(length>512)return;
        try{
            String original;CursorWord word=null;
            if(length>0){
                CharSequence selected=connection.getSelectedText(0);
                if(selected==null||selected.length()!=length)return;original=selected.toString();
            }else{
                word=CursorWord.parse(connection.getTextBeforeCursor(CursorWord.BEFORE_LIMIT,0),connection.getTextAfterCursor(CursorWord.AFTER_LIMIT,0));
                if(word==null||word.word().isEmpty())return;original=word.word();
            }
            KeyLayout.Language source=CorrectionEngine.detectScript(original);if(source==null)return;
            layoutOriginal=original;layoutWord=word;layoutOrigin=editor;layoutConnection=connection;
            layoutStart=selectionStart;layoutEnd=selectionEnd;layoutPanel=true;renderLayoutPanel(source);
        }catch(RuntimeException unavailable){closeLayoutPanel();}
    }
    private void renderLayoutPanel(KeyLayout.Language source){
        cancelHeldKey();keyboard.removeAllViews();
        LinearLayout header=row();
        key(header,"←","Назад",1,ACTION,18,()->{closeLayoutPanel();render();});
        key(header,"Исправить раскладку","Исправить раскладку",4,KEY,17,()->{});
        for(KeyLayout.Language target:KeyLayout.Language.values()){
            String converted=CorrectionEngine.convertSelectedLayout(source,target,layoutOriginal);
            if(converted!=null){
                LinearLayout r=row();key(r,target.display, target.display,1.2f,ACTION,14,()->acceptLayoutFix(converted,target));
                key(r,converted,"Заменить на "+converted,4,KEY,18,()->acceptLayoutFix(converted,target));
            }
        }
    }
    private void acceptLayoutFix(String value,KeyLayout.Language target){
        if(!layoutPanel||layoutConnection!=getCurrentInputConnection()||layoutOrigin!=editor||!editorEligible()
                ||layoutStart!=selectionStart||layoutEnd!=selectionEnd){closeLayoutPanel();render();return;}
        boolean changed=false;
        try{
            if(layoutWord!=null)changed=replaceEditingWord(layoutWord,value);
            else{
                CharSequence selected=layoutConnection.getSelectedText(0);
                if(layoutOriginal.contentEquals(selected==null?"":selected)&&layoutConnection.commitText(value,1)){
                    selectionStart=selectionEnd=Math.min(layoutStart,layoutEnd)+value.length();rememberCaret(selectionEnd);changed=true;
                }
            }
        }catch(RuntimeException unavailable){}
        closeLayoutPanel();
        if(changed){resetWordSession();deleteUndo=null;recordInteraction();if(preferences().getBoolean("autoLanguage",true))selectLayout(target);captureCursorContext();}
        render();
    }
    private void updateAutoCapitalization(){
        if(!preferences().getBoolean("autoCapitalize",false)||capsLock||manualCase||symbols||language==KeyLayout.Language.HE
                ||computerPanel||layoutPanel||translationMode||voiceMode||clipboardPanel||emojiPanel||loginConfirmPanel
                ||editor==null||!PredictionEligibility.cursorContextAllowed(editor.inputType,editor.imeOptions,editor.hintText,editor.fieldName)
                ||selectionStart!=selectionEnd)return;
        InputConnection connection=getCurrentInputConnection();
        if(connection==null)return;
        try{
            boolean next=SentenceCapitalization.atStart(connection.getTextBeforeCursor(SentenceCapitalization.CONTEXT,0),selectionStart);
            if(next!=shifted){shifted=next;lastShift=0;refreshShiftState();}
        }catch(RuntimeException unavailable){/* Editor cannot provide context; keep manual input. */}
    }
    private void closeComputer(){computerPanel=false;computerCompactPanel=false;computer.reset();}
    private void openComputer(){
        if(translationMode||voiceMode||!preferences().getBoolean("showComputer",false)||getCurrentInputConnection()==null)return;
        resetWordSession();computer.reset();computerPanel=true;render();
    }
    private void computerModifier(LinearLayout r,String label,int flag){
        boolean armed=computer.armed(flag);
        KeyButton modifier=key(r,label,label+(armed?" on":" off"),1,armed?ACCENT:ACTION,14,()->{
            computer.toggle(flag);render();
        });
        if(fullLandscapeComputer()&&armed)markActiveModifier(modifier);
    }
    private boolean fullLandscapeComputer(){
        return computerPanel&&!computerCompactPanel&&computerLandscape()&&computerWideRendered;
    }
    private void markActiveModifier(KeyButton button){
        button.setSelected(true);
        button.setKeyHint("•",palette.accentText);
    }
    private void computerCaps(LinearLayout row){
        boolean active=computer.caps();
        KeyButton caps=key(row,"Caps","Caps Lock"+(active?" on":" off"),1,active?ACCENT:ACTION,13,()->{
            computer.toggleCaps();render();
        });
        if(active)markActiveModifier(caps);
    }
    private void computerKey(LinearLayout r,String label,int code,int extra,float weight){
        KeyButton button=key(r,label,label,weight,KEY,14,()->sendComputerKey(code,extra));
        if(label.length()==1&&label.charAt(0)>32&&label.charAt(0)<127)attachPreview(button);
    }
    private void computerKeys(LinearLayout r,String[] labels,int[] codes){
        for(int i=0;i<labels.length;i++)computerKey(r,labels[i],codes[i],0,1);
    }
    private void computerCharacters(String chars,int extra){
        LinearLayout r=row();
        for(int i=0;i<chars.length();i++){
            char c=chars.charAt(i);computerKey(r,String.valueOf(c),ComputerKeyboard.keyCode(c),extra,1);
        }
    }
    private boolean shouldUseWideComputer(){
        Configuration config=getResources().getConfiguration();
        int width=config.screenWidthDp;
        if(keyboardFrame!=null&&keyboardFrame.getWidth()>0){
            int usable=keyboardFrame.getWidth()-keyboardFrame.getPaddingLeft()-keyboardFrame.getPaddingRight();
            if(usable>0)width=Math.min(width,Math.round(usable/getResources().getDisplayMetrics().density));
        }
        return ComputerKeyboard.wideLayout(width,config.screenHeightDp,config.orientation==Configuration.ORIENTATION_LANDSCAPE);
    }
    private void renderWideComputer(){
        LinearLayout fn=row();
        computerKey(fn,"Esc",KeyEvent.KEYCODE_ESCAPE,0,1);
        for(int i=0;i<12;i++)computerKey(fn,"F"+(i+1),KeyEvent.KEYCODE_F1+i,0,1);
        LinearLayout digits=row();
        for(char c:"`1234567890-=".toCharArray())wideComputerCharacter(digits,c);
        computerKey(digits,"⌫",KeyEvent.KEYCODE_DEL,0,1.3f);
        LinearLayout qwerty=row();
        computerKey(qwerty,"Tab",KeyEvent.KEYCODE_TAB,0,1.3f);
        for(char c:"qwertyuiop[]\\".toCharArray())wideComputerCharacter(qwerty,c);
        LinearLayout home=row();
        computerModifier(home,"Ctrl",ComputerKeyboard.CTRL);
        if(computerLandscape())computerCaps(home);
        for(char c:"asdfghjkl;'".toCharArray())wideComputerCharacter(home,c);
        computerKey(home,"Enter",KeyEvent.KEYCODE_ENTER,0,1.5f);
        LinearLayout low=row();
        computerModifier(low,"Shift",ComputerKeyboard.SHIFT);
        for(char c:"zxcvbnm,./".toCharArray())wideComputerCharacter(low,c);
        computerKey(low,"Del",KeyEvent.KEYCODE_FORWARD_DEL,0,1);
        renderComputerBottom(true);
        if(!computerLandscape()){
            LinearLayout nav=row();
            computerKeys(nav,new String[]{"Home","End","PgUp","PgDn"},new int[]{KeyEvent.KEYCODE_MOVE_HOME,KeyEvent.KEYCODE_MOVE_END,KeyEvent.KEYCODE_PAGE_UP,KeyEvent.KEYCODE_PAGE_DOWN});
        }
    }
    private void wideComputerCharacter(LinearLayout row,char physical){
        if(!computerLandscape()){
            computerKey(row,String.valueOf(physical),ComputerKeyboard.keyCode(physical),0,1);
            return;
        }
        char mapped=ComputerKeyboard.landscapeLetter(language,physical);
        KeyButton button=key(row,String.valueOf(mapped),String.valueOf(mapped),1,KEY,14,()->{
            boolean shortcut=computer.armed(ComputerKeyboard.CTRL)||computer.armed(ComputerKeyboard.ALT)
                    ||computer.armed(ComputerKeyboard.SUPER);
            if(mapped==physical||shortcut){
                if(!shortcut)recordInteraction();
                sendComputerKey(ComputerKeyboard.keyCode(physical),0);
            }else{
                InputConnection connection=getCurrentInputConnection();
                if(connection==null||!computerPanel||computerCompactPanel)return;
                boolean uppercase=((computer.consume()&ComputerKeyboard.SHIFT)!=0)^computer.caps();
                String value=KeyLayout.shifted(String.valueOf(mapped),language,uppercase);
                resetWordSession();deleteUndo=null;
                if(connection.commitText(value,1))recordInteraction();
                if(computerPanel&&isInputViewShown())render();
            }
        });
        if(mapped==physical&&!Character.isLetter(physical)){
            int symbol=virtualShiftSymbol(ComputerKeyboard.keyCode(physical));
            if(symbol>0&&Character.isValidCodePoint(symbol)&&!Character.isISOControl(symbol)
                    &&!Character.isWhitespace(symbol)&&symbol!=physical)
                button.setKeyHint(new String(Character.toChars(symbol)),palette.hint);
        }
        button.setTag(new Glyph(String.valueOf(mapped),new String[0]));
        attachPreview(button);
    }
    private int virtualShiftSymbol(int keyCode){
        try{
            android.view.KeyCharacterMap map=android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD);
            return map.get(keyCode,KeyEvent.META_SHIFT_ON|KeyEvent.META_SHIFT_LEFT_ON);
        }catch(android.view.KeyCharacterMap.UnavailableException unavailable){
            return 0;
        }
    }
    private void addWideComputerSpace(LinearLayout base){
        KeyButton space=key(base,"",editLabel("Пробел; свайп меняет язык","Space; swipe to change language","רווח; החלקה מחליפה שפה"),
                4,KEY,14,()->{recordInteraction();sendComputerKey(KeyEvent.KEYCODE_SPACE,0);});
        space.setOnTouchListener(new View.OnTouchListener(){
            float x,y;boolean canceled;int direction;
            public boolean onTouch(View view,MotionEvent event){
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        x=event.getRawX();y=event.getRawY();canceled=false;direction=0;space.setPressed(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                    case MotionEvent.ACTION_UP:
                        float dx=event.getRawX()-x,dy=event.getRawY()-y;
                        if(!canceled&&Math.abs(dx)>=dp(42)&&Math.abs(dx)>1.5f*Math.abs(dy))direction=dx>0?1:-1;
                        if(Math.abs(dy)>dp(24)&&Math.abs(dy)>=Math.abs(dx))canceled=true;
                        if(event.getActionMasked()==MotionEvent.ACTION_MOVE)return true;
                        space.setPressed(false);
                        if(!canceled){
                            if(direction!=0)switchLanguage(direction);
                            else if(Math.abs(dx)<dp(24)&&Math.abs(dy)<dp(24))space.performClick();
                        }
                        return true;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        canceled=true;space.setPressed(false);return true;
                    default:return true;
                }
            }
        });
        addLanguageKey(base,0.95f);
    }
    private void computerPage(LinearLayout row,String label,String description,int page,float weight){
        key(row,label,description,weight,computer.page==page?ACCENT:ACTION,12,()->{
            if(computer.page!=page){computer.page=page;render();}
        });
    }
    private void renderComputer(){
        computerWideRendered=shouldUseWideComputer();
        if(computerCompactPanel){renderCompactComputer();return;}
        if(computerWideRendered){renderWideComputer();return;}
        LinearLayout top=row();
        key(top,"ABC","Return to normal keyboard",1.1f,ACTION,12,()->{closeComputer();render();});
        computerPage(top,"QWERTY","Developer letters and numbers",ComputerKeyboard.QWERTY,1.75f);
        computerPage(top,"F1–12","Developer function keys",ComputerKeyboard.FUNCTIONS,1.3f);
        computerPage(top,"#+=","Developer symbols",ComputerKeyboard.SYMBOLS,1.1f);
        addCompactComputerToggle(top);

        LinearLayout modifiers=row();
        computerKey(modifiers,"Esc",KeyEvent.KEYCODE_ESCAPE,0,1);
        computerKey(modifiers,"Tab",KeyEvent.KEYCODE_TAB,0,1);
        computerModifier(modifiers,"Ctrl",ComputerKeyboard.CTRL);
        computerModifier(modifiers,"Alt",ComputerKeyboard.ALT);
        computerModifier(modifiers,"Shift",ComputerKeyboard.SHIFT);
        if(computer.page==ComputerKeyboard.FUNCTIONS){
            LinearLayout f1=row(),f2=row();
            for(int i=0;i<6;i++)computerKey(f1,"F"+(i+1),KeyEvent.KEYCODE_F1+i,0,1);
            for(int i=6;i<12;i++)computerKey(f2,"F"+(i+1),KeyEvent.KEYCODE_F1+i,0,1);
            if(computerLandscape()){
                computerKeys(row(),new String[]{"Ins","Del"},
                        new int[]{KeyEvent.KEYCODE_INSERT,KeyEvent.KEYCODE_FORWARD_DEL});
            }else{
                computerKeys(row(),new String[]{"Home","End","PgUp","PgDn","Ins","Del"},
                        new int[]{KeyEvent.KEYCODE_MOVE_HOME,KeyEvent.KEYCODE_MOVE_END,KeyEvent.KEYCODE_PAGE_UP,
                                KeyEvent.KEYCODE_PAGE_DOWN,KeyEvent.KEYCODE_INSERT,KeyEvent.KEYCODE_FORWARD_DEL});
            }
        }else if(computer.page==ComputerKeyboard.QWERTY){
            computerCharacters("1234567890",0);computerCharacters("qwertyuiop",0);computerCharacters("asdfghjkl",0);
            LinearLayout r=row();
            for(char c:"zxcvbnm".toCharArray())computerKey(r,String.valueOf(c),ComputerKeyboard.keyCode(c),0,1);
            computerKey(r,"⌫",KeyEvent.KEYCODE_DEL,0,1.2f);
        }else{
            computerCharacters("`-=[]\\;',./",0);
            LinearLayout a=row(),b=row();
            String normal="1234567890", shiftedSymbols="!@#$%^&*()";
            for(int i=0;i<normal.length();i++)computerKey(a,shiftedSymbols.substring(i,i+1),ComputerKeyboard.keyCode(normal.charAt(i)),ComputerKeyboard.SHIFT,1);
            String originals="`-=[]\\;',./", shiftedPunctuation="~_+{}|:\"<>?";
            for(int i=0;i<originals.length();i++)computerKey(b,shiftedPunctuation.substring(i,i+1),ComputerKeyboard.keyCode(originals.charAt(i)),ComputerKeyboard.SHIFT,1);
        }
        renderComputerBottom(false);
    }
    private void addCompactComputerToggle(LinearLayout row){
        String label=language==KeyLayout.Language.RU?"Панель":language==KeyLayout.Language.HE?"סרגל":"Panel";
        String description=language==KeyLayout.Language.RU?"Открыть компактную панель разработчика"
                :language==KeyLayout.Language.HE?"פתיחת סרגל מפתחים קומפקטי":"Open compact developer toolbar";
        key(row,label,description,1.25f,ACTION,11,()->{computerCompactPanel=true;render();});
    }
    private void renderCompactComputer(){
        LinearLayout top=row(),bottom=row();
        computerKeys(top,new String[]{"Esc","/","-"},
                new int[]{KeyEvent.KEYCODE_ESCAPE,KeyEvent.KEYCODE_SLASH,KeyEvent.KEYCODE_MINUS});
        if(computerLandscape()){
            top.setBaselineAligned(false);
            landscapeNavigationKey(top,true,false);
            computerKey(top,"↑",KeyEvent.KEYCODE_DPAD_UP,0,1);
            landscapeNavigationKey(top,false,false);
        }else{
            computerKeys(top,new String[]{"Home","↑","End","PgUp"},
                    new int[]{KeyEvent.KEYCODE_MOVE_HOME,KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_MOVE_END,KeyEvent.KEYCODE_PAGE_UP});
        }
        String keyboardLabel=language==KeyLayout.Language.RU?"Вернуться к клавиатуре разработчика"
                :language==KeyLayout.Language.HE?"חזרה למקלדת המפתחים":"Return to developer keyboard";
        KeyButton full=key(top,"",keyboardLabel,1,ACTION,15,()->{computerCompactPanel=false;render();});
        full.setIcon(KeyButton.Icon.COMPUTER);
        computerKey(bottom,"Tab",KeyEvent.KEYCODE_TAB,0,1);
        computerModifier(bottom,"Ctrl",ComputerKeyboard.CTRL);
        computerModifier(bottom,"Alt",ComputerKeyboard.ALT);
        computerKeys(bottom,new String[]{"←","↓","→"},new int[]{KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT});
        if(!computerLandscape())computerKey(bottom,"PgDn",KeyEvent.KEYCODE_PAGE_DOWN,0,1);
        String settings=language==KeyLayout.Language.RU?"Настройки клавиатуры"
                :language==KeyLayout.Language.HE?"הגדרות המקלדת":"Keyboard settings";
        key(bottom,"⚙︎",settings,1,ACTION,17,()->startActivity(new android.content.Intent(this,SettingsActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)));
    }
    private LinearLayout computerSubRow(){
        LinearLayout strip=new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        return strip;
    }
    private void renderComputerBottom(boolean wide){
        LinearLayout strip=row();
        strip.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout base=computerSubRow();
        strip.addView(base,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1));
        if(wide){
            key(base,"ABC","Return to normal keyboard",1.3f,ACTION,14,()->{closeComputer();render();});
            computerModifier(base,"Alt",ComputerKeyboard.ALT);
            if(computerLandscape())computerModifier(base,"Super",ComputerKeyboard.SUPER);
            if(computerLandscape())addWideComputerSpace(base);
            else key(base,"","Space",4,KEY,14,()->sendComputerKey(KeyEvent.KEYCODE_SPACE,0));
            computerKey(base,"Ins",KeyEvent.KEYCODE_INSERT,0,1);
            addCompactComputerToggle(base);
        }else{
            key(base,"","Space",2.5f,KEY,14,()->sendComputerKey(KeyEvent.KEYCODE_SPACE,0));
            if(computer.page!=ComputerKeyboard.QWERTY)computerKey(base,"⌫",KeyEvent.KEYCODE_DEL,0,1);
            computerKey(base,"Enter",KeyEvent.KEYCODE_ENTER,0,1.4f);
        }

        LinearLayout arrows=new LinearLayout(this);
        arrows.setOrientation(LinearLayout.VERTICAL);
        strip.addView(arrows,new LinearLayout.LayoutParams(dp(wide?150:108),LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout upper=computerSubRow(),lower=computerSubRow();
        arrows.addView(upper,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT));
        arrows.addView(lower,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT));
        if(computerLandscape()){
            upper.setBaselineAligned(false);
            landscapeNavigationKey(upper,true,true);
        }else upper.addView(new View(this),new LinearLayout.LayoutParams(0,0,1));
        computerArrow(upper,"↑",KeyEvent.KEYCODE_DPAD_UP);
        if(computerLandscape())landscapeNavigationKey(upper,false,true);
        else upper.addView(new View(this),new LinearLayout.LayoutParams(0,0,1));
        computerArrow(lower,"←",KeyEvent.KEYCODE_DPAD_LEFT);
        computerArrow(lower,"↓",KeyEvent.KEYCODE_DPAD_DOWN);
        computerArrow(lower,"→",KeyEvent.KEYCODE_DPAD_RIGHT);
    }
    private boolean computerLandscape(){
        return getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
    }
    private void landscapeNavigationKey(LinearLayout row,boolean start,boolean alignToArrows){
        String label=start?"Home":"End",hint=start?"PgUp":"PgDn";
        int primary=start?KeyEvent.KEYCODE_MOVE_HOME:KeyEvent.KEYCODE_MOVE_END;
        int alternate=start?KeyEvent.KEYCODE_PAGE_UP:KeyEvent.KEYCODE_PAGE_DOWN;
        KeyButton button=key(row,label,label+"; "+editLabel("удерживайте для ","hold for ","החזקה עבור ")+hint,
                1,alignToArrows?ACTION:KEY,10,()->sendComputerKey(primary,0));
        android.text.SpannableString caption=new android.text.SpannableString(label+"\n"+hint);
        caption.setSpan(new android.text.style.RelativeSizeSpan(0.8f),label.length()+1,caption.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        caption.setSpan(new android.text.style.ForegroundColorSpan(palette.hint),label.length()+1,caption.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setSingleLine(false);
        button.setIncludeFontPadding(false);
        button.setMaxLines(2);
        button.setLineSpacing(0,0.9f);
        int height=getResources().getConfiguration().screenHeightDp;
        float labelDp=alignToArrows&&ComputerKeyboard.landscapeArrowHeight(height)<=19?8f:10f;
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,labelDp);
        button.setText(caption);
        if(alignToArrows)setComputerArrowSize(button);
        attachHold(button,null,()->sendComputerKey(alternate,0));
    }
    private void computerArrow(LinearLayout row,String label,int code){
        KeyButton button=key(row,label,label,1,ACTION,15,()->sendComputerKey(code,0));
        setComputerArrowSize(button);
    }
    private void setComputerArrowSize(KeyButton button){
        LinearLayout.LayoutParams size=(LinearLayout.LayoutParams)button.getLayoutParams();
        Configuration config=getResources().getConfiguration();
        size.height=dp(config.orientation==Configuration.ORIENTATION_LANDSCAPE
                ?ComputerKeyboard.landscapeArrowHeight(config.screenHeightDp):27);
        size.topMargin=size.bottomMargin=dp(1);
        button.setLayoutParams(size);
    }
    private void sendComputerKey(int code,int extra){
        deleteUndo=null;
        InputConnection connection=getCurrentInputConnection();
        int modifiers=computer.consume()|extra;
        if(fullLandscapeComputer()){
            if(computer.caps())modifiers|=ComputerKeyboard.CAPS;
        }else modifiers&=~ComputerKeyboard.SUPER;
        if(connection==null||!computerPanel)return;
        resetWordSession();
        sendModifiedKey(connection,code,modifiers);
        if(computerPanel&&isInputViewShown())render();
    }
    private void sendModifiedKey(InputConnection connection,int code,int modifiers){
        int held=modifiers&ComputerKeyboard.CAPS;
        long now=android.os.SystemClock.uptimeMillis();
        int[] bits={ComputerKeyboard.CTRL,ComputerKeyboard.ALT,ComputerKeyboard.SHIFT,ComputerKeyboard.SUPER};
        try{
            for(int bit:bits)if((modifiers&bit)!=0){
                held|=bit;sendComputerEvent(connection,now,KeyEvent.ACTION_DOWN,ComputerKeyboard.modifierKey(bit),held);
            }
            try{sendComputerEvent(connection,now,KeyEvent.ACTION_DOWN,code,held);}
            finally{sendComputerEvent(connection,now,KeyEvent.ACTION_UP,code,held);}
        }catch(RuntimeException editorGone){/* Active editor may have closed. */}
        finally{
            for(int i=bits.length-1;i>=0;i--)if((held&bits[i])!=0){
                int bit=bits[i];held&=~bit;
                try{sendComputerEvent(connection,now,KeyEvent.ACTION_UP,ComputerKeyboard.modifierKey(bit),held);}
                catch(RuntimeException editorGone){/* Release every remaining modifier. */}
            }
        }
    }
    private void sendComputerEvent(InputConnection connection,long down,int action,int code,int held){
        connection.sendKeyEvent(new KeyEvent(down,android.os.SystemClock.uptimeMillis(),action,code,0,
                ComputerKeyboard.meta(held),android.view.KeyCharacterMap.VIRTUAL_KEYBOARD,0,
                KeyEvent.FLAG_SOFT_KEYBOARD|KeyEvent.FLAG_KEEP_TOUCH_MODE,android.view.InputDevice.SOURCE_KEYBOARD));
    }
    private void render() {
        wordDelete.clear();
        if (keyboard == null) return;
        clipboardPanel = loginConfirmPanel = emojiPanel = false;
        configureKeyboardFrame();
        placementGaps.clear();
        cancelHeldKey();
        keyboard.removeAllViews();shiftKey=null;
        if(voiceMode){renderVoicePanel();return;}
        if(languagePickerPanel){renderLanguagePicker();return;}
        if(computerPanel){renderComputer();return;}
        if(textEditPanel&&textEditEligible()){renderTextEdit();return;}
        if(pendingClear!=null){renderClearFieldConfirm();return;}
        if(layoutPanel){KeyLayout.Language from=CorrectionEngine.detectScript(layoutOriginal);if(from!=null){renderLayoutPanel(from);return;}closeLayoutPanel();}
        renderPlacementControls();
        updateAutoCapitalization();
        if(translationMode)renderTranslationToolbar();else{renderClipboardToolbar();refreshSuggestions();}
        if (!symbols && preferences().getBoolean("numberRow", false)) {
            LinearLayout numbers = row();
            String[] numberKeys=KeyLayout.numberRow(language);
            for (int j=0;j<numberKeys.length;j++){
                if(j==numberKeys.length/2)addPlacementGap(numbers);
                glyph(numbers,numberKeys[j],new String[0],16);
            }
        }
        String[][] rows = symbols ? KeyLayout.symbols(secondSymbols) : KeyLayout.letters(language);
        for (int i = 0; i < rows.length; i++) {
            LinearLayout r = row();
            float actionWidth = language == KeyLayout.Language.EN ? 1.15f : 1f;
            if (i == rows.length - 1) {
                shiftKey = key(r, symbols ? (secondSymbols ? "#1?" : "#+=") : "",
                        symbols ? "Change symbol page" : "Shift", actionWidth, shifted ? ACCENT : ACTION, 19, this::shift);
                if(!symbols) refreshShiftIcon();
            }
            for (int j = 0; j < rows[i].length; j++) {
                if(j==rows[i].length/2)addPlacementGap(r);
                String value = rows[i][j];
                glyph(r, value, symbols ? KeyLayout.symbolAlternatives(value) : KeyLayout.alternatives(language, i, j, value), 21);
            }
            if (i == rows.length - 1) {
                KeyButton backspace=key(r,"\u232b","Delete; hold to repeat",actionWidth,ACTION,19,this::delete);
                attachRepeatDelete(backspace);
            }
        }
        LinearLayout bottom = row();
        KeyButton symbolKey=key(bottom,symbols?"ABC":"#1?",symbols?"Return to letters":"Toggle symbols; hold for settings",1.25f,ACTION,14,()->{
            symbols=!symbols;secondSymbols=false;shifted=capsLock=false;
            manualCase=false;lastShift=0;render();
        });
        if(!symbols){
            symbolKey.setCornerGear(true,palette.hint);
            attachHold(symbolKey,null,()->startActivity(new android.content.Intent(this,SettingsActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)),500,false);
        }
        if(textEditEligible()&&preferences().getBoolean("showTextEditor",false))
            key(bottom,"✎","Text editing",1f,ACTION,16,this::openTextEdit);
        boolean globeVisible=preferences().getBoolean("showGlobe",false);
        boolean computerVisible=!translationMode&&preferences().getBoolean("showComputer",false);
        if(computerVisible){
            KeyButton computerKey=key(bottom,"",globeVisible?"Computer keyboard; hold to switch language":"Computer keyboard",1.05f,ACTION,19,this::openComputer);
            computerKey.setIcon(KeyButton.Icon.COMPUTER);
            if(globeVisible){computerKey.setCornerGlobe(true,palette.hint);attachHold(computerKey,null,()->switchLanguage(1));}
        }else if(globeVisible){
            KeyButton globe=key(bottom,"", "Switch language; hold for system input methods",1.05f,ACTION,19,()->switchLanguage(1));
            globe.setGlobeIcon(true);
            attachHold(globe,null,()->{
                InputMethodManager manager=(InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
                if(manager!=null)manager.showInputMethodPicker();
            });
        }
        punctuation(bottom, ",", "Comma", new String[]{"!", "?", ";", ":", "-", "@", "_", "|", "~"});
        boolean voiceHold=localToolsEligible()&&!translationMode&&preferences().getBoolean("showVoice",true);
        boolean directLanguageKey=!symbols&&!translationMode;
        float spaceWeight=(globeVisible||computerVisible)?4.55f:5.6f;
        addPlacementGap(bottom);
        String spaceLabel=normalPlacement()==KeyboardPlacement.SPLIT?language.name():language.display;
        KeyButton space=key(bottom,"‹ "+spaceLabel+" ›",voiceHold?"Space; swipe for language; hold for voice":"Space; swipe to change language",
                spaceWeight-(directLanguageKey?1.05f:0),KEY,14,()->input(" "));
        if(voiceHold){
            space.setCornerMic(true,palette.hint);
            space.setPadding(dp(15),0,dp(15),0);
            attachHold(space,null,this::openVoice);
        }
        if(directLanguageKey)addLanguageKey(bottom,1.05f);
        punctuation(bottom, ".", "Period", new String[]{"?", "!", "…", ":", ";", "'", "=", "`", "\\"});
        KeyButton enter=key(bottom,"",enterDescription(),1.5f,ACCENT,17,this::enter);
        enter.setIcon(enterIcon());
        centerPlacementGaps();
        showInlineAutofill();
    }
    private boolean textEditEligible(){
        return !translationMode&&!voiceMode&&!computerPanel&&!declaredLogin()
                &&localToolsEligible()&&editor!=null
                &&(editor.imeOptions&EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)==0
                &&(editor.inputType&InputType.TYPE_MASK_CLASS)==InputType.TYPE_CLASS_TEXT;
    }
    private void clearTextEdit(){
        placementDragWidth=placementDragX=placementDragLift=placementDragGap=-1;
        textEditPanel=textEditSelect=false;textEditEditor=null;textEditConnection=null;
    }
    private void openTextEdit(){
        if(!textEditEligible()||!isInputViewShown())return;
        InputConnection connection=getCurrentInputConnection();
        if(connection==null)return;
        textEditPanel=true;textEditSelect=false;textEditEditor=editor;textEditConnection=connection;
        clearInlineAutofill();render();
    }
    private InputConnection activeTextEdit(){
        InputConnection connection=getCurrentInputConnection();
        if(!textEditPanel||!isInputViewShown()||!textEditEligible()||textEditEditor!=editor
                ||textEditConnection!=connection)return null;
        return connection;
    }
    private String editLabel(String ru,String en,String he){
        return language==KeyLayout.Language.RU?ru:language==KeyLayout.Language.HE?he:en;
    }
    private void renderTextEdit(){
        LinearLayout top=row();
        editKey(top,"ABC",editLabel("Назад","Return to keyboard","חזרה למקלדת"),()->{clearTextEdit();render();});
        editKey(top,textEditSelect?"✓+⇧":"⇧",editLabel("Расширять выделение","Extend selection","הרחבת בחירה"),()->{
            if(activeTextEdit()!=null){textEditSelect=!textEditSelect;render();}
        });
        editKey(top,editLabel("Всё","All","הכול"),"Select all",()->editContext(android.R.id.selectAll));
        editKey(top,"↶","Undo",()->editContext(android.R.id.undo));
        editKey(top,"↷","Redo",()->editContext(android.R.id.redo));
        LinearLayout move=row();
        editKey(move,"|←","Line start",()->editMove(KeyEvent.KEYCODE_MOVE_HOME,0));
        editKey(move,"«","Previous word",()->editMove(KeyEvent.KEYCODE_DPAD_LEFT,ComputerKeyboard.CTRL));
        editKey(move,"←","Left",()->editMove(KeyEvent.KEYCODE_DPAD_LEFT,0));
        editKey(move,"↑","Up one line",()->editMove(KeyEvent.KEYCODE_DPAD_UP,0));
        editKey(move,"↓","Down one line",()->editMove(KeyEvent.KEYCODE_DPAD_DOWN,0));
        editKey(move,"→","Right",()->editMove(KeyEvent.KEYCODE_DPAD_RIGHT,0));
        editKey(move,"»","Next word",()->editMove(KeyEvent.KEYCODE_DPAD_RIGHT,ComputerKeyboard.CTRL));
        editKey(move,"→|","Line end",()->editMove(KeyEvent.KEYCODE_MOVE_END,0));
        LinearLayout clip=row();
        editKey(clip,editLabel("Копировать","Copy","העתקה"),"Copy",()->editContext(android.R.id.copy));
        editKey(clip,editLabel("Вырезать","Cut","גזירה"),"Cut",()->editContext(android.R.id.cut));
        editKey(clip,editLabel("Вставить","Paste","הדבקה"),"Paste",()->editContext(android.R.id.paste));
        TextView info=new TextView(this);
        info.setText(editLabel("Работа команд зависит от приложения","Editing commands depend on the app","פקודות עריכה תלויות באפליקציה"));
        info.setGravity(Gravity.CENTER);info.setTextColor(palette.text);info.setTextSize(11);
        keyboard.addView(info,new LinearLayout.LayoutParams(-1,-2));
    }
    private void editKey(LinearLayout row,String title,String description,Runnable action){
        key(row,title,description,1f,ACTION,14,action);
    }
    private void editContext(int action){
        InputConnection connection=activeTextEdit();
        if(connection==null)return;
        if(!connection.performContextMenuAction(action)) android.widget.Toast.makeText(this,
                editLabel("Команда недоступна","Action not supported","הפעולה אינה נתמכת"),
                android.widget.Toast.LENGTH_SHORT).show();
    }
    private void editMove(int code,int meta){
        InputConnection connection=activeTextEdit();
        if(connection==null)return;
        int modifier=meta|(textEditSelect?ComputerKeyboard.SHIFT:0);
        sendModifiedKey(connection,code,modifier);
    }
    // Keep letter touch targets in place when only case changes.
    private void refreshShiftState() {
        if (keyboard == null || symbols || computerPanel) return;
        for (int i = 0; i < keyboard.getChildCount(); i++) {
            if(!(keyboard.getChildAt(i) instanceof LinearLayout))continue;
            LinearLayout row = (LinearLayout) keyboard.getChildAt(i);
            for (int j = 0; j < row.getChildCount(); j++) {
                View v = row.getChildAt(j);
                if (v instanceof KeyButton && v.getTag() instanceof Glyph) {
                    updateGlyph((KeyButton)v, (Glyph)v.getTag());
                }
            }
        }
        refreshShiftIcon();
    }
    private void addLanguageKey(LinearLayout row,float weight){
        String description=language==KeyLayout.Language.RU?"Сменить язык; удержание — список языков"
                :language==KeyLayout.Language.HE?"החלפת שפה; לחיצה ארוכה לרשימת שפות"
                :"Switch language; hold for language list";
        KeyButton direct=key(row,language.name(),description+"; "+language.display,
                weight,ACTION,13,()->switchLanguage(1));
        attachHold(direct,null,this::openLanguagePicker);
    }
    private void openLanguagePicker() {
        if((symbols&&!computerPanel)||translationMode||!isInputViewShown())return;
        languagePickerPanel=true;
        render();
    }
    private void closeLanguagePicker() {
        languagePickerPanel=false;
        render();
    }
    private void renderLanguagePicker() {
        boolean ru=language==KeyLayout.Language.RU, he=language==KeyLayout.Language.HE;
        LinearLayout header=row();
        key(header,"←",ru?"Закрыть список языков":he?"סגירת רשימת השפות":"Close language list",
                1,ACTION,17,this::closeLanguagePicker);
        android.widget.TextView title=new android.widget.TextView(this);
        title.setText(ru?"Язык ввода":he?"שפת קלט":"Input language");
        title.setTextSize(16);title.setTextColor(palette.text);title.setGravity(Gravity.CENTER);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(36),4));
        // All three built-in layouts remain available without a separate dictionary pack.
        for(KeyLayout.Language target:KeyLayout.Language.values()){
            boolean active=target==language;
            KeyButton item=key(row(),(active?"✓  ":"")+target.display,
                    target.display+(active?(ru?", выбран":he?", נבחרה":", selected"):""),1,
                    active?ACCENT:KEY,16,()->{
                languagePickerPanel=false;
                if(target!=language){
                    resetWordSession();selectLayout(target);manualCase=false;
                }
                render();
            });
            item.setSelected(active);
        }
    }
    @Override public boolean onKeyDown(int keyCode,KeyEvent event) {
        if(keyCode==KeyEvent.KEYCODE_BACK&&(languagePickerPanel||pendingClear!=null||textEditPanel))return true;
        return super.onKeyDown(keyCode,event);
    }
    @Override public boolean onKeyUp(int keyCode,KeyEvent event) {
        if(keyCode==KeyEvent.KEYCODE_BACK){
            if(languagePickerPanel){closeLanguagePicker();return true;}
            if(textEditPanel){clearTextEdit();render();return true;}
            if(pendingClear!=null){dismissFieldClear(false);return true;}
        }
        return super.onKeyUp(keyCode,event);
    }
    private void switchLanguage(int direction) {
        resetWordSession();
        language = cycle.step(direction);
        preferences().edit().putString("language", language.name()).apply();
        shifted = capsLock = false; symbols = secondSymbols = false; manualCase=false; lastShift = 0;
        render();
    }
    private void recordInteraction() {
        cycle.textEntered();
        SharedPreferences prefs = preferences();
        String last = cycle.lastPrimary().name();
        if (!last.equals(prefs.getString("lastPrimary", "")))
            prefs.edit().putString("lastPrimary", last).apply();
    }
    private void shift() {
        if (symbols) { secondSymbols = !secondSymbols; render(); return; }
        manualCase=true;
        long now = android.os.SystemClock.uptimeMillis();
        if (capsLock) { shifted = capsLock = false; }
        else if (shifted && lastShift != 0 && now - lastShift < 350) capsLock = true;
        else shifted = !shifted;
        lastShift = now;
        refreshShiftState();
        refreshSuggestions();
    }
    private boolean numericKeyEditor() {
        if(editor==null)return false;
        int type=editor.inputType & InputType.TYPE_MASK_CLASS;
        return type==InputType.TYPE_CLASS_NUMBER || type==InputType.TYPE_CLASS_PHONE
                || type==InputType.TYPE_CLASS_DATETIME || editor.inputType==InputType.TYPE_NULL;
    }
    private void input(String text) {
        if(translationMode){
            int spaces=PunctuationSpacing.spacesBefore(translationDraft,text);
            if(spaces>0)translationDraft.setLength(translationDraft.length()-spaces);
            appendTranslation(text);return;
        }
        commitInput(text,true,true);
    }
    private void commitInput(String text, boolean typed) { commitInput(text,typed,typed); }
    /** Commit typed attaching punctuation, replacing only a bounded adjacent run of ASCII spaces. */
    private boolean commitWithPunctuationSpacing(InputConnection connection,String text,boolean typed){
        if(connection==null)return false;
        if(!typed||!editorEligible()||selectionStart<1||selectionStart!=selectionEnd||!PunctuationSpacing.attaches(text))
            return connection.commitText(text,1);
        int spaces;
        try{spaces=PunctuationSpacing.spacesBefore(connection.getTextBeforeCursor(PunctuationSpacing.MAX_SPACES+1,0),text);}
        catch(RuntimeException unavailable){return connection.commitText(text,1);}
        if(spaces<=0||spaces>selectionStart)return connection.commitText(text,1);
        int caret=selectionStart;
        boolean batch=connection.beginBatchEdit(),trimmed=false;
        try{
            if(connection.deleteSurroundingText(spaces,0)){
                trimmed=true;selectionStart=selectionEnd=caret-spaces;rememberCaret(selectionEnd);
            }
            boolean committed=connection.commitText(text,1);
            if(!committed&&trimmed){
                // An editor may reject the punctuation; restore the removed spaces when possible.
                StringBuilder restore=new StringBuilder(spaces);for(int i=0;i<spaces;i++)restore.append(' ');
                if(connection.commitText(restore,1)){selectionStart=selectionEnd=caret;rememberCaret(caret);}
                else resetWordSession();
            }
            return committed;
        }finally{if(batch)connection.endBatchEdit();}
    }
    private boolean expandShortcut(String expansion,String boundary){
        if(!editorEligible()||wordSession.prefix().isEmpty())return false;
        CursorWord edited=editingWord;
        boolean replaced=edited!=null&&!edited.word().isEmpty()?replaceEditingWord(edited,expansion+boundary)
                :replaceTypedSuffix(wordSession.prefix(),expansion+boundary);
        if(replaced){resetWordSession();recordInteraction();captureCursorContext();manualCase=false;refreshSuggestions();}
        return replaced;
    }
    private void commitInput(String text, boolean typed, boolean allowAuto) {
        deleteUndo=null;
        InputConnection connection = getCurrentInputConnection();
        if(typed && connection!=null && numericKeyEditor() && text.length()==1
                && text.charAt(0)>='0' && text.charAt(0)<='9') {
            // Some segmented number editors advance from key events, not commitText.
            // Deliver one standard numeric key pair; never force focus or submit an action.
            resetWordSession(); selectionStart=selectionEnd=-1;
            recordInteraction();
            sendDownUpKeyEvents(KeyEvent.KEYCODE_0+text.charAt(0)-'0');
            return;
        }
        if (!typed || (selectionStart>=0 && selectionEnd>=0 && selectionStart!=selectionEnd))
            resetWordSession();
        if(typed){
            captureExistingWordIfNeeded();
            finishPendingCorrection();
        }
        if(typed&&allowAuto&&" ".equals(text)&&editorEligible()&&preferences().getBoolean("expandShortcuts",true)
                &&(editingWord==null||editingWord.right.isEmpty())){
            String expansion=personalEntries.expansion(wordSession.prefix());
            if(expansion!=null&&expandShortcut(expansion,automaticSuggestionBoundary()))return;
        }
        if(typed&&allowAuto&&CorrectionEngine.automaticBoundary(text)&&trackWords()
                &&(editingWord==null||editingWord.right.isEmpty())
                &&preferences().getBoolean("autocorrect",true)){
            CorrectionEngine.Candidate candidate=findCorrection(true,true);
            if(candidate!=null&&candidate.automatic&&acceptCorrection(candidate,text))return;
        }
        KeyLayout.Language wordLanguage=predictionLanguage();
        if (commitWithPunctuationSpacing(connection,text,typed)) {
            if(text.codePoints().anyMatch(Character::isLetter))manualCase=false;
            recordInteraction();
            if (selectionStart >= 0 && selectionEnd >= 0) {
                selectionStart = selectionEnd = Math.min(selectionStart,selectionEnd) + text.length();
                rememberCaret(selectionEnd);
            }
            // Editor-sourced words remain transient; only ordinary new typing is learned.
            if(typed&&editingWord!=null)captureCursorContext();
            else if (typed && trackTypedWords()) wordSession.accept(wordLanguage,text,observer());
            if(!wordSession.prefix().equals(suppressedCorrection))suppressedCorrection=null;
        }
        if (shifted && !capsLock && !symbols) { shifted = false; refreshShiftState(); }
        refreshSuggestions();
    }
    private void rememberDeletion(InputConnection connection,String removed,int caret){
        if(!editorEligible()||removed==null||removed.isEmpty()||removed.length()>WordDeleteGesture.CONTEXT_UNITS||caret<0){deleteUndo=null;return;}
        try{
            CharSequence left=connection.getTextBeforeCursor(16,0),right=connection.getTextAfterCursor(16,0);
            if(left==null||right==null){deleteUndo=null;return;}
            deleteUndo=new DeleteUndo(connection,editor,removed,caret,left.toString(),right.toString());
        }catch(RuntimeException unavailable){deleteUndo=null;}
    }
    private void swipeBackspace(int direction,InputConnection connection,boolean draft){
        if(draft){
            if(direction<0){
                WordDeleteGesture.Plan plan=WordDeleteGesture.plan(translationDraft,translationDraft.length());
                if(plan!=null){int end=translationDraft.length();draftDeleted=translationDraft.substring(end-plan.totalUnits);translationDraft.delete(end-plan.totalUnits,end);draftChanged();}
            }else if(draftDeleted!=null&&translationDraft.length()+draftDeleted.length()<=1000){
                String restored=draftDeleted;draftDeleted=null;translationDraft.append(restored);draftChanged();
            }
            return;
        }
        if(connection==null||!editorEligible()||selectionStart<0||selectionStart!=selectionEnd)return;
        if(direction>0){
            DeleteUndo undo=deleteUndo;
            if(undo==null||undo.connection!=connection||undo.editor!=editor||undo.caret!=selectionEnd)return;
            try{
                CharSequence left=connection.getTextBeforeCursor(16,0),right=connection.getTextAfterCursor(16,0);
                if(left!=null&&right!=null&&undo.before.contentEquals(left)&&undo.after.contentEquals(right)){
                    deleteUndo=null;commitInput(undo.text,false,false);captureCursorContext();refreshSuggestions();
                }
            }catch(RuntimeException unavailable){deleteUndo=null;}
            return;
        }
        finishPendingCorrection();
        CharSequence before=connection.getTextBeforeCursor(WordDeleteGesture.CONTEXT_UNITS,0);
        WordDeleteGesture.Plan plan=WordDeleteGesture.plan(before,selectionEnd);
        if(plan==null)return;
        String removed=before.subSequence(before.length()-plan.totalUnits,before.length()).toString();
        int caret=selectionEnd-plan.totalUnits;
        if(connection.deleteSurroundingText(plan.totalUnits,0)){
            resetWordSession();selectionStart=selectionEnd=caret;rememberCaret(caret);
            rememberDeletion(connection,removed,caret);recordInteraction();captureCursorContext();refreshSuggestions();
        }
    }
    private void repeatDeleteWord(InputConnection connection,boolean draft) {
        wordDelete.clear();
        if(draft){
            int end=translationDraft.length();
            WordDeleteGesture.Plan plan=WordDeleteGesture.plan(translationDraft,end);
            if(plan==null){deleteTranslation();return;}
            draftDeleted=translationDraft.substring(end-plan.totalUnits);
            translationDraft.delete(end-plan.totalUnits,end);draftChanged();
            return;
        }
        if(connection==null||!editorEligible()||selectionStart<0||selectionStart!=selectionEnd||undoCorrection!=null){
            deleteSingle(false);return;
        }
        int caret=selectionEnd;
        CharSequence before=connection.getTextBeforeCursor(WordDeleteGesture.CONTEXT_UNITS,0);
        WordDeleteGesture.Plan plan=WordDeleteGesture.plan(before,caret);
        // A line break, emoji, or unobservable boundary is safer to remove one character at a time.
        if(plan==null){deleteSingle(false);return;}
        if(connection.deleteSurroundingText(plan.totalUnits,0)){
            String removed=before.subSequence(before.length()-plan.totalUnits,before.length()).toString();
            resetWordSession();selectionStart=selectionEnd=caret-plan.totalUnits;rememberCaret(selectionEnd);
            rememberDeletion(connection,removed,selectionEnd);recordInteraction();captureCursorContext();refreshSuggestions();
        }
    }
    private void delete() { wordDelete.clear();deleteSingle(false); }
    private void tapDelete() {
        wordDelete.clear();
        if(!preferences().getBoolean("doubleDeleteWord",true)){deleteSingle(false);return;}
        long now=android.os.SystemClock.uptimeMillis();
        if(translationMode){
            int caret=translationDraft.length();WordDeleteGesture.Plan plan=WordDeleteGesture.plan(translationDraft,caret);
            deleteTranslation();
            if(plan!=null)wordDelete.arm(now,caret-plan.firstUnits,plan.remaining(),true);
            return;
        }
        deleteSingle(true);
    }
    /** Only called after the second key has actually been held for HOLD_MS. */
    private boolean tryDeleteWord(long secondDown) {
        if(!preferences().getBoolean("doubleDeleteWord",true))return false;
        if(translationMode){
            int caret=translationDraft.length(),remaining=wordDelete.consume(secondDown,caret,true);
            if(remaining<0)return false;
            if(remaining>caret)return false;
            if(remaining>0){draftDeleted=translationDraft.substring(caret-remaining,caret);translationDraft.delete(caret-remaining,caret);draftChanged();}
            return true;
        }
        InputConnection connection=getCurrentInputConnection();
        if(connection==null||!editorEligible()||undoCorrection!=null||selectionStart<0||selectionStart!=selectionEnd){
            wordDelete.clear();return false;
        }
        int caret=selectionStart,remaining=wordDelete.consume(secondDown,caret,false);
        if(remaining<0)return false;
        if(remaining==0)return true;
        CharSequence before=connection.getTextBeforeCursor(WordDeleteGesture.CONTEXT_UNITS,0);
        WordDeleteGesture.Plan current=WordDeleteGesture.plan(before,caret);
        if(current!=null&&current.totalUnits==remaining&&connection.deleteSurroundingText(remaining,0)){
            String removed=before.subSequence(before.length()-remaining,before.length()).toString();
            resetWordSession();recordInteraction();selectionStart=selectionEnd=caret-remaining;rememberCaret(selectionEnd);rememberDeletion(connection,removed,selectionEnd);refreshSuggestions();return true;
        }
        return false;
    }
    private void deleteSingle(boolean armWord) {
        if(translationMode){deleteTranslation();return;}
        InputConnection connection = getCurrentInputConnection();
        if (connection == null) return;
        if(numericKeyEditor()) {
            resetWordSession(); selectionStart=selectionEnd=-1;
            recordInteraction(); sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); return;
        }
        if(undoLastCorrection()){deleteUndo=null;return;}
        deleteUndo=null;
        suppressedCorrection=null;
        recordInteraction();
        if (selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd) {
            String removed=null;
            if(editorEligible()&&Math.abs(selectionStart-selectionEnd)<=WordDeleteGesture.CONTEXT_UNITS){
                CharSequence selected=connection.getSelectedText(0);if(selected!=null)removed=selected.toString();
            }
            resetWordSession();
            if (connection.commitText("",1)) {
                selectionStart = selectionEnd = Math.min(selectionStart,selectionEnd);
                rememberDeletion(connection,removed,selectionEnd);
                rememberCaret(selectionEnd);
                refreshSuggestions();
                return;
            }
        } else if (selectionStart >= 0 && selectionEnd >= 0) {
            int caret=selectionStart;
            WordDeleteGesture.Plan plan=armWord&&editorEligible()
                    ? WordDeleteGesture.plan(connection.getTextBeforeCursor(WordDeleteGesture.CONTEXT_UNITS,0),caret):null;
            String removed=null;
            if(editorEligible()){
                CharSequence prior=connection.getTextBeforeCursor(2,0);
                if(prior!=null&&prior.length()>0)removed=prior.subSequence(prior.length()-Character.charCount(Character.codePointBefore(prior,prior.length())),prior.length()).toString();
            }
            if(connection.deleteSurroundingTextInCodePoints(1,0)){
            if(removed!=null)rememberDeletion(connection,removed,Math.max(0,caret-removed.length()));
            String prefix=wordSession.prefix();
            if(editingWord!=null){
                selectionStart=selectionEnd=Math.max(0,caret-editingWord.previousUnits);
                rememberCaret(selectionEnd);captureCursorContext();
            }else if (trackTypedWords() && !prefix.isEmpty()) {
                int units=Character.charCount(prefix.codePointBefore(prefix.length()));
                wordSession.backspace();
                selectionStart=selectionEnd=Math.max(0,selectionStart-units);
                rememberCaret(selectionEnd);
            } else {
                resetWordSession();
                if(removed!=null){selectionStart=selectionEnd=Math.max(0,caret-removed.length());rememberCaret(selectionEnd);}
                else selectionStart=selectionEnd=-1;
            }
            if(plan!=null){
                selectionStart=selectionEnd=caret-plan.firstUnits;
                rememberCaret(selectionEnd);
                wordDelete.arm(android.os.SystemClock.uptimeMillis(),selectionEnd,plan.remaining(),false);
            }
            refreshSuggestions();
            return;
            }
        }
        resetWordSession();
        connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DEL));
        connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DEL));
        refreshSuggestions();
    }
    private void refreshShiftIcon() {
        if(shiftKey==null || symbols) return;
        styleKey(shiftKey, shifted ? ACCENT : ACTION);
        shiftKey.setIcon(capsLock ? KeyButton.Icon.CAPS : shifted ? KeyButton.Icon.SHIFT_ON : KeyButton.Icon.SHIFT);
        shiftKey.setContentDescription(capsLock ? "Caps lock on" : shifted ? "Shift on" : "Shift");
    }
    private KeyButton.Icon enterIcon() {
        if(translationMode||editor==null || (editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION)!=0) return KeyButton.Icon.RETURN;
        switch (editor.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_SEARCH: return KeyButton.Icon.SEARCH;
            case EditorInfo.IME_ACTION_SEND: return KeyButton.Icon.SEND;
            case EditorInfo.IME_ACTION_DONE: return KeyButton.Icon.DONE;
            case EditorInfo.IME_ACTION_NEXT: case EditorInfo.IME_ACTION_GO: return KeyButton.Icon.NEXT;
            default: return KeyButton.Icon.RETURN;
        }
    }
    private String enterDescription() {
        if(editor!=null && editor.actionLabel!=null) return editor.actionLabel.toString();
        switch(enterIcon()) {
            case SEARCH: return "Search"; case SEND: return "Send";
            case DONE: return "Done"; case NEXT: return "Next or go";
            default: return "Enter";
        }
    }
    private void enter() {
        deleteUndo=null;
        if(translationMode){appendTranslation("\n");return;}
        InputConnection connection = getCurrentInputConnection();
        if (connection == null) return;
        finishPendingCorrection();
        if (trackWords()&&editingWord==null) wordSession.accept(predictionLanguage(),"\n",observer());
        resetWordSession();
        refreshSuggestions();
        recordInteraction();
        if (editor != null && (editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) {
            if (editor.actionLabel != null && editor.actionId != 0 &&
                    connection.performEditorAction(editor.actionId)) return;
            if (sendDefaultEditorAction(true)) return;
        }
        if (editor != null && (editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
                && (editor.inputType & (InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE)) != 0
                && connection.commitText("\n",1)) {
            selectionStart = selectionEnd = -1;
            manualCase=false;updateAutoCapitalization();
            return;
        }
        connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_ENTER));
        connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_ENTER));
    }
}
