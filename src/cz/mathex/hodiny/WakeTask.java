package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Klient serveru „budík s úkolem“ (wake-server na RPi): QR v jiné místnosti + 3 příklady v mobilu. */
final class WakeTask {
    static final String DEFAULT_URL = "http://192.168.0.101:8640";

    private WakeTask() {}

    static String base(Context c) {
        String u = Prefs.get(c).getString("wake_url", DEFAULT_URL).trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    static String token(Context c) {
        return Prefs.get(c).getString("wake_token", "").trim();
    }

    static boolean configured(Context c) {
        return token(c).length() > 0 && base(c).startsWith("http");
    }

    /** Stránka s QR kódem k vytištění (otevřít na PC). */
    static String qrPage(Context c) {
        return base(c) + "/qr?t=" + token(c);
    }

    /** Vrací JSON odpovědi, nebo null, když server neodpovídá / chyba. Volat mimo UI vlákno. */
    static JSONObject call(Context c, String method, String path, String body) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(base(c) + path).openConnection();
            h.setRequestMethod(method);
            h.setConnectTimeout(3000);
            h.setReadTimeout(4000);
            h.setRequestProperty("Authorization", "Bearer " + token(c));
            if (body != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json");
                OutputStream o = h.getOutputStream();
                o.write(body.getBytes("UTF-8"));
                o.close();
            }
            int code = h.getResponseCode();
            if (code != 200) {
                h.disconnect();
                return null;
            }
            JSONObject j = new JSONObject(new String(Prefs.readAll(h.getInputStream()), "UTF-8"));
            h.disconnect();
            return j;
        } catch (Exception e) {
            return null;
        }
    }

    static JSONObject start(Context c, int alarmId) {
        return call(c, "POST", "/api/start", "{\"alarm\":" + alarmId + "}");
    }

    static JSONObject status(Context c) {
        return call(c, "GET", "/api/status", null);
    }

    static void cancel(Context c) {
        call(c, "POST", "/api/cancel", "{}");
    }
}
