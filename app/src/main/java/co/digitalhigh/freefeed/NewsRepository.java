package co.digitalhigh.freefeed;

import android.util.Log;
import android.util.Xml;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.xmlpull.v1.XmlPullParser;

/**
 * Fetches news directly from major publishers' own RSS feeds — no Google
 * middleman anywhere. Links are the real article URLs (they just open), and
 * thumbnails come straight from each feed's media:content/media:thumbnail
 * tags, so images are available the instant the feed parses. No decode
 * endpoints, no rate limits, no redirects that break on WiFi.
 */
public final class NewsRepository {
    private static final String TAG = "FreeFeed";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 FreeFeed";

    /** Topic -> publisher feeds. All chosen for reliable media tags in the XML. */
    public static final LinkedHashMap<String, String[]> FEEDS = new LinkedHashMap<>();
    static {
        FEEDS.put("Top", new String[] {
                "https://feeds.bbci.co.uk/news/rss.xml",
                "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml",
                "https://www.theguardian.com/international/rss",
        });
        FEEDS.put("World", new String[] {
                "https://feeds.bbci.co.uk/news/world/rss.xml",
                "https://rss.nytimes.com/services/xml/rss/nyt/World.xml",
                "https://www.theguardian.com/world/rss",
        });
        FEEDS.put("Nation", new String[] {
                "https://rss.nytimes.com/services/xml/rss/nyt/US.xml",
                "https://www.theguardian.com/us-news/rss",
        });
        FEEDS.put("Business", new String[] {
                "https://rss.nytimes.com/services/xml/rss/nyt/Business.xml",
                "https://feeds.content.dowjones.io/public/rss/RSSWorldNews",
                "https://www.theguardian.com/uk/business/rss",
        });
        FEEDS.put("Technology", new String[] {
                "https://rss.nytimes.com/services/xml/rss/nyt/Technology.xml",
                "https://feeds.arstechnica.com/arstechnica/index",
                "https://www.theguardian.com/uk/technology/rss",
        });
        FEEDS.put("Science", new String[] {
                "https://rss.nytimes.com/services/xml/rss/nyt/Science.xml",
                "https://www.theguardian.com/science/rss",
                "https://feeds.bbci.co.uk/news/science_and_environment/rss.xml",
        });
        FEEDS.put("Health", new String[] {
                "https://rss.nytimes.com/services/xml/rss/nyt/Health.xml",
                "https://feeds.bbci.co.uk/news/health/rss.xml",
        });
        FEEDS.put("Politics", new String[] {
                "https://rss.nytimes.com/services/xml/rss/nyt/Politics.xml",
                "https://www.theguardian.com/us-news/us-politics/rss",
        });
        FEEDS.put("Sports", new String[] {
                "https://feeds.bbci.co.uk/sport/rss.xml",
                "https://www.theguardian.com/uk/sport/rss",
        });
        FEEDS.put("Entertainment", new String[] {
                "https://www.theguardian.com/uk/culture/rss",
                "https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml",
        });
    }

    /** Feed URL -> {display name, site URL} for favicons and "Hide source". */
    private static final Map<String, String[]> SOURCE_INFO = new HashMap<>();
    static {
        SOURCE_INFO.put("bbci.co.uk", new String[] {"BBC News", "https://www.bbc.com"});
        SOURCE_INFO.put("nytimes.com", new String[] {"The New York Times", "https://www.nytimes.com"});
        SOURCE_INFO.put("theguardian.com", new String[] {"The Guardian", "https://www.theguardian.com"});
        SOURCE_INFO.put("dowjones.io", new String[] {"The Wall Street Journal", "https://www.wsj.com"});
        SOURCE_INFO.put("arstechnica.com", new String[] {"Ars Technica", "https://arstechnica.com"});
    }

    private static String[] sourceInfo(String feedUrl) {
        for (Map.Entry<String, String[]> e : SOURCE_INFO.entrySet()) {
            if (feedUrl.contains(e.getKey())) return e.getValue();
        }
        return new String[] {"", ""};
    }

    private NewsRepository() {}

