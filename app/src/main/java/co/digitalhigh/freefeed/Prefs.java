package co.digitalhigh.freefeed;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Prefs {
    private static final String PREFS = "feed_prefs";
    private static final String KEY_TOPICS = "topics";
    private static final String KEY_SAVED = "saved_links";
    private static final String KEY_TILES = "tiles";
    private static final String KEY_CUSTOM_FEEDS = "custom_feeds";
    private static final String KEY_STOCKS = "stock_symbols";
    private static final String KEY_CRYPTO = "crypto_coins";
    private static final String DEFAULT_TILES = "weather,stocks,crypto,battery,sun";
    public static final String DEFAULT_STOCKS = "^GSPC,^IXIC,^DJI";
    public static final String DEFAULT_CRYPTO = "BTC,ETH";

    private Prefs() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Selected topics, defaulting to all known feeds on first run. Custom feeds are always shown. */
    public static List<String> getTopics(Context c) {
        Set<String> stored = p(c).getStringSet(KEY_TOPICS, null);
        List<String> out = new ArrayList<>();
        // Preserve the canonical FEEDS order regardless of set iteration order.
        for (String topic : NewsRepository.FEEDS.keySet()) {
            if (stored == null || stored.contains(topic)) out.add(topic);
        }
        for (String[] feed : getCustomFeeds(c)) {
            if (stored == null || stored.contains(feed[0])) out.add(feed[0]);
        }
        if (out.isEmpty()) out.add("Top");
        return out;
    }

    public static void setTopics(Context c, List<String> topics) {
        p(c).edit().putStringSet(KEY_TOPICS, new LinkedHashSet<>(topics)).apply();
    }

    public static Set<String> getSaved(Context c) {
        return new LinkedHashSet<>(p(c).getStringSet(KEY_SAVED, new LinkedHashSet<>()));
    }

    public static boolean isSaved(Context c, String link) {
        return p(c).getStringSet(KEY_SAVED, new LinkedHashSet<>()).contains(link);
    }

    public static void toggleSaved(Context c, String link) {
        Set<String> set = getSaved(c);
        if (!set.remove(link)) set.add(link);
        p(c).edit().putStringSet(KEY_SAVED, set).apply();
    }

    /** Enabled header tiles, in Tiles.ALL order (comma-joined to keep ordering stable). */
    public static List<String> getTiles(Context c) {
        String stored = p(c).getString(KEY_TILES, DEFAULT_TILES);
        List<String> out = new ArrayList<>();
        if (!stored.isEmpty()) {
            for (String id : stored.split(",")) if (!id.isEmpty()) out.add(id);
        }
        return out;
    }

    public static void setTiles(Context c, List<String> tiles) {
        p(c).edit().putString(KEY_TILES, String.join(",", tiles)).apply();
    }

    /** Raw custom feeds text: one "Name | https://feed.url" per line. */
    public static String getCustomFeedsRaw(Context c) {
        return p(c).getString(KEY_CUSTOM_FEEDS, "");
    }

    public static void setCustomFeedsRaw(Context c, String raw) {
        p(c).edit().putString(KEY_CUSTOM_FEEDS, raw == null ? "" : raw).apply();
    }

    /** Parsed custom feeds as {name, url} pairs; malformed lines are skipped. */
    public static List<String[]> getCustomFeeds(Context c) {
        List<String[]> out = new ArrayList<>();
        for (String line : getCustomFeedsRaw(c).split("\n")) {
            int sep = line.indexOf('|');
            if (sep <= 0) continue;
            String name = line.substring(0, sep).trim();
            String url = line.substring(sep + 1).trim();
            if (!name.isEmpty() && url.startsWith("http")) out.add(new String[] {name, url});
        }
        return out;
    }

    /** Comma-separated Yahoo Finance symbols for the Markets tile. */
    public static String getStockSymbols(Context c) {
        String s = p(c).getString(KEY_STOCKS, DEFAULT_STOCKS).trim();
        return s.isEmpty() ? DEFAULT_STOCKS : s;
    }

    public static void setStockSymbols(Context c, String symbols) {
        p(c).edit().putString(KEY_STOCKS, symbols == null ? "" : symbols.trim()).apply();
    }

    /** Comma-separated crypto tickers (BTC,ETH,...) for the Crypto tile. */
    public static String getCryptoCoins(Context c) {
        String s = p(c).getString(KEY_CRYPTO, DEFAULT_CRYPTO).trim();
        return s.isEmpty() ? DEFAULT_CRYPTO : s;
    }

    public static void setCryptoCoins(Context c, String coins) {
        p(c).edit().putString(KEY_CRYPTO, coins == null ? "" : coins.trim()).apply();
    }
}
