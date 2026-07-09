package co.digitalhigh.freefeed;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Header tiles: small glanceable widgets above the feed. Each tile has an id,
 * emoji icon, title, an async one-line-or-two value, and a tap target. All
 * network tiles use free keyless APIs and cache results with per-tile TTLs.
 */
public final class Tiles {
    public static final String[] ALL =
            {"weather", "stocks", "crypto", "calendar", "steps", "battery", "sun", "aqi", "moon", "onthisday"};

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, String> DATA = new HashMap<>();
    private static final Map<String, Long> AGE = new HashMap<>();

    public interface Callback { void onData(String text); }

    private Tiles() {}

    public static String icon(String id) {
        switch (id) {
            case "weather": return "\u26c5";
            case "stocks": return "\ud83d\udcc8";
            case "crypto": return "\ud83e\ude99";
            case "calendar": return "\ud83d\udcc5";
            case "steps": return "\ud83d\udc5f";
            case "battery": return "\ud83d\udd0b";
            case "sun": return "\ud83c\udf05";
            case "aqi": return "\ud83c\udf2c\ufe0f";
            case "moon": return "\ud83c\udf19";
            case "onthisday": return "\ud83d\udcdc";
        }
        return "\u2022";
    }

    public static String title(String id) {
        switch (id) {
            case "weather": return "Weather";
            case "stocks": return "Markets";
            case "crypto": return "Crypto";
            case "calendar": return "Up next";
            case "steps": return "Steps";
            case "battery": return "Battery";
            case "sun": return "Sunrise/set";
            case "aqi": return "Air quality";
            case "moon": return "Moon";
            case "onthisday": return "On this day";
        }
        return id;
    }

    private static long ttl(String id) {
        switch (id) {
            case "battery":
            case "calendar":
            case "steps": return 60 * 1000;
            case "stocks":
            case "crypto": return 10 * 60 * 1000;
            case "weather": return 30 * 60 * 1000;
            default: return 60 * 60 * 1000;
        }
    }

    /** Cache key includes user config so symbol edits invalidate stale data. */
    private static String cacheKey(Context ctx, String id) {
        if ("stocks".equals(id)) return id + ":" + Prefs.getStockSymbols(ctx);
        if ("crypto".equals(id)) return id + ":" + Prefs.getCryptoCoins(ctx);
        return id;
    }

    /** Async fetch; callback on main thread. Cached values return immediately. */
    public static void fetch(Context ctx, String id, Callback cb) {
        final Context app = ctx.getApplicationContext();
        final String key = cacheKey(app, id);
        String cached;
        synchronized (DATA) {
            cached = DATA.get(key);
            Long at = AGE.get(key);
            if (cached != null && at != null && System.currentTimeMillis() - at < ttl(id)) {
                final String hit = cached;
                MAIN.post(() -> cb.onData(hit));
                return;
            }
        }
        if (cached != null) { final String stale = cached; MAIN.post(() -> cb.onData(stale)); } // stale-while-revalidate
        POOL.execute(() -> {
            String text = null;
            try {
                switch (id) {
                    case "weather": text = weather(); break;
                    case "stocks": text = stocks(app); break;
                    case "crypto": text = crypto(app); break;
                    case "calendar": text = calendar(app); break;
                    case "steps": steps(app, cb); return; // sensor is async itself
                    case "battery": text = battery(app); break;
                    case "sun": text = sun(); break;
                    case "aqi": text = aqi(); break;
                    case "moon": text = moon(); break;
                    case "onthisday": text = onThisDay(); break;
                }
            } catch (Exception ignored) {}
            if (text == null) return;
            final String out = text;
            synchronized (DATA) {
                DATA.put(key, out);
                AGE.put(key, System.currentTimeMillis());
            }
            MAIN.post(() -> cb.onData(out));
        });
    }

