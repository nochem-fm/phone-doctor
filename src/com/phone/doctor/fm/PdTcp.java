package com.phone.doctor.fm;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Link to the PC gateway over USB (adb reverse) or the local network, with a mutual HMAC handshake. Internet relay originally written by שלמה רביב. */
final class PdTcp {
    static final int DEFAULT_PORT = 8731;
    private static final byte[] MAGIC = {80, 68, 65, 49};

    static final class AuthFailed extends IOException {
        AuthFailed(String str) {
            super(str);
        }
    }

    interface Cfg {
        String host();

        int port();

        String token();
    }

    private static final class Chan implements PdLink.Channel {
        private final Socket s;

        Chan(Socket socket) {
            this.s = socket;
        }

        @Override
        public void close() {
            PdTcp.close(this.s);
        }

        @Override
        public InputStream in() throws IOException {
            return this.s.getInputStream();
        }

        @Override
        public OutputStream out() throws IOException {
            return this.s.getOutputStream();
        }
    }

    static final class Conn implements PdLink.Connector {
        private final Cfg cfg;
        private volatile Socket connecting;

        Conn(Cfg cfg) {
            this.cfg = cfg;
        }

        @Override
        public String label() { return "מחשב"; }

        @Override
        public void cancel() {
            Socket socket = this.connecting;
            if (socket != null) {
                PdTcp.close(socket);
            }
        }

        @Override
        public PdLink.Channel open() throws IOException {
            String str = "";
            String strTrim = this.cfg.host() == null ? "" : this.cfg.host().trim();
            int iPort = this.cfg.port();
            String strNormalize = PdTcp.normalize(this.cfg.token());
            if (strTrim.length() == 0 || iPort <= 0 || iPort > 65535) {
                throw new PdLink.Fatal("לא הוגדרה כתובת המחשב (חיבור לטלפון או למחשב > כתובת המחשב)");
            }
            if (strNormalize.length() < 8) {
                throw new PdLink.Fatal("חסר הקוד הסודי של המחשב (מוצג בתוכנה במחשב)");
            }
            Socket socket = new Socket();
            this.connecting = socket;
            try {
                socket.connect(new InetSocketAddress(strTrim, iPort), 8000);
                socket.setTcpNoDelay(true);
                socket.setKeepAlive(true);
                socket.setSoTimeout(8000);
                PdTcp.handshake(socket.getInputStream(), socket.getOutputStream(), strNormalize);
                socket.setSoTimeout(0);
                this.connecting = null;
                return new Chan(socket);
            } catch (AuthFailed e) {
                this.connecting = null;
                PdTcp.close(socket);
                throw new PdLink.Fatal(e.getMessage());
            } catch (IOException e2) {
                this.connecting = null;
                PdTcp.close(socket);
                String message = e2.getMessage();
                StringBuilder sb = new StringBuilder("לא ניתן להתחבר למחשב ");
                sb.append(strTrim);
                sb.append(":");
                sb.append(iPort);
                sb.append(". ודא שהתוכנה פועלת במחשב, שהכתובת נכונה");
                sb.append((strTrim.equals("127.0.0.1") || strTrim.equals("localhost")) ? " ושחיבור ה-USB מוכן (adb reverse)" : "");
                if (message != null) {
                    str = " (" + message + ")";
                }
                sb.append(str);
                throw new IOException(sb.toString());
            }
        }
    }

    private PdTcp() {
    }

    public static void close(Socket socket) {
        try {
            socket.close();
        } catch (Throwable unused) {
        }
    }

    static void handshake(InputStream inputStream, OutputStream outputStream, String str) throws IOException {
        DataInputStream dataInputStream = new DataInputStream(inputStream);
        byte[] bArr = new byte[20];
        dataInputStream.readFully(bArr);
        if (!Arrays.equals(Arrays.copyOf(bArr, 4), MAGIC)) {
            throw new AuthFailed("זו לא התוכנה של Phone Doctor במחשב (הפורט תפוס בתוכנה אחרת?)");
        }
        byte[] bArrCopyOfRange = Arrays.copyOfRange(bArr, 4, 20);
        try {
            outputStream.write(mac(str, 'C', bArrCopyOfRange));
            outputStream.flush();
            int i = dataInputStream.read();
            if (i < 0) {
                throw new IOException("המחשב סגר את החיבור");
            }
            if (i != 1) {
                throw new AuthFailed("הקוד הסודי אינו תואם לקוד שמוצג בתוכנה במחשב");
            }
            byte[] bArr2 = new byte[32];
            dataInputStream.readFully(bArr2);
            if (!MessageDigest.isEqual(bArr2, mac(str, 'S', bArrCopyOfRange))) {
                throw new AuthFailed("התוכנה במחשב לא הוכיחה שהיא מכירה את הקוד הסודי");
            }
        } catch (GeneralSecurityException e) {
            throw new IOException(String.valueOf(e));
        }
    }

    static byte[] mac(String str, char c, byte[] bArr) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        try {
            mac.init(new SecretKeySpec(normalize(str).getBytes("UTF-8"), "HmacSHA256"));
            mac.update((byte) c);
            mac.update(bArr);
            return mac.doFinal();
        } catch (UnsupportedEncodingException e) {
            throw new GeneralSecurityException(e);
        }
    }

    static String normalize(String str) {
        if (str == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < str.length(); i++) {
            char cCharAt = str.charAt(i);
            if ((cCharAt >= '0' && cCharAt <= '9') || (cCharAt >= 'A' && cCharAt <= 'Z')) {
                sb.append(cCharAt);
            } else if (cCharAt >= 'a' && cCharAt <= 'z') {
                sb.append((char) (cCharAt - ' '));
            }
        }
        return sb.toString();
    }
}
