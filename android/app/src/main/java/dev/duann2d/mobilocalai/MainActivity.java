package dev.duann2d.mobilocalai;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.text.TextUtils;
import android.view.inputmethod.InputMethodManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;
import io.noties.markwon.Markwon;
import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.MarkwonConfiguration;
import io.noties.markwon.core.MarkwonTheme;
import io.noties.markwon.ext.tables.TablePlugin;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final int BG=0xff101b25, PANEL=0xff20313e, PANEL2=0xff263c48, TEXT=0xffedf7f5, MUTED=0xffacc3c7, MINT=0xff70e1c1;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final ArrayList<PromptFormatter.Turn> history = new ArrayList<>();
    private ModelStore store;
    private ConversationStore chats;
    private long chatId;
    private int visibleStart;
    private boolean restoring;
    private NativeEngine engine;
    private ModelStore.Profile loaded;
    private Spinner models;
    private TextView status, modelState, chatModel, chatStatus;
    private ProgressBar progress;
    private Button download, load, unload, send, cancel, settingsCancel, remove;
    private ImageButton clear, chatHistory;
    private EditText input;
    private LinearLayout root, chatScreen, conversation, chatOperation;
    private ScrollView settingsScreen;
    private Markwon markdown;
    private ScrollView scroller;
    private boolean busy, destroyed;
    private String currentStatus = "Choose a model in Settings to get started.";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            store = new ModelStore(this);
            engine = new NativeEngine();
            chats = new ConversationStore(this);
            chatId = chats.activeChat();
            history.addAll(chats.turns(chatId));
        } catch (Exception | LinkageError error) {
            TextView errorView = text("Mobi Local AI could not initialize.\n" + error.getMessage(),18,TEXT,false);
            errorView.setPadding(dp(24),dp(36),dp(24),dp(24)); setContentView(errorView); return;
        }
        markdown = Markwon.builder(this)
            .usePlugin(new AbstractMarkwonPlugin() {
                @Override public void configureTheme(MarkwonTheme.Builder builder) {
                    builder.linkColor(MINT).codeTextColor(MINT).codeBackgroundColor(PANEL2)
                        .codeBlockTextColor(TEXT).codeBlockBackgroundColor(PANEL)
                        .blockQuoteColor(MINT).headingBreakColor(PANEL2);
                }
                @Override public void configureConfiguration(MarkwonConfiguration.Builder builder) {
                    // Model output is untrusted: no external link launches or image loading.
                    builder.linkResolver((view, link) -> {});
                }
            })
            .usePlugin(TablePlugin.create(builder -> builder
                .tableBorderColor(PANEL2).tableBorderWidth(dp(1)).tableCellPadding(dp(6))
                .tableHeaderRowBackgroundColor(PANEL2)
                .tableEvenRowBackgroundColor(BG).tableOddRowBackgroundColor(PANEL)))
            .build();
        root = vertical();
        root.setBackgroundColor(BG);
        root.setFocusableInTouchMode(true);
        root.setPadding(dp(12),dp(8),dp(12),dp(8));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                root.setPadding(dp(12)+bars.left,dp(4)+bars.top,dp(12)+bars.right,dp(8)+Math.max(bars.bottom,ime.bottom));
                return insets;
            });
        }
        setContentView(root);

        // Chat and settings are separate surfaces in the same Activity, so switching
        // views never unloads the model, resets conversation, or interrupts a job.
        chatScreen=vertical();
        root.addView(chatScreen,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout top=horizontal(); top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleGroup=vertical();
        TextView title=text("Mobi Local AI",18,TEXT,true); title.setSingleLine(true); title.setEllipsize(TextUtils.TruncateAt.END); titleGroup.addView(title);
        chatModel=text("",12,MINT,false); chatModel.setSingleLine(true);
        chatModel.setEllipsize(TextUtils.TruncateAt.END); titleGroup.addView(chatModel);
        top.addView(titleGroup,new LinearLayout.LayoutParams(0,-2,1));
        chatHistory=toolbarButton(android.R.drawable.ic_menu_recent_history,"Chat history",v -> openHistory());
        top.addView(chatHistory,new LinearLayout.LayoutParams(dp(48),dp(48)));
        clear=toolbarButton(android.R.drawable.ic_menu_add,"New chat",v -> newChat());
        top.addView(clear,new LinearLayout.LayoutParams(dp(48),dp(48)));
        top.addView(toolbarButton(android.R.drawable.ic_menu_preferences,"Settings",v -> showSettings()),
            new LinearLayout.LayoutParams(dp(48),dp(48)));
        chatScreen.addView(top,new LinearLayout.LayoutParams(-1,dp(52)));
        chatOperation=horizontal(); chatOperation.setGravity(Gravity.CENTER_VERTICAL);
        chatStatus=text("",12,MUTED,false); chatStatus.setMaxLines(3);
        chatStatus.setEllipsize(TextUtils.TruncateAt.END);
        chatStatus.setPadding(dp(4),dp(5),dp(4),dp(5));
        chatStatus.setOnClickListener(v -> showSettings()); chatStatus.setContentDescription("Model status; open Settings");
        chatOperation.addView(chatStatus,new LinearLayout.LayoutParams(0,-2,1));
        cancel=button("Stop",false); cancel.setOnClickListener(v -> stop());
        chatOperation.addView(cancel,new LinearLayout.LayoutParams(dp(72),dp(44)));
        chatScreen.addView(chatOperation);
        scroller=new ScrollView(this); scroller.setFillViewport(true);
        conversation=vertical(); conversation.setPadding(0,dp(8),0,dp(8));
        scroller.addView(conversation,new ScrollView.LayoutParams(-1,-2));
        chatScreen.addView(scroller,new LinearLayout.LayoutParams(-1,0,1));
        renderHistory(Math.max(0,history.size()-40),true);
        LinearLayout composer=horizontal(); composer.setGravity(Gravity.BOTTOM);
        input=new EditText(this);
        input.setTextColor(TEXT); input.setHintTextColor(MUTED); input.setHint("Ask anything offline…");
        input.setTextSize(16); input.setMaxLines(4); input.setMinLines(1);
        input.setPadding(dp(13),dp(12),dp(13),dp(12)); input.setBackground(round(PANEL,20));
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(PromptFormatter.MAX_MESSAGE)});
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        send=button("Send",true);
        LinearLayout.LayoutParams sendParams=new LinearLayout.LayoutParams(dp(70),dp(48));
        sendParams.leftMargin=dp(6); composer.addView(send,sendParams);
        chatScreen.addView(composer);

        settingsScreen=new ScrollView(this); settingsScreen.setFillViewport(true);
        root.addView(settingsScreen,new LinearLayout.LayoutParams(-1,0,1));
        settingsScreen.setVisibility(View.GONE);
        LinearLayout settings=vertical(); settingsScreen.addView(settings,new ScrollView.LayoutParams(-1,-2));
        LinearLayout settingsHeader=horizontal(); settingsHeader.setGravity(Gravity.CENTER_VERTICAL);
        settingsHeader.addView(toolbarButton(android.R.drawable.ic_menu_revert,"Back to chat",v -> showChat()),
            new LinearLayout.LayoutParams(dp(48),dp(48)));
        settingsHeader.addView(text("Settings",22,TEXT,true),new LinearLayout.LayoutParams(0,-2,1));
        settings.addView(settingsHeader,new LinearLayout.LayoutParams(-1,dp(54)));
        LinearLayout modelCard=vertical();
        modelCard.setPadding(dp(14),dp(12),dp(14),dp(12)); modelCard.setBackground(round(PANEL,16));
        modelCard.addView(text("Models",17,TEXT,true));
        models=new Spinner(this);
        ArrayAdapter<ModelStore.Profile> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,store.profiles);
        models.setAdapter(adapter);
        models.setSelection(0);
        modelCard.addView(models,new LinearLayout.LayoutParams(-1,dp(52)));
        modelState=text("",13,MUTED,false); modelCard.addView(modelState);
        download=button("Download & load",true); modelCard.addView(download,new LinearLayout.LayoutParams(-1,dp(48)));
        LinearLayout actions=horizontal();
        load=button("Load model",true); unload=button("Unload",false);
        actions.addView(load,weight()); actions.addView(unload,weight());
        modelCard.addView(actions);
        remove=button("Remove model",false);
        modelCard.addView(remove,new LinearLayout.LayoutParams(-1,dp(48)));
        status=text(currentStatus,13,MUTED,false);
        status.setPadding(0,dp(6),0,dp(6)); modelCard.addView(status);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setVisibility(View.GONE);
        modelCard.addView(progress,new LinearLayout.LayoutParams(-1,dp(8)));
        settingsCancel=button("Cancel operation",false);
        settingsCancel.setOnClickListener(v -> stop());
        modelCard.addView(settingsCancel,new LinearLayout.LayoutParams(-1,dp(48)));
        settings.addView(modelCard,new LinearLayout.LayoutParams(-1,-2));
        TextView privacy=text("On-device · ARM64 CPU\nNo API key. Models and conversations are stored privately on this device.",13,MUTED,false);
        privacy.setPadding(dp(4),dp(16),dp(4),dp(8)); settings.addView(privacy);
        Button deleteChats=button("Clear all chat history",false);
        settings.addView(deleteChats,new LinearLayout.LayoutParams(-1,dp(48)));
        deleteChats.setOnClickListener(v -> {
            if(busy)return;
            new AlertDialog.Builder(this).setTitle("Delete all conversations?")
                .setMessage("All saved messages on this device will be removed. Downloaded models will be kept.")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->{
                    if(busy)return;
                    try {chats.clearAll(); chatId=chats.createChat(); history.clear();
                        input.setText(""); renderHistory(0,true); showChat();}
                    catch(RuntimeException e){setStatus("Could not clear history: "+e.getMessage());}
                }).show();
        });

        models.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id) { refresh(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        download.setOnClickListener(v -> download());
        load.setOnClickListener(v -> load());
        unload.setOnClickListener(v -> unload());
        remove.setOnClickListener(v -> remove());
        send.setOnClickListener(v -> ask());
        refresh();
        root.requestFocus();
    }

    private ImageButton toolbarButton(int icon,String description,View.OnClickListener click) {
        ImageButton b=new ImageButton(this);
        b.setImageResource(icon); b.setColorFilter(TEXT);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(12),dp(12),dp(12),dp(12));
        b.setContentDescription(description);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x4470e1c1),null,round(PANEL,12)));
        b.setOnClickListener(click); return b;
    }
    private void showSettings() {
        input.clearFocus(); root.requestFocus();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0);
        chatScreen.setVisibility(View.GONE); settingsScreen.setVisibility(View.VISIBLE);
        refresh();
    }
    private void showChat() {
        settingsScreen.setVisibility(View.GONE); chatScreen.setVisibility(View.VISIBLE);
        root.requestFocus(); refresh();
    }
    @Override public void onBackPressed() {
        if(settingsScreen!=null && settingsScreen.getVisibility()==View.VISIBLE) showChat();
        else super.onBackPressed();
    }
    private void newChat() {
        if(busy)return;
        try {
            if(!history.isEmpty())chatId=chats.createChat();
            history.clear(); input.setText(""); renderHistory(0,true);
        }catch(RuntimeException e){setStatus("Could not create chat: "+e.getMessage());}
    }
    private void openHistory() {
        if(busy)return;
        try {
            java.util.List<ConversationStore.Chat> items=chats.listChats();
            String[] titles=new String[items.size()];
            for(int i=0;i<items.size();i++)titles[i]=(items.get(i).id==chatId?"• ":"")+items.get(i).title;
            new AlertDialog.Builder(this).setTitle("Chat history").setItems(titles,(d,index)->{
                if(busy || items.get(index).id==chatId)return;
                try {
                    long id=items.get(index).id;
                    ArrayList<PromptFormatter.Turn> turns=chats.turns(id);
                    chats.openChat(id); chatId=id; history.clear(); history.addAll(turns);
                    input.setText(""); renderHistory(Math.max(0,history.size()-40),true);
                }catch(RuntimeException e){setStatus("Could not open chat: "+e.getMessage());}
            }).setNegativeButton("Close",null).show();
        }catch(RuntimeException e){setStatus("Could not read history: "+e.getMessage());}
    }
    private void renderHistory(int start,boolean bottom) {
        restoring=true; visibleStart=start;
        int oldY=scroller.getScrollY(), oldHeight=conversation.getHeight();
        conversation.removeAllViews();
        if(start>0) {
            Button earlier=button("Show earlier messages ("+start+" turns)",false);
            earlier.setOnClickListener(v -> {if(!busy)renderHistory(Math.max(0,visibleStart-40),false);});
            conversation.addView(earlier,new LinearLayout.LayoutParams(-1,dp(44)));
        }
        if(history.isEmpty())welcome();
        for(int i=start;i<history.size();i++) {
            PromptFormatter.Turn turn=history.get(i);
            bubble("You",turn.user,true); bubble("Mobi AI",turn.assistant,false);
        }
        restoring=false;
        scroller.post(()->{
            if(bottom)scroller.fullScroll(View.FOCUS_DOWN);
            else scroller.scrollTo(0,Math.max(0,oldY+conversation.getHeight()-oldHeight));
        });
    }
    private void stop() {
        cancelled.set(true); engine.cancel(); setStatus("Cancelling…");
        refresh();
    }
    private ModelStore.Profile profile() { return (ModelStore.Profile)models.getSelectedItem(); }
    private void setStatus(String message) {
        currentStatus=message; status.setText(message); chatStatus.setText(message);
        chatOperation.setVisibility(busy || loaded==null || !message.startsWith("Ready") ? View.VISIBLE : View.GONE);
    }
    private void refresh() {
        if (models==null || profile()==null) return;
        ModelStore.Profile p=profile();
        boolean present=store.downloaded(p);
        boolean active=loaded==p;
        modelState.setText((present?"Downloaded":"Not downloaded") + " · " + p.context + " context · " + (active?"Loaded":"Not loaded"));
        download.setEnabled(!busy && !present);
        load.setEnabled(!busy && present && !active);
        unload.setEnabled(!busy && loaded!=null);
        remove.setEnabled(!busy && (present || new java.io.File(store.directory,p.filename+".part").exists() || store.file(p).exists()));
        // The settings selection does not affect the model used by chat.
        send.setEnabled(!busy && loaded!=null);
        input.setEnabled(!busy);
        input.setHint(loaded==null?"Type a message; load a model to send…":"Ask anything offline…");
        chatModel.setText(loaded==null?"No model loaded · Settings":loaded.name.replace(" Q4_K_M","") + " · " + (busy?"Working":"On device"));
        models.setEnabled(!busy); clear.setEnabled(!busy); chatHistory.setEnabled(!busy);
        cancel.setVisibility(busy?View.VISIBLE:View.GONE); cancel.setEnabled(busy && !cancelled.get());
        settingsCancel.setVisibility(busy?View.VISIBLE:View.GONE); settingsCancel.setEnabled(busy && !cancelled.get());
        setStatus(currentStatus);
    }
    private void begin(String message) {
        busy=true; cancelled.set(false); engine.resetCancel();
        setStatus(message); progress.setProgress(0); progress.setIndeterminate(true); progress.setVisibility(View.VISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
    }
    private void finish(String message) {
        if (destroyed) return;
        busy=false; setStatus(message); progress.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); refresh();
    }
    private void progress(String message,int percent) {
        runOnUiThread(() -> { if (!destroyed && busy && !cancelled.get()) {
            setStatus(message + " · " + percent + "%"); progress.setIndeterminate(false); progress.setProgress(percent);
        }});
    }
    private void fail(Throwable e) {
        final String message=cancelled.get()?"Cancelled":(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());
        runOnUiThread(() -> finish(message));
    }
    private void download() {
        ModelStore.Profile p=profile();
        new AlertDialog.Builder(this).setTitle("Download " + p.name)
            .setMessage("Approximately " + p.sizeGB + " GB. Use Wi-Fi. Model checksum is verified; all chat inference stays on your phone.")
            .setNegativeButton("Cancel",null).setPositiveButton("Download & load",(d,w)->{
                begin("Preparing model download…");
                worker.execute(()-> {
                    try {
                        store.download(p,cancelled,this::progress);
                        runOnUiThread(()->{
                            if(destroyed)return;
                            if(cancelled.get()) { finish("Download complete. Load manually when ready."); return; }
                            finish("Model downloaded and checksum verified.");
                            load();
                        });
                    }
                    catch (Exception e) { fail(e); }
                });
            }).show();
    }
    private String gate(ModelStore.Profile p, boolean generation) {
        ActivityManager manager=(ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory=new ActivityManager.MemoryInfo(); manager.getMemoryInfo(memory);
        long available=memory.availMem/(1024*1024);
        int floor=generation?768:p.minMiB;
        if (memory.lowMemory || available<floor) return "Available RAM " + available + " MiB; recommend " + floor + " MiB. Close other apps or choose Fast.";
        Intent battery=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery!=null) {
            int temp=battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int level=battery.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);
            int scale=battery.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
            if (temp>=450) return "Battery is warm. Cool your phone before continuing.";
            if (level>=0&&scale>0&&(level*100/scale)<15&&battery.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)==0)
                return "Battery below 15%. Recharge before inference.";
        }
        return null;
    }
    private void load() {
        ModelStore.Profile p=profile();
        // Unload previous model first so its weights do not distort the RAM gate.
        begin("Preparing model…"); loaded=null;
        worker.execute(()->{
            try {
                engine.unload();
                String blocked=gate(p,false); if (blocked!=null) throw new IllegalStateException(blocked);
                store.verify(store.file(p),p,cancelled,this::progress);
                if (cancelled.get()) throw new IllegalStateException("Cancelled");
                runOnUiThread(()->{if(!destroyed){setStatus("Loading model…"); progress.setIndeterminate(true);}});
                engine.load(store.file(p).getAbsolutePath(),p.context);
                if (cancelled.get()) { engine.unload(); throw new IllegalStateException("Cancelled"); }
                runOnUiThread(()->{if(!destroyed) {
                    loaded=p; if(history.isEmpty())renderHistory(0,true);
                    finish("Ready. Chat offline with "+p.name+"."); showChat();
                }});
            } catch (Exception | LinkageError e) { fail(e); }
        });
    }
    private void unload() {
        begin("Unloading model…"); loaded=null;
        worker.execute(()->{try {engine.unload(); runOnUiThread(()->finish("Model unloaded."));}catch(Exception e){fail(e);}});
    }
    private void remove() {
        ModelStore.Profile p=profile();
        new AlertDialog.Builder(this).setTitle("Remove downloaded model?")
            .setMessage(p.name + " and any partial download will be deleted. You can download it again.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->{
                begin("Removing model…"); boolean wasLoaded=loaded==p;
                if(wasLoaded)loaded=null;
                worker.execute(()->{try {
                    if(wasLoaded)engine.unload();
                    store.remove(p); runOnUiThread(()->finish("Model removed."));
                }catch(Exception e){fail(e);}});
            }).show();
    }
    private void ask() {
        if (loaded==null || busy) return;
        String question=input.getText().toString().trim();
        if (question.isEmpty()) return;
        String blocked=gate(loaded,true); if (blocked!=null) {setStatus(blocked);return;}
        final int context=loaded.context;
        final ArrayList<PromptFormatter.Turn> snapshot=new ArrayList<>(history);
        input.setText(""); bubble("You",question,true); begin("Generating on device…");
        worker.execute(()->{
            try {
                long start=System.nanoTime();
                String prompt=PromptFormatter.format(snapshot,question,context,PromptFormatter.MAX_RESPONSE,engine::countTokens);
                String answer=engine.generate(prompt,PromptFormatter.MAX_RESPONSE,4);
                double seconds=(System.nanoTime()-start)/1e9;
                if (answer.trim().isEmpty()) throw new IllegalStateException("Model returned no visible text; try a shorter prompt.");
                runOnUiThread(()->{
                    if(!destroyed && !cancelled.get()) {
                        PromptFormatter.Turn turn=new PromptFormatter.Turn(question,answer);
                        String saveError=null;
                        try {chats.append(chatId,turn,history.isEmpty());}
                        catch(RuntimeException e){saveError="Could not save this message: "+e.getMessage();}
                        history.add(turn);
                        bubble("Mobi AI",answer,false);
                        finish(saveError!=null?saveError:String.format(java.util.Locale.ROOT,"Ready · %.1f s · response capped at %d tokens",seconds,PromptFormatter.MAX_RESPONSE));
                    } else if(!destroyed) {input.setText(question); renderHistory(visibleStart,true); finish("Cancelled");}
                });
            }catch(Exception | LinkageError e){
                runOnUiThread(()->{if(!destroyed){input.setText(question);renderHistory(visibleStart,true);}});
                fail(e);
            }
        });
    }
    private void welcome() {
        if(loaded==null) bubble("Mobi AI","Open **Settings** to download and load a model. Your messages stay on this phone.",false);
        else bubble("Mobi AI","Ready to chat. Ask me anything.",false);
    }
    private void bubble(String who,String message,boolean user) {
        LinearLayout box=vertical();
        box.setPadding(dp(12),dp(9),dp(12),dp(10));
        box.setBackground(round(user?PANEL2:BG,16));
        LinearLayout messageHeader=horizontal(); messageHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView label=text(who,12,user?MINT:MUTED,true);
        messageHeader.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        if(!user) {
            TextView copy=text("Copy",12,MINT,true);
            copy.setGravity(Gravity.CENTER); copy.setContentDescription("Copy response as Markdown");
            copy.setOnClickListener(v -> {
                ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Mobi AI",message));
                Toast.makeText(this,"Copied",Toast.LENGTH_SHORT).show();
            });
            messageHeader.addView(copy,new LinearLayout.LayoutParams(dp(52),dp(44)));
        }
        box.addView(messageHeader);
        TextView body=text("",16,TEXT,false);
        body.setLineSpacing(dp(3),1.05f);
        body.setPadding(0,dp(3),0,0); box.addView(body);
        if(user) body.setText(message);
        else {
            // Native Android spans; no WebView, HTML execution, or remote images.
            try { markdown.setMarkdown(body,message); }
            catch(RuntimeException malformed) { body.setText(message); }
        }
        body.setTextIsSelectable(true);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(user?dp(40):0,0,0,dp(12));
        conversation.addView(box,lp); if(!restoring)scroller.post(()->scroller.fullScroll(View.FOCUS_DOWN));
    }
    private LinearLayout vertical(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout horizontal(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);return l;}
    private LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,dp(42),1);}
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private Button button(String label,boolean primary){Button b=new Button(this);b.setText(label);b.setTextSize(12);b.setAllCaps(false);b.setTextColor(primary?BG:TEXT);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary?MINT:0xff38505d));return b;}
    @Override protected void onDestroy(){
        destroyed=true; cancelled.set(true);
        if(engine!=null){engine.cancel();worker.execute(()->engine.close());}
        worker.shutdown(); if(chats!=null)chats.close(); super.onDestroy();
    }
}
