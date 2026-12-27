package com.phone.doctor.fm;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/** Android 5+: the front-most window of another app (in its own class, so 4.4 never loads it). */
final class TopWindow {
    static AccessibilityNodeInfo other(AccessibilityService s) {
        AccessibilityNodeInfo best = null;
        int layer = -1;
        for (AccessibilityWindowInfo w : s.getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || w.getLayer() <= layer) continue;
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || r.getPackageName() == null || s.getPackageName().contentEquals(r.getPackageName())) continue;
            best = r;
            layer = w.getLayer();
        }
        return best;
    }
}