    /** Where a tile takes you when tapped. Weather is handled inline by the panel. */
    public static void tap(Context ctx, String id) {
        switch (id) {
            case "stocks": Launch.view(ctx, "https://www.google.com/finance/"); break;
            case "crypto": Launch.view(ctx, "https://www.google.com/finance/markets/cryptocurrencies"); break;
            case "calendar": {
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_APP_CALENDAR);
                Launch.start(ctx, i);
                break;
            }
            case "steps": {
                PackageManager pm = ctx.getPackageManager();
                Intent fit = pm.getLaunchIntentForPackage("com.google.android.apps.fitness");
                Intent shealth = pm.getLaunchIntentForPackage("com.sec.android.app.shealth");
                if (shealth != null) Launch.start(ctx, shealth);
                else if (fit != null) Launch.start(ctx, fit);
                else Launch.view(ctx, "https://play.google.com/store/search?q=fitness%20tracker&c=apps");
                break;
            }
            case "battery": Launch.start(ctx, new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); break;
            case "sun": Launch.view(ctx, "https://www.google.com/search?q=sunrise+sunset+times"); break;
            case "aqi": Launch.view(ctx, "https://www.google.com/search?q=air+quality+index"); break;
            case "moon": Launch.view(ctx, "https://www.google.com/search?q=moon+phase+tonight"); break;
            case "onthisday": Launch.view(ctx, "https://en.wikipedia.org/wiki/Wikipedia:On_this_day/Today"); break;
        }
    }

    // --- providers ---

    private static String weather() throws Exception {
        String[] ll = Weather.latLon();
        if (ll == null) return null;
        String wx = get("https://api.open-meteo.com/v1/forecast?latitude=" + ll[0] + "&longitude=" + ll[1]
                + "&current=temperature_2m,weather_code,apparent_temperature&temperature_unit=fahrenheit");
        String temp = firstGroup("\"temperature_2m\":\\s*(-?[0-9.]+)", wx);
        String feels = firstGroup("\"apparent_temperature\":\\s*(-?[0-9.]+)", wx);
        String code = firstGroup("\"weather_code\":\\s*([0-9]+)", wx);
        if (temp == null) return null;
        String line = Math.round(Double.parseDouble(temp)) + "\u00b0 "
                + Weather.emojiFor(code == null ? -1 : Integer.parseInt(code));
        if (feels != null) line += "\nFeels " + Math.round(Double.parseDouble(feels)) + "\u00b0";
        return line;
    }

    /** 12-hour forecast entries like "3 PM\u200a\u00b7\u200a74\u00b0 \u26c5". */
    public static void hourly(Callback cb) {
        POOL.execute(() -> {
            try {
                String[] ll = Weather.latLon();
                if (ll == null) return;
                String wx = get("https://api.open-meteo.com/v1/forecast?latitude=" + ll[0] + "&longitude=" + ll[1]
                        + "&hourly=temperature_2m,weather_code&temperature_unit=fahrenheit"
                        + "&forecast_hours=12&timezone=auto");
                String[] times = jsonArray(wx, "time");
                String[] temps = jsonArray(wx, "temperature_2m");
                String[] codes = jsonArray(wx, "weather_code");
                if (times == null || temps == null) return;
                StringBuilder sb = new StringBuilder();
                SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
                SimpleDateFormat outFmt = new SimpleDateFormat("h a", Locale.US);
                for (int i = 0; i < times.length && i < temps.length; i++) {
                    String hour = outFmt.format(in.parse(times[i].replace("\"", "")));
                    int code = codes != null && i < codes.length ? (int) Double.parseDouble(codes[i]) : -1;
                    if (sb.length() > 0) sb.append("|");
                    sb.append(hour).append("\n")
                      .append(Math.round(Double.parseDouble(temps[i]))).append("\u00b0 ")
                      .append(Weather.emojiFor(code));
                }
                final String out = sb.toString();
                MAIN.post(() -> cb.onData(out));
            } catch (Exception ignored) {}
        });
    }

    /** Friendly short labels for common index symbols. */
    private static String stockLabel(String symbol) {
        switch (symbol.toUpperCase(Locale.US)) {
            case "^GSPC": return "S&P";
            case "^IXIC": return "NDQ";
            case "^DJI": return "DOW";
            case "^RUT": return "RUT";
            case "^VIX": return "VIX";
            case "^FTSE": return "FTSE";
            case "^N225": return "N225";
        }
        return symbol.toUpperCase(Locale.US).replace("^", "");
    }

    private static String stocks(Context ctx) {
        String[] symbols = Prefs.getStockSymbols(ctx).split(",");
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (String raw : symbols) {
            String symbol = raw.trim();
            if (symbol.isEmpty() || shown >= 4) continue;
            String q = quote(symbol, stockLabel(symbol));
            if (q == null) continue;
            // Two per line keeps the tile compact.
            if (shown > 0) sb.append(shown % 2 == 0 ? "\n" : "  ");
            sb.append(q);
            shown++;
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String quote(String symbol, String label) {
        try {
            String body = get("https://query1.finance.yahoo.com/v8/finance/chart/"
                    + java.net.URLEncoder.encode(symbol, "UTF-8") + "?range=1d&interval=1d");
            String price = firstGroup("\"regularMarketPrice\":\\s*([0-9.]+)", body);
            String prev = firstGroup("\"chartPreviousClose\":\\s*([0-9.]+)", body);
            if (price == null || prev == null) return null;
            double p = Double.parseDouble(price), pc = Double.parseDouble(prev);
            double pct = (p - pc) / pc * 100;
            return label + " " + arrow(pct) + String.format(Locale.US, "%.1f%%", Math.abs(pct));
        } catch (Exception e) {
            return null;
        }
    }

    /** Common ticker -> CoinGecko id. Unknown tickers fall back to lowercase-as-id. */
    private static final Map<String, String> COIN_IDS = new HashMap<>();
    static {
        COIN_IDS.put("BTC", "bitcoin");
        COIN_IDS.put("ETH", "ethereum");
        COIN_IDS.put("SOL", "solana");
        COIN_IDS.put("DOGE", "dogecoin");
        COIN_IDS.put("XRP", "ripple");
        COIN_IDS.put("ADA", "cardano");
        COIN_IDS.put("LTC", "litecoin");
        COIN_IDS.put("DOT", "polkadot");
        COIN_IDS.put("AVAX", "avalanche-2");
        COIN_IDS.put("LINK", "chainlink");
        COIN_IDS.put("MATIC", "matic-network");
        COIN_IDS.put("SHIB", "shiba-inu");
        COIN_IDS.put("BNB", "binancecoin");
        COIN_IDS.put("TRX", "tron");
        COIN_IDS.put("XLM", "stellar");
        COIN_IDS.put("XMR", "monero");
        COIN_IDS.put("UNI", "uniswap");
        COIN_IDS.put("USDT", "tether");
        COIN_IDS.put("USDC", "usd-coin");
    }

    private static String crypto(Context ctx) {
        try {
            String[] tickers = Prefs.getCryptoCoins(ctx).split(",");
            List<String[]> coins = new ArrayList<>(); // {ticker, coingeckoId}
            StringBuilder ids = new StringBuilder();
            for (String raw : tickers) {
                String t = raw.trim().toUpperCase(Locale.US);
                if (t.isEmpty() || coins.size() >= 4) continue;
                String id = COIN_IDS.get(t);
                if (id == null) id = t.toLowerCase(Locale.US);
                coins.add(new String[] {t, id});
                if (ids.length() > 0) ids.append(",");
                ids.append(id);
            }
            if (coins.isEmpty()) return null;
            String body = get("https://api.coingecko.com/api/v3/simple/price?ids=" + ids
                    + "&vs_currencies=usd&include_24hr_change=true");
            StringBuilder sb = new StringBuilder();
            for (String[] coin : coins) {
                String price = firstGroup("\"" + coin[1] + "\":\\{\"usd\":([0-9.]+)", body);
                if (price == null) continue;
                if (sb.length() > 0) sb.append("\n");
                sb.append(coin[0]).append(" $").append(compact(Double.parseDouble(price)));
                String ch = firstGroup("\"" + coin[1] + "\":\\{[^}]*\"usd_24h_change\":(-?[0-9.]+)", body);
                if (ch != null) {
                    double v = Double.parseDouble(ch);
                    sb.append(" ").append(arrow(v)).append(String.format(Locale.US, "%.1f%%", Math.abs(v)));
                }
            }
            return sb.length() == 0 ? null : sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String calendar(Context ctx) {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Tap gear to enable";
        }
        long now = System.currentTimeMillis();
        Calendar midnight = Calendar.getInstance();
        midnight.add(Calendar.DAY_OF_YEAR, 1);
        midnight.set(Calendar.HOUR_OF_DAY, 0);
        midnight.set(Calendar.MINUTE, 0);
        android.net.Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        android.content.ContentUris.appendId(b, now);
        android.content.ContentUris.appendId(b, midnight.getTimeInMillis());
        try (Cursor c = ctx.getContentResolver().query(b.build(),
                new String[] {CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN},
                CalendarContract.Instances.ALL_DAY + "=0", null,
                CalendarContract.Instances.BEGIN + " ASC LIMIT 1")) {
            if (c != null && c.moveToFirst()) {
                String title = c.getString(0);
                long begin = c.getLong(1);
                String time = new SimpleDateFormat("h:mm a", Locale.US).format(new Date(begin));
                if (title != null && title.length() > 22) title = title.substring(0, 21) + "\u2026";
                return time + "\n" + (title == null ? "(untitled)" : title);
            }
        } catch (Exception ignored) {}
        return "No more events today";
    }

    private static void steps(Context ctx, Callback cb) {
        if (ctx.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            MAIN.post(() -> cb.onData("Tap gear to enable"));
            return;
        }
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        Sensor sensor = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        if (sensor == null) {
            MAIN.post(() -> cb.onData("No step sensor"));
            return;
        }
        sm.registerListener(new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent event) {
                sm.unregisterListener(this);
                long total = (long) event.values[0]; // steps since boot
                android.content.SharedPreferences p =
                        ctx.getSharedPreferences("steps", Context.MODE_PRIVATE);
                String today = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
                long base = p.getLong("base", -1);
                String baseDay = p.getString("day", "");
                if (!today.equals(baseDay) || base < 0 || base > total) {
                    p.edit().putString("day", today).putLong("base", total).apply();
                    base = total;
                }
                long steps = total - base;
                String out = String.format(Locale.US, "%,d today", steps);
                synchronized (DATA) {
                    DATA.put("steps", out);
                    AGE.put("steps", System.currentTimeMillis());
                }
                MAIN.post(() -> cb.onData(out));
            }
            @Override public void onAccuracyChanged(Sensor s, int a) {}
        }, sensor, SensorManager.SENSOR_DELAY_NORMAL);
    }

    private static String battery(Context ctx) {
        BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        int pct = bm == null ? -1 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (pct < 0) return null;
        Intent status = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        boolean charging = status != null
                && status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        return pct + "%" + (charging ? " \u26a1 charging" : "");
    }

    private static String sun() throws Exception {
        String[] ll = Weather.latLon();
        if (ll == null) return null;
        String body = get("https://api.open-meteo.com/v1/forecast?latitude=" + ll[0] + "&longitude=" + ll[1]
                + "&daily=sunrise,sunset&forecast_days=1&timezone=auto");
        String rise = firstGroup("\"sunrise\":\\[\"([^\"]+)\"", body);
        String set = firstGroup("\"sunset\":\\[\"([^\"]+)\"", body);
        if (rise == null || set == null) return null;
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
        SimpleDateFormat out = new SimpleDateFormat("h:mm a", Locale.US);
        return "\u2191 " + out.format(in.parse(rise)) + "\n\u2193 " + out.format(in.parse(set));
    }

    private static String aqi() throws Exception {
        String[] ll = Weather.latLon();
        if (ll == null) return null;
        String body = get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + ll[0]
                + "&longitude=" + ll[1] + "&current=us_aqi");
        String aqi = firstGroup("\"us_aqi\":\\s*([0-9.]+)", body);
        if (aqi == null) return null;
        int v = (int) Double.parseDouble(aqi);
        String label = v <= 50 ? "Good" : v <= 100 ? "Moderate" : v <= 150 ? "Unhealthy-ish"
                : v <= 200 ? "Unhealthy" : "Hazardous";
        return "AQI " + v + "\n" + label;
    }

    private static String moon() {
        // Days since a known new moon (2000-01-06 18:14 UTC), mod synodic month.
        double days = (System.currentTimeMillis() / 1000.0 - 947182440.0) / 86400.0;
        double phase = days % 29.530588853;
        if (phase < 0) phase += 29.530588853;
        String[] names = {"New moon", "Waxing crescent", "First quarter", "Waxing gibbous",
                "Full moon", "Waning gibbous", "Last quarter", "Waning crescent"};
        String[] emoji = {"\ud83c\udf11", "\ud83c\udf12", "\ud83c\udf13", "\ud83c\udf14",
                "\ud83c\udf15", "\ud83c\udf16", "\ud83c\udf17", "\ud83c\udf18"};
        int idx = (int) Math.floor((phase / 29.530588853) * 8 + 0.5) % 8;
        return emoji[idx] + " " + names[idx];
    }

    private static String onThisDay() {
        try {
            Calendar now = Calendar.getInstance();
            String url = String.format(Locale.US,
                    "https://en.wikipedia.org/api/rest_v1/feed/onthisday/events/%d/%d",
                    now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH));
            String body = get(url);
            String year = firstGroup("\"year\":\\s*([0-9]+)", body);
            String text = firstGroup("\"text\":\\s*\"([^\"]+)\"", body);
            if (text == null) return null;
            if (text.length() > 46) text = text.substring(0, 45) + "\u2026";
            return (year != null ? year + ": " : "") + text;
        } catch (Exception e) {
            return null;
        }
    }

    // --- helpers ---

    private static String arrow(double pct) { return pct >= 0 ? "\u25b2" : "\u25bc"; }

    private static String compact(double v) {
        if (v >= 1000) return String.format(Locale.US, "%,.0f", v);
        return String.format(Locale.US, "%.0f", v);
    }

    /** Extracts a JSON array's raw elements: "key":[a,b,c]. */
    private static String[] jsonArray(String body, String key) {
        Matcher m = Pattern.compile("\"" + key + "\":\\[([^\\]]*)\\]").matcher(body);
        if (!m.find()) return null;
        String inner = m.group(1);
        return inner.isEmpty() ? new String[0] : inner.split(",");
    }

    private static String get(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) FreeFeed");
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setInstanceFollowRedirects(true);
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
