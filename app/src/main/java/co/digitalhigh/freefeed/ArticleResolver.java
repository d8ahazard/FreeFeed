package co.digitalhigh.freefeed;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fallback thumbnail scraper. Feed links are already the real publisher URLs;
 * most items carry an image in the feed itself. For the few that don't, this
 * fetches the article page once and scrapes its og:image. Results (including
 * misses) are cached in memory and on disk, and concurrent requests for the
 * same URL are coalesced.
 */
public final class ArticleResolver {
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 FreeFeed";
    private static final int CACHE_VERSION = 3;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** articleUrl -> imageUrl ("" = known miss). */
    private static final LruCache<String, String> CACHE = new LruCache<>(2048);
    private static final Map<String, List<Callback>> PENDING = new HashMap<>();
    private static volatile SharedPreferences disk;

    public interface Callback {
        void onResolved(String publisherUrl, String imageUrl);
    }

    private ArticleResolver() {}

    /** Call once with any context to enable the persistent cache. */
    public static void init(Context ctx) {
        if (disk == null) {
            SharedPreferences p = ctx.getApplicationContext()
                    .getSharedPreferences("article_cache", Context.MODE_PRIVATE);
            if (p.getInt("_v", 0) != CACHE_VERSION) {
                p.edit().clear().putInt("_v", CACHE_VERSION).apply();
            }
            disk = p;
        }
    }

    public static void resolve(String articleUrl, Callback cb) {
        resolve(articleUrl, false, cb);
    }

    /** Scrape og:image for the article; callback on main thread only on a hit. */
    public static void resolve(String articleUrl, boolean urgent, Callback cb) {
        String cached = lookup(articleUrl);
        if (cached != null) {
            if (!cached.isEmpty()) MAIN.post(() -> cb.onResolved(articleUrl, cached));
            return;
        }
        synchronized (PENDING) {
            List<Callback> waiters = PENDING.get(articleUrl);
            if (waiters != null) { waiters.add(cb); return; }
            List<Callback> list = new ArrayList<>();
            list.add(cb);
            PENDING.put(articleUrl, list);
        }
        POOL.execute(() -> {
            String image = "";
            try {
                image = ogImage(get(articleUrl, 400_000));
                if (image == null) image = "";
            } catch (Exception ignored) {}
            store(articleUrl, image);
            List<Callback> waiters;
            synchronized (PENDING) { waiters = PENDING.remove(articleUrl); }
            if (!image.isEmpty() && waiters != null) {
                final String img = image;
                MAIN.post(() -> {
                    for (Callback c : waiters) c.onResolved(articleUrl, img);
                });
            }
        });
    }

    private static String lookup(String url) {
        String mem = CACHE.get(url);
        if (mem != null) return mem;
        SharedPreferences d = disk;
        if (d != null) {
            String stored = d.getString(key(url), null);
            if (stored != null) {
                CACHE.put(url, stored);
                return stored;
            }
        }
        return null;
    }

    private static void store(String url, String image) {
        CACHE.put(url, image);
        SharedPreferences d = disk;
        // Persist hits only; misses retry next session (page may gain metadata).
        if (d != null && !image.isEmpty()) {
            d.edit().putString(key(url), image).apply();
        }
    }

    private static String key(String url) {
        return "a" + url.hashCode();
    }

    private static String ogImage(String html) {
        Matcher m = Pattern.compile(
                "<meta[^>]+(?:property|name)=[\"'](?:og:image|twitter:image)[\"'][^>]*>",
                Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            Matcher c = Pattern.compile("content=[\"']([^\"']+)[\"']").matcher(m.group());
            if (c.find()) {
                String url = c.group(1).replace("&amp;", "&");
                if (url.startsWith("http")) return url;
            }
        }
        return null;
    }

    private static String get(String urlStr, int maxBytes) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestProperty("User-Agent", UA);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int total = 0, n;
            while (total < maxBytes && (n = in.read(chunk)) > 0) {
                buf.write(chunk, 0, n);
                total += n;
            }
            return buf.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
