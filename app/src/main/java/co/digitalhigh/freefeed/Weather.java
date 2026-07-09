package co.digitalhigh.freefeed;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Current conditions for the feed header. Location comes from IP geolocation
 * (no permissions needed) and conditions from Open-Meteo (no API key).
 * Cached for 30 minutes.
 */
public final class Weather {
    private static final String TAG = "FreeFeed";
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long TTL_MS = 30 * 60 * 1000;

    private static volatile String cachedText;
    private static volatile long cachedAt;

    public interface Callback { void onWeather(String text); }

    private Weather() {}

    /** Delivers e.g. "72\u00b0 \u2600\ufe0f" on the main thread; silent on failure. */
    public static void current(Callback cb) {
        String cached = cachedText;
        if (cached != null && System.currentTimeMillis() - cachedAt < TTL_MS) {
            MAIN.post(() -> cb.onWeather(cached));
            return;
        }
        POOL.execute(() -> {
            try {
                String[] latLon = latLon();
                if (latLon == null) return;
                String lat = latLon[0], lon = latLon[1];
                String wx = get("https://api.open-meteo.com/v1/forecast?latitude=" + lat
                        + "&longitude=" + lon
                        + "&current=temperature_2m,weather_code&temperature_unit=fahrenheit");
                String temp = firstGroup("\"temperature_2m\":\\s*(-?[0-9.]+)", wx);
                String code = firstGroup("\"weather_code\":\\s*([0-9]+)", wx);
                if (temp == null) return;
                String text = Math.round(Double.parseDouble(temp)) + "\u00b0 "
                        + emoji(code == null ? -1 : Integer.parseInt(code));
                cachedText = text;
                cachedAt = System.currentTimeMillis();
                MAIN.post(() -> cb.onWeather(text));
            } catch (Exception e) {
                Log.w(TAG, "weather failed: " + e);
            }
        });
    }

    private static volatile String[] cachedLatLon;
    private static volatile long latLonAt;

    /** Blocking; call off the main thread. Cached for 6 hours. */
    public static String[] latLon() {
        String[] cached = cachedLatLon;
        if (cached != null && System.currentTimeMillis() - latLonAt < 6 * 60 * 60 * 1000) return cached;
        String[] located = locate();
        if (located != null) {
            cachedLatLon = located;
            latLonAt = System.currentTimeMillis();
        }
        return located;
    }

    /** Try a few free IP-geo services; some rate-limit or block non-browser agents. */
    private static String[] locate() {
        String[][] sources = {
                {"https://ipapi.co/json/", "\"latitude\":\\s*(-?[0-9.]+)", "\"longitude\":\\s*(-?[0-9.]+)"},
                {"https://ipwho.is/", "\"latitude\":\\s*(-?[0-9.]+)", "\"longitude\":\\s*(-?[0-9.]+)"},
                {"https://freeipapi.com/api/json", "\"latitude\":\\s*(-?[0-9.]+)", "\"longitude\":\\s*(-?[0-9.]+)"},
        };
        for (String[] s : sources) {
            try {
                String body = get(s[0]);
                String lat = firstGroup(s[1], body);
                String lon = firstGroup(s[2], body);
                if (lat != null && lon != null) return new String[] {lat, lon};
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static String emojiFor(int wmoCode) { return emoji(wmoCode); }

    private static String emoji(int wmoCode) {
        if (wmoCode == 0) return "\u2600\ufe0f";                       // clear
        if (wmoCode <= 2) return "\u26c5";                             // partly cloudy
        if (wmoCode == 3) return "\u2601\ufe0f";                       // overcast
        if (wmoCode == 45 || wmoCode == 48) return "\ud83c\udf2b\ufe0f"; // fog
        if (wmoCode >= 51 && wmoCode <= 67) return "\ud83c\udf27\ufe0f"; // rain/drizzle
        if (wmoCode >= 71 && wmoCode <= 77) return "\u2744\ufe0f";     // snow
        if (wmoCode >= 80 && wmoCode <= 86) return "\ud83c\udf26\ufe0f"; // showers
        if (wmoCode >= 95) return "\u26c8\ufe0f";                      // thunderstorm
        return "\ud83c\udf24\ufe0f";
    }

    private static String get(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) FreeFeed");
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            return buf.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private static String firstGroup(String regex, String text) {
        Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : null;
    }
}
