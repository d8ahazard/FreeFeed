package co.digitalhigh.freefeed;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.*;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<NewsItem> items = new ArrayList<>();
    private FeedAdapter adapter;
    private Palette pal;
    private SwipeRefreshLayout swipe;
    private ProgressBar progress;
    private TextView empty;
    private boolean savedOnly;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        pal = Palette.of(this);
        ArticleResolver.init(this);

        getWindow().setStatusBarColor(pal.dark ? pal.windowBg : 0xff0d47a1);
        if (pal.dark) {
            getWindow().getDecorView().setSystemUiVisibility(0);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pal.windowBg);

        root.addView(buildBar());

        FrameLayout content = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(10));
        list.setPadding(dp(10), dp(10), dp(10), dp(24));
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        adapter = new FeedAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> openArticle(items.get(position)));

        swipe = new SwipeRefreshLayout(this);
        swipe.addView(list, new ViewGroup.LayoutParams(-1, -1));
        swipe.setColorSchemeColors(pal.accent);
        swipe.setProgressBackgroundColorSchemeColor(pal.cardBg);
        swipe.setOnRefreshListener(this::reload);
        content.addView(swipe, new FrameLayout.LayoutParams(-1, -1));

        progress = new ProgressBar(this);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(dp(48), dp(48));
        pl.gravity = Gravity.CENTER;
        content.addView(progress, pl);

        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(pal.textSecondary);
        empty.setVisibility(View.GONE);
        FrameLayout.LayoutParams el = new FrameLayout.LayoutParams(dp(280), -2);
        el.gravity = Gravity.CENTER;
        content.addView(empty, el);

        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        reload();

        if (getIntent().getBooleanExtra("open_settings", false)) showMenu();
        String[] perms = getIntent().getStringArrayExtra("request_perms");
        if (perms != null && perms.length > 0) requestPermissions(perms, 42);
    }

    private View buildBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(pal.dark ? pal.windowBg : 0xff1565c0);
        bar.setPadding(dp(16), dp(14), dp(8), dp(14));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setElevation(pal.dark ? 0 : dp(4));

        TextView title = new TextView(this);
        title.setText("News");
        title.setTextSize(22);
        title.setTextColor(pal.dark ? pal.textPrimary : Color.WHITE);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        bar.addView(iconButton("\u2605", v -> toggleSavedOnly()));   // star: saved
        bar.addView(iconButton("\u2699", v -> showMenu()));           // gear: settings/topics
        bar.addView(iconButton("\u21bb", v -> reload()));             // refresh
        return bar;
    }

    private Button iconButton(String glyph, View.OnClickListener onClick) {
        Button btn = new Button(this);
        btn.setText(glyph);
        btn.setTextSize(20);
        btn.setTextColor(pal.dark ? pal.textPrimary : Color.WHITE);
        btn.setBackgroundColor(0x00000000);
        btn.setPadding(dp(10), 0, dp(10), 0);
        btn.setMinWidth(dp(44));
        btn.setMinimumWidth(dp(44));
        btn.setOnClickListener(onClick);
        return btn;
    }

    /** Settings dialogs live in SettingsMenu, shared with the overlay panel. */
    private final SettingsMenu.Host settingsHost = new SettingsMenu.Host() {
        @Override public android.content.Context context() { return MainActivity.this; }
        @Override public void show(AlertDialog dialog) { dialog.show(); }
        @Override public void onFeedChanged() { reload(); }
        @Override public void onHeaderChanged() {
            Toast.makeText(MainActivity.this, "Saved \u2014 reopen the feed to see changes",
                    Toast.LENGTH_SHORT).show();
        }
        @Override public void requestPermissions(List<String> perms) {
            MainActivity.this.requestPermissions(perms.toArray(new String[0]), 42);
        }
    };

    private void showMenu() {
        SettingsMenu.show(settingsHost);
    }

    private void toggleSavedOnly() {
        savedOnly = !savedOnly;
        Toast.makeText(this, savedOnly ? "Showing saved articles" : "Showing all news", Toast.LENGTH_SHORT).show();
        applyFilterView();
    }

    private final List<NewsItem> allLoaded = new ArrayList<>();

    private void reload() {
        savedOnly = false;
        if (!swipe.isRefreshing()) progress.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        List<String> patterns = BlockStore.getPatterns(this);
        List<String> topics = Prefs.getTopics(this);
        io.execute(() -> {
            final List<NewsItem> loaded = NewsRepository.load(this, patterns, topics);
            runOnUiThread(() -> {
                allLoaded.clear();
                allLoaded.addAll(loaded);
                progress.setVisibility(View.GONE);
                swipe.setRefreshing(false);
                applyFilterView();
            });
        });
    }

    private void applyFilterView() {
        items.clear();
        if (savedOnly) {
            for (NewsItem n : allLoaded) if (Prefs.isSaved(this, n.link)) items.add(n);
        } else {
            items.addAll(allLoaded);
        }
        adapter.notifyDataSetChanged();
        if (items.isEmpty()) {
            empty.setVisibility(View.VISIBLE);
            empty.setText(savedOnly ? "No saved articles yet. Tap the star on a story to save it."
                    : "No news loaded. Check your connection and tap refresh.");
        } else {
            empty.setVisibility(View.GONE);
        }
    }

    private void openArticle(NewsItem item) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.link))); }
        catch (Exception e) { Toast.makeText(this, "Couldn't open article", Toast.LENGTH_SHORT).show(); }
    }

    private void shareArticle(NewsItem item) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, item.title + "\n" + item.link);
        startActivity(Intent.createChooser(i, "Share"));
    }

    private void hideSource(NewsItem item) {
        String token = !item.sourceUrl.isEmpty() ? ImageLoader.faviconUrl(item.sourceUrl) : null;
        String pattern = !item.sourceName.isEmpty() ? item.sourceName.toLowerCase() : item.sourceUrl;
        List<String> patterns = new ArrayList<>(BlockStore.getPatterns(this));
        if (!patterns.contains(pattern)) patterns.add(pattern);
        BlockStore.savePatterns(this, patterns);
        Toast.makeText(this, "Hidden: " + item.sourceName, Toast.LENGTH_SHORT).show();
        allLoaded.removeIf(n -> n.sourceName.equalsIgnoreCase(item.sourceName));
        applyFilterView();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private class FeedAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView != null && convertView.getTag() instanceof Holder) {
                h = (Holder) convertView.getTag();
            } else {
                convertView = buildCard();
                h = (Holder) convertView.getTag();
            }
            NewsItem item = items.get(position);

            h.headline.setText(item.title);
            String when = item.pubDateMs > 0 ? DateUtils.getRelativeTimeSpanString(item.pubDateMs).toString() : "";
            String meta = item.sourceName;
            if (!when.isEmpty()) meta = meta.isEmpty() ? when : item.sourceName + "  \u00b7  " + when;
            h.meta.setText(meta);
            ImageLoader.load(item.sourceUrl.isEmpty() ? null : ImageLoader.faviconUrl(item.sourceUrl), h.favicon);

            h.link = item.link;
            h.hero.setVisibility(View.GONE);
            h.hero.setImageBitmap(null);
            final Holder fh = h;
            if (item.imageUrl != null) {
                h.hero.setVisibility(View.VISIBLE);
                ImageLoader.load(item.imageUrl, h.hero);
            } else {
                ArticleResolver.resolve(item.link, true, (publisherUrl, imageUrl) -> {
                    if (!item.link.equals(fh.link) || imageUrl == null) return;
                    fh.hero.setVisibility(View.VISIBLE);
                    ImageLoader.load(imageUrl, fh.hero);
                });
            }

            boolean saved = Prefs.isSaved(MainActivity.this, item.link);
            h.save.setText(saved ? "\u2605 Saved" : "\u2606 Save");
            h.save.setTextColor(saved ? pal.accent : pal.textSecondary);
            h.save.setOnClickListener(v -> {
                Prefs.toggleSaved(MainActivity.this, item.link);
                boolean now = Prefs.isSaved(MainActivity.this, item.link);
                h.save.setText(now ? "\u2605 Saved" : "\u2606 Save");
                h.save.setTextColor(now ? pal.accent : pal.textSecondary);
                if (savedOnly && !now) applyFilterView();
            });
            h.share.setOnClickListener(v -> shareArticle(item));
            h.hide.setOnClickListener(v -> hideSource(item));
            return convertView;
        }
    }

    private static class Holder {
        ImageView favicon, hero;
        TextView headline, meta, save, share, hide;
        String link;
    }

    private View buildCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pal.cardBg);
        bg.setCornerRadius(dp(16));
        card.setBackground(bg);
        card.setElevation(dp(2));
        int pad = dp(16);
        card.setPadding(pad, pad, pad, dp(6));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView favicon = new ImageView(this);
        favicon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        favicon.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        favicon.setClipToOutline(true);
        favicon.setBackgroundColor(pal.faviconBg);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(dp(32), dp(32));
        fp.rightMargin = dp(12);
        top.addView(favicon, fp);

        TextView meta = new TextView(this);
        meta.setTextSize(13);
        meta.setTextColor(pal.textSecondary);
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top);

        TextView headline = new TextView(this);
        headline.setTextSize(18);
        headline.setTextColor(pal.textPrimary);
        headline.setLineSpacing(dp(2), 1f);
        headline.setPadding(0, dp(10), 0, dp(10));
        headline.setTypeface(headline.getTypeface(), android.graphics.Typeface.BOLD);
        card.addView(headline);

        ImageView hero = new ImageView(this);
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
            }
        });
        hero.setClipToOutline(true);
        hero.setVisibility(View.GONE);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(180));
        hp.bottomMargin = dp(10);
        card.addView(hero, hp);

        View divider = new View(this);
        divider.setBackgroundColor(pal.divider);
        card.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView save = actionButton("\u2606 Save");
        TextView share = actionButton("\u21aa Share");
        TextView hide = actionButton("\u2298 Hide");
        actions.addView(save);
        actions.addView(share);
        actions.addView(hide);
        card.addView(actions);

        Holder h = new Holder();
        h.favicon = favicon; h.headline = headline; h.meta = meta; h.hero = hero;
        h.save = save; h.share = share; h.hide = hide;
        card.setTag(h);
        return card;
    }

    private TextView actionButton(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(pal.textSecondary);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(12), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        t.setLayoutParams(lp);
        t.setClickable(true);
        return t;
    }
}
