package com.phone.doctor.fm;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Lets the agent see screens the USER opens, not only screens the agent opens.
 * 1. Live mode: a small bar floats over every app. A question asked from it is sent with the screen under it and the
 *    screens passed on the way, and the answer appears in the bar, without going back to the chat.
 * 2. Watch: the agent asks the user to open something, follows the screens, and the user presses "done".
 * Screens are kept in memory only, and leave the phone only with a question. Password fields are never read.
 */
final class Live {
    static final class Frame {
        String time, text;
        String b64;
    }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int KEEP = 6;
    private static final long IDLE_OFF = 30 * 60000L;

    static volatile boolean on;                    // live mode
    private static volatile boolean watching, watchDone;
    private static String watchText = "";
    private static final ArrayList<Frame> frames = new ArrayList<Frame>();
    private static volatile boolean grabbing;
    private static long lastUse, burstStart;

    // the floating window (main thread only)
    private static ScreenService svc;
    private static LinearLayout root, panel, inputRow, opts;
    private static TextView answer, state, askBtn, checkBtn, doneBtn, liveLabel;
    private static View openBtn;
    private static ScrollView scroll;
    private static EditText input;
    private static WindowManager.LayoutParams lp;
    private static boolean ownFront;

    static boolean active() { return on || watching; }

    // ------------------------------------------------------------ live mode

    static void start(ScreenService s) {
        on = true;
        lastUse = System.currentTimeMillis();
        synchronized (frames) { frames.clear(); }
        s.liveEvents(true);
        show(s);
        H.postDelayed(IDLE, 60000);
    }

    static void stop() {
        on = false;
        if (watching) watchDone = true;
        H.removeCallbacks(IDLE);
        H.removeCallbacks(GRAB);
        synchronized (frames) { frames.clear(); }
        ScreenService s = svc;
        hide();
        if (s != null) s.liveEvents(false);
    }

    private static final Runnable IDLE = new Runnable() {
        public void run() {
            if (!on) return;
            if (!Core.running && System.currentTimeMillis() - lastUse > IDLE_OFF) { stop(); return; }
            H.postDelayed(this, 60000);
        }
    };

    /** The accessibility service went away: the window went with it. */
    static void onServiceGone() {
        H.post(new Runnable() { public void run() { if (active()) stop(); } });
    }

