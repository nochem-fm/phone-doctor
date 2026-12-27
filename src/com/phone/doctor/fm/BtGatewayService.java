package com.phone.doctor.fm;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Gateway: this phone lends its internet to a paired device that has none. Internet relay originally written by שלמה רביב. */
public class BtGatewayService extends Service {
    static volatile boolean running;
    static volatile int clients;
    static volatile long served;
    static volatile String status = "כבוי";
    private static final Object STATE = new Object();

    private volatile BluetoothServerSocket server;
    private volatile boolean alive;
    private final Set<BluetoothSocket> open = new HashSet<BluetoothSocket>();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private int active;

    private final PdRelay.Listener listener = new PdRelay.Listener() {
        public void onBegin() {
            synchronized (open) {
                active++;
                try { wake.acquire(300000L); } catch (Throwable ignored) { }
                try { wifi.acquire(); } catch (Throwable ignored) { }
            }
        }

        public void onEnd() {
            synchronized (open) {
                served++;
                if (--active <= 0) { active = 0; release(); }   // released only when no other device is in the middle of a request
            }
        }
    };

    private void release() {
        try { if (wake.isHeld()) wake.release(); } catch (Throwable ignored) { }
        try { if (wifi.isHeld()) wifi.release(); } catch (Throwable ignored) { }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        Core.init(this);
        try {
            AgentService.channels(this);
            Notification n = Compat.builder(this, AgentService.CH).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Phone Doctor · שער אינטרנט").setContentText("הטלפון הזה מעביר אינטרנט למכשיר מזווג")
                .setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 5, new Intent(this, BtActivity.class),
                    Compat.immutable() | PendingIntent.FLAG_UPDATE_CURRENT)).build();
            startForeground(4711, n);
        } catch (Throwable t) {
            status = "לא ניתן להפעיל שירות ברקע: " + t.getMessage();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (alive) return START_STICKY;
        alive = running = true;
        status = "מתחיל…";
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phonedoctor:gateway");
        wake.setReferenceCounted(false);
        wifi = ((WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "phonedoctor:gateway");
        wifi.setReferenceCounted(false);
        thread("pd-gw-accept", new Runnable() { public void run() { acceptLoop(); } });
        return START_STICKY;
    }

    private static void thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    private void acceptLoop() {
        while (alive) {
            try {
                BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
                if (a == null) { status = "אין בלוטוס במכשיר הזה"; nap(3000); continue; }
                if (!BtClient.hasPerm(this)) { status = "חסרה הרשאת בלוטוס"; nap(2000); continue; }
                if (!a.isEnabled()) { closeServer(); status = "הבלוטוס כבוי. הפעל אותו כדי שהמכשיר השני יוכל להתחבר"; nap(2000); continue; }
                if (server == null) server = a.listenUsingRfcommWithServiceRecord("Phone Doctor Gateway", BtClient.SVC);
                if (clients == 0) status = "ממתין למכשיר…";
                final BluetoothSocket s = server.accept();
                thread("pd-gw-client", new Runnable() { public void run() { serve(s); } });
            } catch (SecurityException e) {
                closeServer();
                status = "חסרה הרשאת בלוטוס";
                nap(2000);
            } catch (Exception e) {
                closeServer();
                if (!alive) return;
                status = "שגיאה בהאזנה: " + e.getMessage();
                nap(2000);
            }
        }
    }

    private void serve(BluetoothSocket s) {
        String who = "מכשיר";
        try {
            BluetoothDevice d = s.getRemoteDevice();
            if (d.getBondState() != BluetoothDevice.BOND_BONDED) { close(s); return; }   // paired devices only
            String n = d.getName();
            who = n == null || n.isEmpty() ? d.getAddress() : n;
        } catch (Throwable t) {
            close(s);   // cannot verify the pairing: do not serve
            return;
        }
        synchronized (open) { open.add(s); }
        synchronized (STATE) { clients++; status = "מחובר: " + who; }
        try {
            PdRelay.serve(s.getInputStream(), s.getOutputStream(), true, listener);
        } catch (IOException ignored) {   // the other side left
        } finally {
            synchronized (open) { open.remove(s); }
            close(s);
            synchronized (STATE) { clients--; if (alive && clients == 0) status = "ממתין למכשיר…"; }
        }
    }

    private static void close(BluetoothSocket s) { try { s.close(); } catch (Throwable ignored) { } }

    private void closeServer() {
        BluetoothServerSocket s = server;
        server = null;
        if (s != null) try { s.close(); } catch (Throwable ignored) { }
    }

    private static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    @Override
    public void onDestroy() {
        alive = running = false;
        status = "כבוי";
        closeServer();
        ArrayList<BluetoothSocket> l;
        synchronized (open) { l = new ArrayList<BluetoothSocket>(open); }
        for (BluetoothSocket s : l) close(s);
        if (wake != null) release();
        super.onDestroy();
    }
}