    /** Fetch and merge the given topics, filtered by the blocklist. Runs on caller's thread. */
    public static List<NewsItem> load(android.content.Context ctx, List<String> patterns,
                                      List<String> topics) {
        // Fan out across all feeds in parallel; a slow publisher shouldn't stall the world.
        List<String[]> jobs = new ArrayList<>(); // {topic, url}
        for (String topic : topics) {
            String[] urls = FEEDS.get(topic);
            if (urls == null) continue;
            for (String url : urls) jobs.add(new String[] {topic, url});
        }
        // User-added feeds: each one is its own topic.
        for (String[] custom : Prefs.getCustomFeeds(ctx)) {
            if (topics.contains(custom[0])) jobs.add(new String[] {custom[0], custom[1]});
        }
        Map<String, NewsItem> byLink = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(8, Math.max(1, jobs.size())));
        CountDownLatch done = new CountDownLatch(jobs.size());
        for (String[] job : jobs) {
            pool.execute(() -> {
                try {
                    for (NewsItem item : parse(fetch(job[1]), job[0], sourceInfo(job[1]))) {
                        if (BlockStore.firstMatch(item.sourceName + "\n" + item.sourceUrl
                                + "\n" + item.title, patterns) != null) continue;
                        byLink.putIfAbsent(dedupeKey(item), item);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "feed failed: " + job[1] + " -> " + e);
                } finally {
                    done.countDown();
                }
            });
        }
        try { done.await(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        pool.shutdownNow();

        List<NewsItem> out = new ArrayList<>(byLink.values());
        Collections.sort(out, (a, b) -> Long.compare(b.pubDateMs, a.pubDateMs));
        return out;
    }

    /** Same story sometimes appears in multiple sections; dedupe on the link. */
    private static String dedupeKey(NewsItem item) {
        return item.link;
    }

    private static InputStream fetch(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestProperty("User-Agent", UA);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        return c.getInputStream();
    }

    private static final SimpleDateFormat RFC822 =
            new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
    private static final SimpleDateFormat ISO8601 =
            new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);

    private static List<NewsItem> parse(InputStream in, String topic, String[] source)
            throws Exception {
        List<NewsItem> items = new ArrayList<>();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(in, null);

            String title = null, link = null, pubDate = null, image = null;
            int imageWidth = -1;
            boolean inItem = false;
            String feedSource = source[0], feedSourceUrl = source[1];
            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = p.getName();
                    if ("item".equals(tag)) {
                        inItem = true;
                        title = link = pubDate = image = null;
                        imageWidth = -1;
                    } else if (!inItem && "title".equals(tag) && feedSource.isEmpty()) {
                        feedSource = cleanSourceName(p.nextText());
                    } else if (!inItem && "link".equals(tag) && feedSourceUrl.isEmpty()) {
                        String t = p.nextText();
                        if (t != null && t.startsWith("http")) feedSourceUrl = t;
                    } else if (inItem && "title".equals(tag)) {
                        title = p.nextText();
                    } else if (inItem && "link".equals(tag)) {
                        link = p.nextText();
                    } else if (inItem && ("pubDate".equals(tag) || "dc:date".equals(tag))) {
                        pubDate = p.nextText();
                    } else if (inItem && ("media:content".equals(tag) || "media:thumbnail".equals(tag)
                            || "enclosure".equals(tag))) {
                        String url = p.getAttributeValue(null, "url");
                        String type = p.getAttributeValue(null, "type");
                        String w = p.getAttributeValue(null, "width");
                        boolean isImage = type == null || type.startsWith("image");
                        if (url != null && url.startsWith("http") && isImage) {
                            int width = -1;
                            try { if (w != null) width = Integer.parseInt(w); } catch (Exception ignored) {}
                            // Keep the widest variant the feed offers.
                            if (image == null || width > imageWidth) {
                                image = url;
                                imageWidth = width;
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG && "item".equals(p.getName())) {
                    inItem = false;
                    if (title != null && link != null && !link.isEmpty()) {
                        items.add(new NewsItem(title.trim(), feedSource, feedSourceUrl,
                                link.trim(), parseDate(pubDate), topic, upscale(image)));
                    }
                }
                event = p.next();
            }
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
        return items;
    }

    /**
     * Request a bigger variant where the URL scheme is known to be unsigned.
     * Guardian URLs carry an HMAC signature over the exact parameters, so they
     * must never be rewritten (we already keep the widest variant the feed
     * offers instead).
     */
    private static String upscale(String url) {
        if (url == null) return null;
        // BBC ichef: .../standard/240/... -> 976-wide variant (unsigned).
        if (url.contains("bbci.co.uk") || url.contains("bbc.co.uk")) {
            return url.replaceAll("/standard/\\d+/", "/standard/976/");
        }
        return url;
    }

    private static String cleanSourceName(String feedTitle) {
        if (feedTitle == null) return "";
        String t = feedTitle.trim();
        // "BBC News" stays; "NYT > World" -> "NYT"; "The Guardian | World news" -> "The Guardian"
        for (String sep : new String[] {" - ", " | ", " > "}) {
            int i = t.indexOf(sep);
            if (i > 0) { t = t.substring(0, i); break; }
        }
        return t.trim();
    }

    private static long parseDate(String s) {
        if (s == null) return 0;
        try { synchronized (RFC822) { return RFC822.parse(s).getTime(); } }
        catch (Exception ignored) {}
        try { synchronized (ISO8601) { return ISO8601.parse(s).getTime(); } }
        catch (Exception ignored) {}
        return 0;
    }
}