    /** Our own chat is in front: the bar is not needed there. */
    static void ownFront(boolean front) {
        ownFront = front;
        if (root != null) root.setVisibility(front ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------ following the screens

    static void onEvent(AccessibilityEvent e) {
        if (!active() || Core.app == null) return;
        CharSequence p = e.getPackageName();
        if (p != null && p.toString().equals(Core.app.getPackageName())) return;
        long now = System.currentTimeMillis();
        if (burstStart == 0) burstStart = now;
        H.removeCallbacks(GRAB);
        H.postDelayed(GRAB, now - burstStart > 2500 ? 0 : 800);   // wait until the screen settles, but not forever
    }

    private static final Runnable GRAB = new Runnable() {
        public void run() {
            burstStart = 0;
            if (!active() || grabbing || ownFront) return;
            grabbing = true;
            new Thread(new Runnable() {
                public void run() {
                    try { capture(watching); } finally { grabbing = false; }
                }
            }, "pd-live").start();
        }
    };

    /** Adds the current screen to the list, unless nothing changed since the last one. */
    private static void capture(boolean image) {
        ScreenService s = ScreenService.inst;
        if (s == null) return;
        String t = s.dump();
        if (t.startsWith(ScreenService.OWN) || t.startsWith(ScreenService.NONE)) return;
        synchronized (frames) {
            if (!frames.isEmpty() && frames.get(frames.size() - 1).text.equals(t)) return;
        }
        Frame f = new Frame();
        f.time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        f.text = t;
        if (image) try { f.b64 = Agent.jpeg(shot(s, false), 900, 60); } catch (Exception ignored) { }
        synchronized (frames) {
            if (!active()) return;
            frames.add(f);
            while (frames.size() > KEEP) frames.remove(0);
        }
    }

    /** One picture of the screen by whatever way this phone allows. clean = without our bar in it. */
    static Bitmap shot(ScreenService s, boolean clean) throws Exception {
        if (clean) { bar(View.INVISIBLE); Thread.sleep(180); }
        try {
            if (s != null && Build.VERSION.SDK_INT >= 30) return s.shot();
            if (Build.VERSION.SDK_INT >= 21 && Projection.ready()) return Projection.shot(Core.app);
            if (Core.prefs().getBoolean("root", false)) {
                String f = Core.app.getCacheDir() + "/shot.png";
                Shell.run("screencap -p '" + f + "' && chmod 666 '" + f + "'", true, 20);
                Bitmap b = BitmapFactory.decodeFile(f);
                if (b != null) return b;
            }
            throw new Exception("אין דרך לצלם את המסך במכשיר הזה");
        } finally {
            if (clean) bar(View.VISIBLE);
        }
    }

    private static void bar(final int vis) {
        H.post(new Runnable() { public void run() { if (root != null && !ownFront) root.setVisibility(vis); } });
    }

    // ------------------------------------------------------------ asking from the bar

    private static void ask(final String text) {
        if (Core.running) { toast("הסוכן עדיין עובד"); return; }
        if (Core.prefs().getString("key", "").isEmpty() && !Providers.anyKey()) { toast("חסר מפתח Gemini בהגדרות"); return; }
        lastUse = System.currentTimeMillis();
        typing(false);
        openPanel("מסתכל על המסך…");
        new Thread(new Runnable() {
            public void run() {
                ScreenService s = ScreenService.inst;
                String now = s == null ? "" : s.dump(), b64 = null;
                try { b64 = Agent.jpeg(shot(s, true), 1280, 75); } catch (Exception ignored) { }
                StringBuilder sb = new StringBuilder("[LIVE MODE] The user wrote this from the floating bar, over the app they are looking at. "
                    + "The screen under the bar" + (b64 != null ? " is attached as an image and" : "") + " as text:\n").append(now);
                synchronized (frames) {
                    int n = 0;
                    for (Frame f : frames) {
                        if (f.text.equals(now)) continue;
                        if (n++ == 0) sb.append("\n\nScreens the user passed on the way, oldest first:\n");
                        sb.append("--- ").append(f.time).append('\n').append(f.text.length() > 1800 ? f.text.substring(0, 1800) + "…" : f.text).append('\n');
                    }
                }
                final String img = b64, txt = sb.toString();
                H.post(new Runnable() {
                    public void run() {
                        if (Core.running) return;
                        Core.setAssist(img, txt);
                        Core.send(text);
                    }
                });
            }
        }, "pd-live-ask").start();
    }

    /** From Core: progress, answers and errors of the current run. */
    static void onStatus(String s) {
        if (!on || root == null || !Core.running || s == null || s.isEmpty()) return;
        state.setText(s);
        state.setVisibility(View.VISIBLE);
    }

    static void onAnswer(String t, boolean err) {
        if (!on || root == null) return;
        lastUse = System.currentTimeMillis();
        List<String> o = err ? new ArrayList<String>() : MainActivity.trailingOptions(t);
        String body = t;
        if (!o.isEmpty()) {
            int cut = t.lastIndexOf("\n[" + o.get(0));
            if (cut > 0) body = t.substring(0, cut).trim();
            else if (t.trim().startsWith("[")) body = "";
        } else if (!err && MainActivity.yesNoQuestion(t)) { o.add("כן"); o.add("לא"); }
        openPanel("");
        answer.setText(Md.render(body, 0xFF282A2C));
        scroll.scrollTo(0, 0);
        opts.removeAllViews();
        for (final String x : o) opts.addView(btn(x, new Runnable() { public void run() { ask(x); } }), gap());
        openBtn.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------ watch (a tool of the agent)

    /** Follows the screens the user opens until "done", the time limit, or stop. Runs on the agent thread. */
    static List<Frame> watch(final ScreenService s, String what, int seconds, Agent a) throws InterruptedException {
        synchronized (frames) { frames.clear(); }
        watchText = what;
        watchDone = false;
        watching = true;
        H.post(new Runnable() { public void run() { s.liveEvents(true); show(s); } });
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (!watchDone && !a.stop && System.currentTimeMillis() < end && ScreenService.inst != null) Thread.sleep(200);
        if (!a.stop && ScreenService.inst != null && !ownFront) {   // the screen on which "done" was pressed is the important one
            String now = s.dump();
            Frame f = new Frame();
            f.time = "last";
            f.text = now;
            try { f.b64 = Agent.jpeg(shot(s, true), 1280, 75); } catch (Exception ignored) { }
            if (!now.startsWith(ScreenService.OWN)) synchronized (frames) {
                if (!frames.isEmpty() && frames.get(frames.size() - 1).text.equals(now)) frames.remove(frames.size() - 1);
                frames.add(f);
            }
        }
        List<Frame> out;
        synchronized (frames) { out = new ArrayList<Frame>(frames); if (!on) frames.clear(); }
        watching = false;
        H.post(new Runnable() {
            public void run() {
                if (on) refresh();
                else { hide(); s.liveEvents(false); }
            }
        });
        return out;
    }

    // ------------------------------------------------------------ the window

    private static int dp(int v) { return (int) (v * svc.getResources().getDisplayMetrics().density + .5f); }

    private static GradientDrawable bg(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private static TextView text(String s, int sp, int color) {
        TextView t = new TextView(svc);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        return t;
    }

    private static TextView btn(String s, final Runnable r) {
        TextView t = text(s, 14, 0xFFE3E3E3);
        t.setBackground(bg(0xFF3A3C3F, 18));
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return t;
    }

    private static LinearLayout.LayoutParams gap() {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(6);
        return l;
    }

    private static void show(ScreenService s) {
        if (root != null) { refresh(); return; }
        svc = s;
        DisplayMetrics dm = s.getResources().getDisplayMetrics();
        root = new LinearLayout(s);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackground(bg(0xFF1E1F20, 22));
        root.setPadding(dp(8), dp(6), dp(8), dp(6));

        panel = new LinearLayout(s);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(6), dp(8), dp(8));
        scroll = new ScrollView(s) {
            @Override
            protected void onMeasure(int w, int h) {
                int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.42f);
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST));
            }
        };
        LinearLayout in = new LinearLayout(s);
        in.setOrientation(LinearLayout.VERTICAL);
        answer = text("", 14, 0xFFE3E3E3);
        opts = new LinearLayout(s);
        opts.setOrientation(LinearLayout.VERTICAL);
        in.addView(answer);
        in.addView(opts);
        scroll.addView(in);
        panel.addView(scroll);
        openBtn = btn("פתח בצ'אט", new Runnable() { public void run() { Core.bringFront(); } });
        panel.addView(openBtn, gap());
        root.addView(panel);

        inputRow = new LinearLayout(s);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(s);
        input.setHint("מה לבדוק במסך הזה?");
        input.setTextColor(0xFFE3E3E3);
        input.setHintTextColor(0xFF9AA0A6);
        input.setTextSize(15);
        input.setBackground(null);
        input.setMaxLines(3);
        input.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
                sendTyped();
                return true;
            }
        });
        inputRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        inputRow.addView(btn("שלח", new Runnable() { public void run() { sendTyped(); } }));
        root.addView(inputRow);

        state = text("", 13, 0xFF9AA0A6);
        state.setPadding(dp(8), dp(4), dp(8), dp(4));
        state.setMaxLines(3);
        root.addView(state);

        LinearLayout bar = new LinearLayout(s);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        liveLabel = text("\u25CF לייב", 13, 0xFFF28B82);
        liveLabel.setPadding(dp(8), dp(10), dp(10), dp(10));
        liveLabel.setContentDescription("גרור כדי להזיז");
        bar.addView(liveLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        drag(liveLabel);
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(-2, -2);
        g.setMarginEnd(dp(6));
        doneBtn = btn("סיימתי, תבדוק", new Runnable() { public void run() { watchDone = true; } });
        doneBtn.setBackground(bg(0xFFD96570, 18));
        checkBtn = btn("בדוק מסך", new Runnable() { public void run() { ask("תסתכל על המסך שפתוח עכשיו, תגיד מה אתה רואה ואם יש בו בעיה"); } });
        askBtn = btn("שאל", new Runnable() { public void run() { typing(inputRow.getVisibility() != View.VISIBLE); } });
        bar.addView(doneBtn, g);
        bar.addView(checkBtn, g);
        bar.addView(askBtn, g);
        TextView x = btn("\u2715", new Runnable() {
            public void run() {
                if (panel.getVisibility() == View.VISIBLE && on) { panel.setVisibility(View.GONE); return; }   // first closes the answer, then live mode
                if (watching) { watchDone = true; if (!on) return; }
                stop();
            }
        });
        x.setContentDescription("סגור");
        bar.addView(x);
        root.addView(bar);

        lp = new WindowManager.LayoutParams(Math.min(dm.widthPixels - dp(16), dp(380)), -2,
            Build.VERSION.SDK_INT >= 22 ? 2032 : 2003,   // TYPE_ACCESSIBILITY_OVERLAY (no extra permission) / TYPE_SYSTEM_ALERT
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(64);
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        panel.setVisibility(View.GONE);
        inputRow.setVisibility(View.GONE);
        try {
            ((WindowManager) s.getSystemService(Context.WINDOW_SERVICE)).addView(root, lp);
        } catch (Exception e) {
            root = null;
            toast("המכשיר לא מאפשר להציג את סרגל הלייב");
            if (on) on = false;
            return;
        }
        refresh();
    }

    private static void refresh() {
        if (root == null) return;
        doneBtn.setVisibility(watching ? View.VISIBLE : View.GONE);
        checkBtn.setVisibility(watching ? View.GONE : View.VISIBLE);
        askBtn.setVisibility(watching ? View.GONE : View.VISIBLE);
        liveLabel.setText(watching ? "\u25CF צופה" : "\u25CF לייב");
        state.setText(watching ? watchText : "");
        state.setVisibility(watching ? View.VISIBLE : View.GONE);
        if (watching) { panel.setVisibility(View.GONE); typing(false); }
        root.setVisibility(ownFront ? View.GONE : View.VISIBLE);
    }

    private static void hide() {
        if (root == null) return;
        try { ((WindowManager) svc.getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(root); } catch (Exception ignored) { }
        root = null;
    }

    private static void openPanel(String status) {
        if (root == null) return;
        boolean wait = !status.isEmpty();
        panel.setVisibility(wait ? View.GONE : View.VISIBLE);
        openBtn.setVisibility(wait ? View.GONE : View.VISIBLE);
        state.setText(status);
        state.setVisibility(wait ? View.VISIBLE : View.GONE);
    }

    private static void sendTyped() {
        String t = input.getText().toString().trim();
        if (t.isEmpty()) return;
        input.setText("");
        ask(t);
    }

    /** The bar takes keyboard focus only while the user types in it, so the app underneath keeps working. */
    private static void typing(boolean open) {
        if (root == null) return;
        InputMethodManager im = (InputMethodManager) svc.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (!open) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
        inputRow.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE; else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        try { ((WindowManager) svc.getSystemService(Context.WINDOW_SERVICE)).updateViewLayout(root, lp); } catch (Exception ignored) { }
        if (open) {
            input.requestFocus();
            input.postDelayed(new Runnable() {
                public void run() {
                    if (root != null) ((InputMethodManager) svc.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(input, 0);
                }
            }, 200);
        }
    }

    private static void drag(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            float y0;
            int from;
            public boolean onTouch(View x, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { y0 = e.getRawY(); from = lp.y; return true; }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    int max = svc.getResources().getDisplayMetrics().heightPixels - root.getHeight();
                    lp.y = Math.max(0, Math.min(Math.max(0, max), from + (int) (y0 - e.getRawY())));
                    try { ((WindowManager) svc.getSystemService(Context.WINDOW_SERVICE)).updateViewLayout(root, lp); } catch (Exception ignored) { }
                    return true;
                }
                return true;
            }
        });
    }

    private static void toast(String s) { Toast.makeText(Core.app, s, Toast.LENGTH_LONG).show(); }
}
