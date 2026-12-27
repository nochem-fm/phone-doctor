package com.phone.doctor.fm;

import java.io.IOException;
import java.util.List;

/** Sends only what changed since one of the last requests (a chat resends its whole history every time). Internet relay originally written by שלמה רביב. */
final class PdDelta {
    static final int KEEP = 3;
    static final int MAX_BODY = 8388608;
    static final int MIN_BODY = 4096;

    static final class Plan {
        final int baseIdx;
        final int pre;
        final int suf;

        Plan(int i, int i2, int i3) {
            this.baseIdx = i;
            this.pre = i2;
            this.suf = i3;
        }

        int saved() {
            return this.pre + this.suf;
        }
    }

    private PdDelta() {
    }

    static byte[] apply(byte[] bArr, int i, int i2, byte[] bArr2, int i3) throws IOException {
        if (i >= 0 && i2 >= 0) {
            long j = ((long) i) + ((long) i2);
            if (j <= bArr.length && j + ((long) bArr2.length) == i3) {
                byte[] bArr3 = new byte[i3];
                System.arraycopy(bArr, 0, bArr3, 0, i);
                System.arraycopy(bArr2, 0, bArr3, i, bArr2.length);
                System.arraycopy(bArr, bArr.length - i2, bArr3, i + bArr2.length, i2);
                return bArr3;
            }
        }
        throw new IOException("bad delta");
    }

    static Plan plan(List<byte[]> list, byte[] bArr) {
        if (bArr != null && bArr.length >= MIN_BODY) {
            Plan plan = null;
            for (int i = 0; i < list.size(); i++) {
                byte[] bArr2 = list.get(i);
                int iMin = Math.min(bArr2.length, bArr.length);
                int i2 = 0;
                while (i2 < iMin && bArr2[i2] == bArr[i2]) {
                    i2++;
                }
                int i3 = iMin - i2;
                int i4 = 0;
                while (i4 < i3 && bArr2[(bArr2.length - 1) - i4] == bArr[(bArr.length - 1) - i4]) {
                    i4++;
                }
                if (plan == null || i2 + i4 > plan.saved()) {
                    plan = new Plan(i, i2, i4);
                }
            }
            if (plan != null && plan.saved() >= 1024 && plan.saved() >= bArr.length / 4) {
                return plan;
            }
        }
        return null;
    }

    static void remember(List<byte[]> list, byte[] bArr) {
        if (bArr == null || bArr.length < MIN_BODY || bArr.length > MAX_BODY) {
            return;
        }
        list.add(0, bArr);
        while (list.size() > KEEP) {
            list.remove(list.size() - 1);
        }
    }
}
