package com.phone.doctor.fm;

import java.net.HttpURLConnection;
import java.net.URL;

/** Decides whether a request goes through the relay. Null = the normal connection (always, unless a relay was configured). */
final class PdNet {
    static HttpURLConnection route(String url) {
        try {
            URL u = new URL(url);
            String p = u.getProtocol();
            if (!"https".equalsIgnoreCase(p) && !"http".equalsIgnoreCase(p)) return null;
            if (BtClient.wanted()) return new PdConn(u, BtClient.T);
            // connected to a network that has no internet: Gemini requests move to the relay by themselves
            if (BtClient.canFallback() && PdUpstream.isGeminiHost(u.getHost())) return new PdConn(u, null, BtClient.T);
            return null;
        } catch (Throwable t) {
            return null;
        }
    }
}
