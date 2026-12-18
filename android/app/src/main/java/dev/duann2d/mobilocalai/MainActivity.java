package dev.duann2d.mobilocalai;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.Context;
import android.graphics.Color;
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
    private NativeEngine engine;
    private ModelStore.Profile loaded;
    private Spinner models;
    private TextView status, modelState;
    private ProgressBar progress;
    private Button download, load, unload, send, cancel, clear, remove;
    private EditText input;
    private LinearLayout conversation;
    private ScrollView scroller;
    private boolean busy, destroyed;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            store = new ModelStore(this);
            engine = new NativeEngine();
        } catch (Exception | LinkageError error) {
            TextView errorView = text("Mobi Local AI could not initialize.\n" + error.getMessage(),18,TEXT,false);
            errorView.setPadding(dp(24),dp(36),dp(24),dp(24)); setContentView(errorView); return;
        }
        LinearLayout root = vertical();
        root.setBackgroundColor(BG);
        root.setPadding(dp(16),dp(16),dp(16),dp(12));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                root.setPadding(dp(16)+bars.left,dp(12)+bars.top,dp(16)+bars.right,dp(8)+Math.max(bars.bottom,ime.bottom));
                return insets;
            });
        }
        setContentView(root);
        LinearLayout top = horizontal();
        TextView heading=text("Mobi Local AI",25,TEXT,true);
        top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        TextView chip=text("ON DEVICE",12,MINT,true); chip.setGravity(Gravity.CENTER);
        top.addView(chip);
        root.addView(top);
        TextView subtitle = text("Private chat · ARM64 CPU · No API key",13,MUTED,false);
        subtitle.setPadding(0,dp(2),0,dp(12)); root.addView(subtitle);
        LinearLayout modelCard=vertical();
        modelCard.setPadding(dp(12),dp(10),dp(12),dp(10)); modelCard.setBackground(round(PANEL,16));
        modelCard.addView(text("MODEL",11,MINT,true));
        models=new Spinner(this);
        ArrayAdapter<ModelStore.Profile> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,store.profiles);
        models.setAdapter(adapter);
        models.setSelection(1);
        modelCard.addView(models,new LinearLayout.LayoutParams(-1,dp(48)));
        modelState=text("",13,MUTED,false); modelCard.addView(modelState);
        LinearLayout actions=horizontal();
        download=button("Download",false); load=button("Load",true); unload=button("Unload",false);
        actions.addView(download,weight()); actions.addView(load,weight()); actions.addView(unload,weight());
        modelCard.addView(actions);
        LinearLayout second=horizontal();
        remove=button("Remove model",false); clear=button("New chat",false);
        second.addView(remove,weight()); second.addView(clear,weight()); modelCard.addView(second);
        status=text("Select a model and download once to chat offline.",13,MUTED,false);
        status.setPadding(0,dp(5),0,dp(4)); modelCard.addView(status);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setVisibility(View.GONE);
        modelCard.addView(progress,new LinearLayout.LayoutParams(-1,dp(8)));
        root.addView(modelCard,new LinearLayout.LayoutParams(-1,-2));
        scroller=new ScrollView(this); scroller.setFillViewport(true);
        conversation=vertical(); conversation.setPadding(0,dp(12),0,dp(10));
        scroller.addView(conversation,new ScrollView.LayoutParams(-1,-2));
        root.addView(scroller,new LinearLayout.LayoutParams(-1,0,1));
        welcome();
        LinearLayout composer=horizontal(); composer.setGravity(Gravity.BOTTOM);
        input=new EditText(this);
        input.setTextColor(TEXT); input.setHintTextColor(MUTED); input.setHint("Ask anything offline…");
        input.setTextSize(16); input.setMaxLines(4); input.setMinLines(1);
        input.setPadding(dp(12),dp(12),dp(12),dp(12)); input.setBackground(round(PANEL,16));
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(PromptFormatter.MAX_MESSAGE)});
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        send=button("Send",true); composer.addView(send,new LinearLayout.LayoutParams(dp(75),dp(50)));
        root.addView(composer);
        cancel=button("Cancel operation",false); cancel.setVisibility(View.GONE);
        root.addView(cancel,new LinearLayout.LayoutParams(-1,dp(48)));
        models.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id) { refresh(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        download.setOnClickListener(v -> download());
        load.setOnClickListener(v -> load());
        unload.setOnClickListener(v -> unload());
        clear.setOnClickListener(v -> { history.clear(); conversation.removeAllViews(); welcome(); });
        remove.setOnClickListener(v -> remove());
        send.setOnClickListener(v -> ask());
        cancel.setOnClickListener(v -> {
            cancelled.set(true); engine.cancel(); status.setText("Cancelling…"); cancel.setEnabled(false);
        });
        refresh();
    }

    private ModelStore.Profile profile() { return (ModelStore.Profile)models.getSelectedItem(); }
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
        send.setEnabled(!busy && active);
        input.setEnabled(!busy && active);
        models.setEnabled(!busy); clear.setEnabled(!busy);
        cancel.setVisibility(busy?View.VISIBLE:View.GONE); cancel.setEnabled(busy);
    }
    private void begin(String message) {
        busy=true; cancelled.set(false); engine.resetCancel();
        status.setText(message); progress.setProgress(0); progress.setIndeterminate(true); progress.setVisibility(View.VISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
    }
    private void finish(String message) {
        if (destroyed) return;
        busy=false; status.setText(message); progress.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); refresh();
    }
    private void progress(String message,int percent) {
        runOnUiThread(() -> { if (!destroyed && busy && !cancelled.get()) {
            status.setText(message); progress.setIndeterminate(false); progress.setProgress(percent);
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
            .setNegativeButton("Cancel",null).setPositiveButton("Download",(d,w)->{
                begin("Preparing model download…");
                worker.execute(()-> {
                    try { store.download(p,cancelled,this::progress); runOnUiThread(()->finish("Model downloaded and checksum verified.")); }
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
                runOnUiThread(()->{if(!destroyed){status.setText("Loading model…"); progress.setIndeterminate(true);}});
                engine.load(store.file(p).getAbsolutePath(),p.context);
                if (cancelled.get()) { engine.unload(); throw new IllegalStateException("Cancelled"); }
                runOnUiThread(()->{if(!destroyed) {
                    loaded=p; history.clear(); conversation.removeAllViews(); welcome();
                    finish("Ready. Chat offline with "+p.name+".");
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
        if (loaded==null || loaded!=profile() || busy) return;
        String question=input.getText().toString().trim();
        if (question.isEmpty()) return;
        String blocked=gate(loaded,true); if (blocked!=null) {status.setText(blocked);return;}
        final String prompt;
        try {prompt=PromptFormatter.format(history,question);}catch(IllegalArgumentException e){status.setText(e.getMessage());return;}
        input.setText(""); bubble("You",question,true); begin("Generating on device…");
        worker.execute(()->{
            try {
                long start=System.nanoTime();
                String answer=engine.generate(prompt,256,4);
                double seconds=(System.nanoTime()-start)/1e9;
                if (answer.trim().isEmpty()) throw new IllegalStateException("Model returned no visible text; try a shorter prompt.");
                runOnUiThread(()->{
                    if(!destroyed && !cancelled.get()) {
                        history.add(new PromptFormatter.Turn(question,answer));
                        if(history.size()>8)history.remove(0);
                        bubble("Mobi AI",answer,false);
                        finish(String.format(java.util.Locale.ROOT,"Ready · %.1f s · response capped at 256 tokens",seconds));
                    } else if(!destroyed) finish("Cancelled");
                });
            }catch(Exception | LinkageError e){fail(e);}
        });
    }
    private void welcome() { bubble("Mobi AI","Download and load a model above. Your prompts stay on this phone; chats are kept only while this app session is open.",false); }
    private void bubble(String who,String message,boolean user) {
        LinearLayout box=vertical();
        box.setPadding(dp(13),dp(10),dp(13),dp(10)); box.setBackground(round(user?PANEL2:PANEL,14));
        TextView label=text(who,12,user?MINT:MUTED,true); box.addView(label);
        TextView body=text(message,16,TEXT,false); body.setTextIsSelectable(true);
        body.setPadding(0,dp(5),0,0); box.addView(body);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(user?dp(28):0,0,user?0:dp(20),dp(10));
        conversation.addView(box,lp); scroller.post(()->scroller.fullScroll(View.FOCUS_DOWN));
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
        worker.shutdown(); super.onDestroy();
    }
}
