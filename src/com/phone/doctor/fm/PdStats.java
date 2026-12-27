package com.phone.doctor.fm;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** Counters and a short in-memory log of the last requests. Internet relay originally written by שלמה רביב. */
final class PdStats {
    static final int KEEP = 40;
    private static final ArrayList<Rec> RECS = new ArrayList<>();
    static final AtomicLong gwRequests = new AtomicLong();
    static final AtomicLong gwRaw = new AtomicLong();
    static final AtomicLong gwWire = new AtomicLong();
    static final AtomicLong btRaw = new AtomicLong();
    static final AtomicLong btWire = new AtomicLong();

    static final class Rec {
        long at;
        int code;
        long connectMs;
        boolean ok;
        boolean relay;
        long rawDown;
        long rawUp;
        long totalMs;
        long wireDown;
        long wireUp;
        String mode = "";
        String what = "";
        String note = "";

        Rec() {
        }
    }

    private PdStats() {
    }

    static void add(Rec rec) {
        if (rec == null) {
            return;
        }
        ArrayList<Rec> arrayList = RECS;
        synchronized (arrayList) {
            arrayList.add(rec);
            while (true) {
                ArrayList<Rec> arrayList2 = RECS;
                if (arrayList2.size() <= KEEP) {
                    break;
                } else {
                    arrayList2.remove(0);
                }
            }
        }
        if (rec.relay) {
            btRaw.addAndGet(rec.rawUp + rec.rawDown);
            btWire.addAndGet(rec.wireUp + rec.wireDown);
        }
    }

    static void clear() {
        ArrayList<Rec> arrayList = RECS;
        synchronized (arrayList) {
            arrayList.clear();
        }
        btRaw.set(0L);
        btWire.set(0L);
    }

    static void gateway(long j, long j2) {
        gwRequests.incrementAndGet();
        gwRaw.addAndGet(j);
        gwWire.addAndGet(j2);
    }

    static String line(Rec rec) {
        String str;
        StringBuilder sb = new StringBuilder();
        sb.append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(rec.at)));
        sb.append("  ");
        sb.append(rec.mode);
        sb.append("  ");
        sb.append(rec.ok ? "✓" : "✘");
        if (rec.code > 0) {
            str = " " + rec.code;
        } else {
            str = "";
        }
        sb.append(str);
        sb.append("  ");
        sb.append(secs(rec.totalMs));
        if (rec.what.length() > 0) {
            sb.append("  ");
            sb.append(rec.what);
        }
        if (rec.wireUp > 0 || rec.wireDown > 0) {
            sb.append("\n      נשלח ");
            sb.append(size(rec.wireUp));
            if (rec.rawUp > rec.wireUp) {
                sb.append(" (מתוך ");
                sb.append(size(rec.rawUp));
                sb.append(")");
            }
            sb.append(" · התקבל ");
            sb.append(size(rec.wireDown));
            if (rec.rawDown > rec.wireDown) {
                sb.append(" (מתוך ");
                sb.append(size(rec.rawDown));
                sb.append(")");
            }
        }
        if (rec.connectMs > 800) {
            sb.append("\n      חיבור: ");
            sb.append(secs(rec.connectMs));
        }
        if (rec.note.length() > 0) {
            sb.append("\n      ");
            sb.append(rec.note);
        }
        return sb.toString();
    }

    static List<Rec> recent() {
        ArrayList arrayList;
        ArrayList<Rec> arrayList2 = RECS;
        synchronized (arrayList2) {
            arrayList = new ArrayList(arrayList2);
        }
        return arrayList;
    }

    static String saved(long j, long j2) {
        if (j <= 0 || j2 >= j) {
            return "";
        }
        StringBuilder sb = new StringBuilder("נחסכו ");
        double d = j - j2;
        Double.isNaN(d);
        double d2 = j;
        Double.isNaN(d2);
        sb.append(Math.round((d * 100.0d) / d2));
        sb.append("% מהתעבורה");
        return sb.toString();
    }

    static String secs(long j) {
        StringBuilder sb = new StringBuilder();
        Locale locale = Locale.US;
        double d = j;
        Double.isNaN(d);
        sb.append(String.format(locale, "%.1f", Double.valueOf(d / 1000.0d)));
        sb.append(" ש׳");
        return sb.toString();
    }

    static String size(long j) {
        if (j < 1024) {
            return j + "B";
        }
        if (j < 10240) {
            Locale locale = Locale.US;
            double d = j;
            Double.isNaN(d);
            return String.format(locale, "%.1fKB", Double.valueOf(d / 1024.0d));
        }
        if (j < 1048576) {
            return (j / 1024) + "KB";
        }
        Locale locale2 = Locale.US;
        double d2 = j;
        Double.isNaN(d2);
        return String.format(locale2, "%.1fMB", Double.valueOf(d2 / 1048576.0d));
    }
}
