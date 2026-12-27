package com.phone.doctor.fm;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/** The side without internet: sends the app's requests to a paired phone or PC. Internet relay originally written by שלמה רביב. */
final class BtClient {
    static final int OFF = 0, ALWAYS = 1, AUTO = 2;
    static final UUID SVC = UUID.fromString("b7c4a9d2-3e5f-4a61-8c0d-9f2e1b7a6d34");   // same service as the 7.4.1 fork and its PC gateway
    private static volatile long lastWarm, preferUntil;

    private static final BtConn BT = new BtConn();
    private static final PdTcp.Conn TCP = new PdTcp.Conn(new PdTcp.Cfg() {
        public String host() { return Core.prefs().getString("pc_host", ""); }
        public int port() { return Core.prefs().getInt("pc_port", PdTcp.DEFAULT_PORT); }
        public String token() { return Core.prefs().getString("pc_token", ""); }
    });
    static final PdLink T = new PdLink(new PdLink.Connector() {
        public void cancel() { TCP.cancel(); BT.cancel(); }
        public PdLink.Channel open() throws IOException { return isTcp(Core.prefs()) ? TCP.open() : BT.open(); }
        public String label() { return isTcp(Core.prefs()) ? "מחשב" : "בלוטוס"; }
    });

    private static final class Chan implements PdLink.Channel {
        private final BluetoothSocket s;
        Chan(BluetoothSocket s) { this.s = s; }
        public void close() { try { s.close(); } catch (Throwable ignored) { } }
        public InputStream in() throws IOException { return s.getInputStream(); }
        public OutputStream out() throws IOException { return s.getOutputStream(); }
    }

    private static final class BtConn {
        private volatile BluetoothSocket connecting;

        void cancel() {
            BluetoothSocket s = connecting;
            if (s != null) try { s.close(); } catch (Throwable ignored) { }
        }

        PdLink.Channel open() throws IOException {
            Context c = Core.app;
            if (c == null) throw new PdLink.Fatal("האפליקציה לא מוכנה");
            String addr = Core.prefs().getString("bt_addr", "");
            if (addr.isEmpty()) throw new PdLink.Fatal("לא נבחר מכשיר לחיבור (הגדרות > אינטרנט דרך מכשיר אחר)");
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) throw new PdLink.Fatal("אין בלוטוס במכשיר הזה");
            if (!a.isEnabled()) throw new PdLink.Fatal("הבלוטוס כבוי. הפעל אותו כדי להתחבר");
            if (!hasPerm(c)) throw new PdLink.Fatal("חסרה הרשאת בלוטוס. אפשר לאשר אותה בהגדרות > אינטרנט דרך מכשיר אחר");
            BluetoothSocket s = null;
            try {
                BluetoothDevice d = a.getRemoteDevice(addr);
                try { a.cancelDiscovery(); } catch (Throwable ignored) { }
                s = d.createRfcommSocketToServiceRecord(SVC);
                connecting = s;
                s.connect();
                return new Chan(s);
            } catch (IllegalArgumentException e) {
                throw new PdLink.Fatal("כתובת המכשיר שנבחר אינה תקינה. בחר אותו מחדש");
            } catch (SecurityException e) {
                throw new PdLink.Fatal("חסרה הרשאת בלוטוס");
            } catch (IOException e) {
                if (s != null) try { s.close(); } catch (IOException ignored) { }
                throw new IOException("לא ניתן להתחבר למכשיר. ודא שהוא קרוב, מזווג, ושהשער פועל בו (" + e.getMessage() + ")");
            } finally {
                connecting = null;
            }
        }
    }

    static boolean isTcp(SharedPreferences p) { return "tcp".equals(p.getString("link_type", "bt")); }

    static boolean configured(SharedPreferences p) {
        if (isTcp(p)) return p.getString("pc_host", "").trim().length() > 0 && PdTcp.normalize(p.getString("pc_token", "")).length() >= 8;
        return p.getString("bt_addr", "").length() > 0;
    }

    static boolean canFallback() {
        try {
            return Core.app != null && Core.prefs().getInt("bt_mode", AUTO) == AUTO && configured(Core.prefs());
        } catch (Throwable t) { return false; }
    }

    /** Should requests go through the relay right now? */
    static boolean wanted() {
        try {
            if (Core.app == null) return false;
            SharedPreferences p = Core.prefs();
            int mode = p.getInt("bt_mode", AUTO);
            if (mode == OFF || !configured(p)) return false;
            return mode == ALWAYS || System.currentTimeMillis() < preferUntil || !hasInternet(Core.app);
        } catch (Throwable t) { return false; }
    }

    /** The direct connection has no route: prefer the relay for three minutes. */
    static void directFailed() {
        preferUntil = System.currentTimeMillis() + 180000;
        warmUp();
    }

    static boolean hasInternet(Context c) {
        try {
            ConnectivityManager m = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo n = m == null ? null : m.getActiveNetworkInfo();
            return n != null && n.isConnected();
        } catch (Throwable t) { return true; }
    }

    static boolean hasPerm(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == 0;
    }

    static void reset() { preferUntil = 0; T.reset(); }

    static String target(SharedPreferences p) {
        return isTcp(p) ? "מחשב " + p.getString("pc_host", "").trim() + ":" + p.getInt("pc_port", PdTcp.DEFAULT_PORT)
            : p.getString("bt_name", p.getString("bt_addr", ""));
    }

    static String summary(SharedPreferences p) {
        if (BtGatewayService.running) return "שער פעיל";
        if (!configured(p)) return "לא מוגדר";
        int m = p.getInt("bt_mode", AUTO);
        return m == OFF ? "כבוי" : m == ALWAYS ? "תמיד" : "אוטומטי";
    }

    /** One request over the relay, for the test buttons. */
    static PdUpstream.Res request(String method, String url, String key, String body, int timeout) throws IOException {
        PdUpstream.Req r = new PdUpstream.Req();
        r.method = method;
        r.url = url;
        if (key != null && key.trim().length() > 0) r.headers.put("x-goog-api-key", key.trim());
        if (body != null) { r.headers.put("Content-Type", "application/json"); r.body = body.getBytes("UTF-8"); }
        r.connectTimeout = 15000;
        r.readTimeout = timeout;
        r.followRedirects = false;
        PdUpstream.Res x = T.exchange(r, new PdUpstream.Call());
        if (x.code < 0) throw PdWire.toException(x.failClass, x.failMessage);
        return x;
    }

    /** Opens the link ahead of time, so the first question does not wait for it. */
    static void warmUp() {
        try {
            long now = System.currentTimeMillis();
            if (!wanted() || now - lastWarm < 20000 || T.warmFailedRecently()) return;
            lastWarm = now;
            T.warmUp();
        } catch (Throwable ignored) { }
    }
}
