package co.digitalhigh.freefeed;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny async image loader with an in-memory LRU cache. No third-party deps. */
public final class ImageLoader {
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<String> IN_FLIGHT = Collections.synchronizedSet(new HashSet<>());
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>((int) Math.min(64L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)) {
                @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
            };

    private ImageLoader() {}

    /**
     * Publisher-logo URL via Google's faviconV2 service (hit gstatic directly;
     * the www.google.com/s2 endpoint just 301s here anyway).
     */
    public static String faviconUrl(String sourceUrl) {
        String host = sourceUrl;
        int s = host.indexOf("://");
        if (s >= 0) host = host.substring(s + 3);
        int slash = host.indexOf('/');
        if (slash >= 0) host = host.substring(0, slash);
        if (host.isEmpty()) return null;
        return "https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&size=192&url=https://" + host;
    }

    /** Warm the cache ahead of scroll so images are ready before cards appear. */
    public static void prefetch(String url) {
        if (url == null || CACHE.get(url) != null || !IN_FLIGHT.add(url)) return;
        POOL.execute(() -> {
            try {
                if (CACHE.get(url) == null) {
                    Bitmap b = fetch(url);
                    if (b != null) CACHE.put(url, b);
                }
            } finally {
                IN_FLIGHT.remove(url);
            }
        });
    }

    public static void load(String url, ImageView into) {
        into.animate().cancel();
        into.setAlpha(1f);
        if (url == null) { into.setImageBitmap(null); return; }
        into.setTag(url);
        Bitmap cached = CACHE.get(url);
        if (cached != null) { into.setImageBitmap(cached); return; }
        into.setImageBitmap(null);
        POOL.execute(() -> {
            Bitmap bmp = CACHE.get(url) != null ? CACHE.get(url) : fetch(url);
            if (bmp == null) return;
            CACHE.put(url, bmp);
            MAIN.post(() -> {
                if (url.equals(into.getTag())) {
                    into.setAlpha(0f);
                    into.setImageBitmap(bmp);
                    into.animate().alpha(1f).setDuration(200).start();
                }
            });
        });
    }

    private static Bitmap fetch(String urlStr) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) FreeFeed");
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setInstanceFollowRedirects(true);
            byte[] data;
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                data = buf.toByteArray();
            }
            // Downsample to roughly card width; full-res press photos are
            // 5-10x bigger than needed and would blow the cache.
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            int maxDim = 1200;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / (opts.inSampleSize * 2) >= maxDim) {
                opts.inSampleSize *= 2;
            }
            opts.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
