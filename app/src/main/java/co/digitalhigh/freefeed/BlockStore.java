package co.digitalhigh.freefeed;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class BlockStore {
    private static final String PREFS = "block_store";
    private static final String KEY = "patterns";
    private static final List<String> DEFAULTS = Arrays.asList(
            // Twitter/X. Discover labels these cards just "X", hence the exact-line entries.
            "twitter.com", "x.com", "t.co", "x", "twitter", "x / twitter", "thread reader app",
            // Meta
            "threads.net", "threads.com", "threads", "facebook.com", "facebook", "instagram.com", "instagram",
            // Other social
            "snapchat.com", "snapchat", "tiktok.com", "tiktok", "reddit.com", "reddit",
            "tumblr.com", "tumblr", "bsky.app", "bluesky", "mastodon",
            "truthsocial.com", "truth social",
            // Aggregator sludge that just reposts tweets
            "twitchy.com", "dexerto.com"
    );

    private BlockStore() {}

    public static List<String> getPatterns(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Set<String> stored = prefs.getStringSet(KEY, null);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (stored == null || stored.isEmpty()) out.addAll(DEFAULTS); else out.addAll(stored);
        ArrayList<String> normalized = new ArrayList<>();
        for (String s : out) {
            if (s != null && !s.trim().isEmpty()) normalized.add(s.trim().toLowerCase(Locale.US));
        }
        return normalized;
    }

    public static void savePatterns(Context context, List<String> patterns) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String s : patterns) {
            if (s != null && !s.trim().isEmpty()) set.add(s.trim());
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY, set).apply();
    }

    /**
     * Returns the first matching pattern, or null if the text is clean.
     * Patterns containing a dot or space (domains, phrases) match as substrings.
     * Single-word patterns must match a whole line exactly, so "x" blocks the
     * "X" source label without blocking every card containing the letter x.
     */
    public static String firstMatch(String text, List<String> patterns) {
        if (text == null || text.isEmpty()) return null;
        String hay = text.toLowerCase(Locale.US);
        String[] lines = hay.split("\n");
        for (String p : patterns) {
            if (p.indexOf('.') >= 0 || p.indexOf(' ') >= 0) {
                if (hay.contains(p)) return p;
            } else {
                for (String line : lines) {
                    if (line.trim().equals(p)) return p;
                }
            }
        }
        return null;
    }
}
