package co.digitalhigh.freefeed;

public class NewsItem {
    public final String title;
    public final String sourceName;
    public final String sourceUrl;
    public final String link;
    public final long pubDateMs;
    public final String topic;
    /** Thumbnail from the feed's media tags; null when the feed has none. */
    public final String imageUrl;

    public NewsItem(String title, String sourceName, String sourceUrl, String link,
                    long pubDateMs, String topic, String imageUrl) {
        this.title = title;
        this.sourceName = sourceName;
        this.sourceUrl = sourceUrl;
        this.link = link;
        this.pubDateMs = pubDateMs;
        this.topic = topic;
        this.imageUrl = imageUrl;
    }
}
