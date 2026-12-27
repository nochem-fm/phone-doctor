package com.phone.doctor.fm;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Settings > internet through another device. Opened from the settings screen only (no launcher icon). Relay originally written by שלמה רביב. */
public class BtActivity extends Activity {
    private static final int M = -1, W = -2;
    private int BG, SURF, SURF2, TXT, DIM, ACC, GOOD, ERR;
    private boolean light, updating;
    private SharedPreferences prefs;
    private TextView modeVal, kindVal, devTitle, devVal, testTv, linkTv, gwStatus, bgTv;
    private Switch gwSwitch;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        public void run() { refresh(); h.postDelayed(this, 1000); }
    };

    @Override
    protected void onCreate(Bundle b) {
        Core.init(this);
        prefs = Core.prefs();
        palette();
        super.onCreate(b);
        getWindow().setBackgroundDrawable(new ColorDrawable(BG));
        if (Build.VERSION.SDK_INT >= 21) { getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG); }
        if (Build.VERSION.SDK_INT >= 23 && light)
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        View v = build();
        v.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        setContentView(v);
        refresh();
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private View build() {
        LinearLayout col = vert();
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(12), dp(12), dp(8));
        Glyph back = new Glyph(this, Glyph.BACK, TXT, dp(48));
        back.setContentDescription("חזרה");
        click(back, new Runnable() { public void run() { finish(); } });
        bar.addView(back);
        bar.addView(tv("אינטרנט דרך מכשיר אחר", 20, TXT), new LinearLayout.LayoutParams(0, W, 1f));
        col.addView(bar);
        ScrollView sv = new ScrollView(this);
        LinearLayout list = vert();
        list.setPadding(dp(16), dp(8), dp(16), dp(24));
        sv.addView(list);
        col.addView(sv, new LinearLayout.LayoutParams(M, 0, 1f));

        LinearLayout c = card(list, "המכשיר הזה בלי אינטרנט");
        c.addView(note("Phone Doctor יכול להשתמש באינטרנט של טלפון או מחשב מזווג. השיחות נשארות במכשיר הזה, והמכשיר השני רק מעביר את הבקשות."));
        c.addView(row(tv("מתי להשתמש", 15, TXT), modeVal = tv("", 13, DIM), new Runnable() { public void run() { pickMode(); } }));
        c.addView(row(tv("סוג החיבור", 15, TXT), kindVal = tv("", 13, DIM), new Runnable() { public void run() { pickKind(); } }));
        c.addView(row(devTitle = tv("", 15, TXT), devVal = tv("", 13, DIM), new Runnable() { public void run() { if (BtClient.isTcp(prefs)) editPc(); else pickDevice(); } }));
        c.addView(pill("בדוק חיבור", new Runnable() { public void run() { test(); } }), below());
        c.addView(testTv = note(""));
        c.addView(pill("יומן בקשות אחרונות", new Runnable() { public void run() { showLog(); } }), below());
        c.addView(linkTv = note(""));

        c = card(list, "המכשיר הזה כשער (יש בו אינטרנט)");
        gwSwitch = new Switch(this);
        gwSwitch.setText("העבר אינטרנט למכשיר מזווג");
        gwSwitch.setTextColor(TXT);
        gwSwitch.setTextSize(15);
        gwSwitch.setPadding(0, dp(8), 0, dp(8));
        gwSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean on) {
                if (updating) return;
                if (on) startGateway(); else stopService(new Intent(BtActivity.this, BtGatewayService.class));
            }
        });
        c.addView(gwSwitch);
        c.addView(gwStatus = note(""));
        c.addView(bgTv = note(""));
        click(bgTv, new Runnable() { public void run() { allowBackground(); } });
        c.addView(note("רק מכשירים מזווגים יכולים להתחבר, ואין להם גישה לכתובות ברשת הביתית שלך."));

        c = card(list, "איך מחברים");
        c.addView(tv("1. זווג את שני המכשירים בהגדרות הבלוטוס.\n2. במכשיר עם האינטרנט: התקן את Phone Doctor, היכנס לכאן והפעל את השער.\n"
            + "3. במכשיר בלי האינטרנט: בחר את המכשיר השני ולחץ על \"בדוק חיבור\".\n\n"
            + "אפשר גם מחשב עם התוכנה Phone Doctor Gateway של שלמה רביב: בבלוטוס, או ב-USB וברשת (כתובת 127.0.0.1 ב-USB, פורט 8731 והקוד שמוצג בתוכנה).", 14, TXT));
        return col;
    }

    // ---------------------------------------------------------------- state

    private void refresh() {
        boolean tcp = BtClient.isTcp(prefs);
        int m = prefs.getInt("bt_mode", BtClient.AUTO);
        set(modeVal, (m == BtClient.OFF ? "כבוי" : m == BtClient.ALWAYS ? "תמיד" : "כשאין אינטרנט") + "  \u2039");
        set(kindVal, (tcp ? "מחשב ב-USB או ברשת" : "בלוטוס") + "  \u2039");
        set(devTitle, tcp ? "המחשב" : "המכשיר עם האינטרנט");
        set(devVal, (BtClient.configured(prefs) ? BtClient.target(prefs) : "לא נבחר") + "  \u2039");
        int st = BtClient.T.state();
        String s = st == 0 ? "" : "הקישור מחובר";
        String saved = PdStats.saved(PdStats.btRaw.get(), PdStats.btWire.get());
        set(linkTv, saved.isEmpty() ? s : (s.isEmpty() ? "" : s + " · ") + saved);
        updating = true;
        gwSwitch.setChecked(BtGatewayService.running);
        updating = false;
        set(gwStatus, BtGatewayService.running ? BtGatewayService.status + " · " + BtGatewayService.served + " בקשות הועברו" : BtGatewayService.status.equals("כבוי") ? "השער כבוי" : BtGatewayService.status);
        gwStatus.setTextColor(BtGatewayService.clients > 0 ? GOOD : DIM);
        boolean free = batteryFree();
        bgTv.setVisibility(BtGatewayService.running && !free ? View.VISIBLE : View.GONE);
        set(bgTv, "כשהמסך כבוי אנדרואיד עלול לעצור את השער. לחץ כאן כדי לאפשר עבודה ברקע.");
        bgTv.setTextColor(ERR);
    }

    /** Only real changes redraw the screen (this runs every second). */
    private static void set(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }

    private boolean batteryFree() {
        try {
            return Build.VERSION.SDK_INT < 23 || ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) { return true; }
    }

    private void allowBackground() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) { toast("פתח ידנית: מידע על האפליקציה > סוללה > ללא הגבלה"); }
    }

    private boolean ready() {
        if (!BtClient.hasPerm(this)) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 31);
            toast("אשר את הרשאת הבלוטוס ונסה שוב");
            return false;
        }
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { toast("אין בלוטוס במכשיר הזה"); return false; }
        if (!a.isEnabled()) {
            toast("הפעל את הבלוטוס ונסה שוב");
            try { startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) { }
            return false;
        }
        return true;
    }

    private void startGateway() {
        if (!ready()) { refresh(); return; }
        try { Compat.startFg(this, new Intent(this, BtGatewayService.class)); }
        catch (Throwable t) { toast("לא ניתן להפעיל את השער: " + t.getMessage()); }
    }

    // ---------------------------------------------------------------- choices

    private void choose(String title, String[] labels, int cur, DialogInterface.OnClickListener l) {
        new AlertDialog.Builder(this, dlg()).setTitle(title).setSingleChoiceItems(labels, cur, l).show();
    }

    private void changed(DialogInterface d) { BtClient.reset(); if (d != null) d.dismiss(); testTv.setText(""); refresh(); }

    private void pickMode() {
        final int[] v = {BtClient.AUTO, BtClient.ALWAYS, BtClient.OFF};
        int m = prefs.getInt("bt_mode", BtClient.AUTO);
        choose("מתי להשתמש", new String[]{"רק כשאין אינטרנט (מומלץ)", "תמיד", "כבוי"}, m == BtClient.AUTO ? 0 : m == BtClient.ALWAYS ? 1 : 2, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { prefs.edit().putInt("bt_mode", v[w]).apply(); changed(d); }
        });
    }

    private void pickKind() {
        choose("סוג החיבור", new String[]{"בלוטוס: טלפון או מחשב מזווג", "מחשב דרך USB או רשת"}, BtClient.isTcp(prefs) ? 1 : 0, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                prefs.edit().putString("link_type", w == 1 ? "tcp" : "bt").apply();
                changed(d);
                if (w == 1 && !BtClient.configured(prefs)) editPc();
            }
        });
    }

    private void pickDevice() {
        if (!ready()) return;
        Set<BluetoothDevice> set = null;
        try { set = BluetoothAdapter.getDefaultAdapter().getBondedDevices(); } catch (SecurityException ignored) { }
        if (set == null || set.isEmpty()) {
            new AlertDialog.Builder(this, dlg()).setTitle("אין מכשירים מזווגים").setMessage("זווג את שני המכשירים בהגדרות הבלוטוס וחזור לכאן.")
                .setPositiveButton("הגדרות בלוטוס", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { try { startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) { } }
                }).setNegativeButton("סגור", null).show();
            return;
        }
        final List<BluetoothDevice> l = new ArrayList<BluetoothDevice>(set);
        final String[] names = new String[l.size()];
        for (int i = 0; i < names.length; i++) {
            String n = null;
            try { n = l.get(i).getName(); } catch (SecurityException ignored) { }
            names[i] = n == null || n.isEmpty() ? l.get(i).getAddress() : n;
        }
        new AlertDialog.Builder(this, dlg()).setTitle("המכשיר עם האינטרנט").setItems(names, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                prefs.edit().putString("bt_addr", l.get(w).getAddress()).putString("bt_name", names[w]).apply();
                changed(null);
            }
        }).setNegativeButton("ביטול", null).show();
    }

    private EditText input(String hint, String val, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(val);
        e.setTextColor(TXT);
        e.setHintTextColor(DIM);
        e.setInputType(type);
        e.setSingleLine(true);
        return e;
    }

    private void editPc() {
        LinearLayout v = vert();
        v.setPadding(dp(20), dp(8), dp(20), dp(4));
        final EditText host = input("כתובת (127.0.0.1 ב-USB)", prefs.getString("pc_host", "127.0.0.1"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText port = input("פורט", String.valueOf(prefs.getInt("pc_port", PdTcp.DEFAULT_PORT)), InputType.TYPE_CLASS_NUMBER);
        final EditText code = input("הקוד שמוצג בתוכנה במחשב", prefs.getString("pc_token", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        v.addView(host); v.addView(port); v.addView(code);
        new AlertDialog.Builder(this, dlg()).setTitle("המחשב").setView(v).setPositiveButton("שמור", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                int p = PdTcp.DEFAULT_PORT;
                try { p = Integer.parseInt(port.getText().toString().trim()); } catch (Exception ignored) { }
                if (p <= 0 || p > 65535) p = PdTcp.DEFAULT_PORT;
                prefs.edit().putString("pc_host", host.getText().toString().trim()).putInt("pc_port", p)
                    .putString("pc_token", PdTcp.normalize(code.getText().toString())).apply();
                changed(null);
            }
        }).setNegativeButton("ביטול", null).show();
    }

    // ---------------------------------------------------------------- test

    private void say(final String s, final int color) {
        runOnUiThread(new Runnable() { public void run() { testTv.setText(s); testTv.setTextColor(color); } });
    }

    private void test() {
        if (!BtClient.configured(prefs)) { say("בחר קודם את המכשיר השני", ERR); return; }
        if (!BtClient.isTcp(prefs) && !ready()) return;
        say("מתחבר…", DIM);
        final String key = prefs.getString("key", "");
        final String model = prefs.getString("model", Models.DEF);
        new Thread(new Runnable() {
            public void run() {
                PdLink.Speed sp = BtClient.T.speedTest();
                if (sp.error != null) { say("\u2718 " + sp.error, ERR); return; }
                String link = "\u2713 המכשיר מחובר (תגובה " + sp.rttMs + " מ\"ש" + (sp.downKBs > 0 ? ", " + Math.round(Math.min(sp.upKBs, sp.downKBs)) + " KB לשנייה" : "") + ")";
                say(link + "\nבודק את Gemini…", DIM);
                try {
                    long t = System.currentTimeMillis();
                    String base = "https://" + PdUpstream.GEMINI + "/v1beta/models";
                    boolean ask = !key.isEmpty() && Providers.providerOf(model) == null;
                    PdUpstream.Res r = ask
                        ? BtClient.request("POST", base + "/" + model + ":generateContent", key, "{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"ok\"}]}]}", 60000)
                        : BtClient.request("GET", base + "?pageSize=1", key, null, 30000);
                    if (r.code == 200) say(link + "\n\u2713 " + (ask ? model + " עונה (" + PdStats.secs(System.currentTimeMillis() - t) + ")" : "יש אינטרנט דרך המכשיר"), GOOD);
                    else if (key.isEmpty()) say(link + "\n\u2713 יש אינטרנט דרך המכשיר. חסר מפתח Gemini בהגדרות.", DIM);
                    else if (r.code == 429 || r.code >= 500) say(link + "\n\u2713 יש אינטרנט. " + model + " עמוס כרגע (" + r.code + "), האפליקציה תעבור לבד למודל גיבוי.", GOOD);
                    else if (r.code == 404) say(link + "\nהמודל " + model + " לא זמין למפתח שלך. בחר מודל אחר בהגדרות.", ERR);
                    else say(link + "\nGoogle דחתה את הבקשה (" + r.code + "). בדוק את המפתח בהגדרות.", ERR);
                } catch (IOException e) {
                    say(link + "\n\u2718 אין אינטרנט במכשיר השני: " + e.getMessage(), ERR);
                }
            }
        }, "pd-link-test").start();
    }

    private void showLog() {
        List<PdStats.Rec> l = PdStats.recent();
        StringBuilder sb = new StringBuilder();
        for (int i = l.size() - 1; i >= 0 && i >= l.size() - 25; i--) sb.append(PdStats.line(l.get(i))).append("\n\n");
        TextView t = tv(sb.length() == 0 ? "עוד לא נשלחו בקשות." : sb.toString().trim(), 12, TXT);
        t.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView v = new ScrollView(this);
        v.addView(t);
        new AlertDialog.Builder(this, dlg()).setTitle("בקשות אחרונות").setView(v).setPositiveButton("סגור", null).show();
    }

    // ---------------------------------------------------------------- look

    private void palette() {
        String t = prefs.getString("theme", "system");
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        light = t.equals("light") || (t.equals("system") && !night);
        if (light) { BG = 0xFFFFFFFF; SURF = 0xFFF0F4F9; SURF2 = 0xFFE1E8F2; TXT = 0xFF1F1F1F; DIM = 0xFF5F6368; ACC = 0xFFC2364B; GOOD = 0xFF188038; ERR = 0xFFB3261E; }
        else { BG = 0xFF131314; SURF = 0xFF1E1F20; SURF2 = 0xFF282A2C; TXT = 0xFFE3E3E3; DIM = 0xFF9AA0A6; ACC = 0xFFD96570; GOOD = 0xFF81C995; ERR = 0xFFF28B82; }
    }

    private int dlg() { return getResources().getIdentifier(light ? "DlgLight" : "DlgDark", "style", getPackageName()); }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + .5f); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout vert() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    private static void click(View v, final Runnable r) {
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
    }

    private TextView tv(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView note(String s) { TextView t = tv(s, 12, DIM); t.setPadding(0, dp(2), 0, dp(8)); return t; }

    private GradientDrawable rr(int color, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); return g; }

    private TextView pill(String s, Runnable r) {
        TextView b = tv(s, 14, ACC);
        b.setBackground(rr(SURF2, 20));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        click(b, r);
        return b;
    }

    private LinearLayout.LayoutParams below() { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(W, W); l.topMargin = l.bottomMargin = dp(6); return l; }

    private View row(TextView title, TextView val, Runnable r) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, dp(10), 0, dp(10));
        l.addView(title, new LinearLayout.LayoutParams(0, W, 1f));
        val.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 45 / 100);
        l.addView(val);
        click(l, r);
        return l;
    }

    private LinearLayout card(LinearLayout list, String head) {
        LinearLayout c = vert();
        c.setBackground(rr(SURF, 20));
        c.setPadding(dp(16), dp(14), dp(16), dp(10));
        TextView t = tv(head, 13, ACC);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(6));
        c.addView(t);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(M, W);
        l.bottomMargin = dp(12);
        list.addView(c, l);
        return c;
    }
}
