package commanderthor.spike;

import android.app.Activity;
import android.app.Presentation;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;

/**
 * Phase 0 spikes:
 *  (a) "--ez run true" plays one headless 4-AI Commander game and logs timings.
 *  (b) A Presentation on the second display logs every touch it receives.
 * Everything goes to logcat (tag "Spike") and files/spike_log.txt.
 */
public class MainActivity extends Activity {
    private TextView log;
    private ScrollView scroll;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        log = new TextView(this);
        log.setTextSize(14);
        scroll = new ScrollView(this);
        scroll.addView(log);
        setContentView(scroll);
        say("Top display: " + getDisplay().getDisplayId());

        showBottomScreen();
        if (getIntent().getBooleanExtra("run", false)) runEngine();
    }

    private void showBottomScreen() {
        Display[] ds = getSystemService(DisplayManager.class)
                .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (ds.length == 0) { say("No presentation display found"); return; }
        Display d = ds[0];
        say("Presentation display: id " + d.getDisplayId() + " " + d.getName());
        Presentation p = new Presentation(this, d) {
            int touches;
            @Override
            protected void onCreate(Bundle s) {
                super.onCreate(s);
                TextView t = new TextView(getContext());
                t.setText("Bottom screen: tap anywhere");
                t.setTextSize(28);
                t.setGravity(Gravity.CENTER);
                t.setBackgroundColor(Color.rgb(20, 40, 70));
                t.setTextColor(Color.WHITE);
                t.setOnTouchListener((v, e) -> {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN
                            || e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                        touches++;
                        String msg = "bottom touch #" + touches + " at " + (int) e.getX() + "," + (int) e.getY()
                                + " pointers=" + e.getPointerCount();
                        t.setText(msg);
                        say(msg);
                    }
                    return true;
                });
                setContentView(t);
            }
            // The Presentation is its own window: once touched it takes key focus.
            @Override
            public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) say("bottom-window key " + KeyEvent.keyCodeToString(e.getKeyCode()));
                return super.dispatchKeyEvent(e);
            }
            @Override
            public boolean dispatchGenericMotionEvent(MotionEvent e) { logStick("bottom-window", e); return true; }
        };
        p.show();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) say("top touch at " + (int) e.getX() + "," + (int) e.getY());
        return super.onTouchEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) say("top-window key " + KeyEvent.keyCodeToString(e.getKeyCode()));
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) { logStick("top-window", e); return true; }

    private long lastStick;
    private void logStick(String where, MotionEvent e) {
        long now = System.currentTimeMillis();
        if (now - lastStick < 300) return; // throttle
        lastStick = now;
        say(where + " stick x=" + e.getAxisValue(MotionEvent.AXIS_X) + " y=" + e.getAxisValue(MotionEvent.AXIS_Y)
                + " hatX=" + e.getAxisValue(MotionEvent.AXIS_HAT_X) + " hatY=" + e.getAxisValue(MotionEvent.AXIS_HAT_Y)
                + " src=0x" + Integer.toHexString(e.getSource()));
    }

    private void runEngine() {
        String assets = getExternalFilesDir(null) + "/forge/";
        String[] decks = getIntent().hasExtra("decks")
                ? getIntent().getStringExtra("decks").split("\\|") : EngineSpike.DEFAULT_DECKS;
        long seed = getIntent().getLongExtra("seed", 42);
        say("Running 4-AI Commander game, assets " + assets);
        new Thread(null, () -> {
            try {
                EngineSpike.run(assets, true, decks, seed, 1200, this::say);
            } catch (Throwable t) {
                say("FAILED: " + Log.getStackTraceString(t));
            }
            Runtime r = Runtime.getRuntime();
            say("heap used " + (r.totalMemory() - r.freeMemory()) / 1048576 + " MB, max " + r.maxMemory() / 1048576 + " MB");
        }, "spike", 64L << 20).start();
    }

    private synchronized void say(String s) {
        Log.i("Spike", s);
        try (FileWriter w = new FileWriter(new File(getExternalFilesDir(null), "spike_log.txt"), true)) {
            w.write(s + "\n");
        } catch (Exception ignored) { }
        runOnUiThread(() -> {
            log.append(s + "\n");
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }
}
