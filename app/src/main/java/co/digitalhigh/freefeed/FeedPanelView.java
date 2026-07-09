package co.digitalhigh.freefeed;

import android.content.Context;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.AnimationSet;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LayoutAnimationController;
import android.view.animation.TranslateAnimation;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Scrollable news feed rendered inside the Lawnchair minus-one overlay window. */
public class FeedPanelView extends FrameLayout {
    private static final String CHIP_ALL = "All";
    private static final String CHIP_SAVED = "\u2605 Saved";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<NewsItem> allItems = new ArrayList<>();
    private final List<NewsItem> items = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private final Palette pal;
    private final SwipeRefreshLayout swipe;
    private final ListView list;
    private final ProgressBar progress;
    private final TextView empty;
    private TextView greetingView, dateView;
    private LinearLayout chipsRow, tilesRow;
    private HorizontalScrollView hourlyScroll;
    private String selectedChip = CHIP_ALL;
    private boolean loadedOnce;

    public FeedPanelView(Context ctx) {
        super(ctx);
        pal = Palette.of(ctx);
        setBackgroundColor(pal.windowBg);
        ArticleResolver.init(ctx);

        list = new ListView(ctx);
        list.setDivider(null);
        list.setDividerHeight(dp(10));
        list.setPadding(dp(10), statusBarHeight() + dp(6), dp(10), dp(24));
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.addHeaderView(buildHeader(), null, false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            int i = pos - list.getHeaderViewsCount();
            if (i >= 0 && i < items.size()) open(items.get(i));
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            int i = pos - list.getHeaderViewsCount();
            if (i >= 0 && i < items.size()) { showActions(v, items.get(i)); return true; }
            return false;
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {}
            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                prefetchAhead(first + visible - list.getHeaderViewsCount(), 8);
            }
        });

        // Cards drift up and fade in when the feed (re)loads.
        AnimationSet entrance = new AnimationSet(true);
        entrance.addAnimation(new AlphaAnimation(0f, 1f));
        entrance.addAnimation(new TranslateAnimation(
                Animation.ABSOLUTE, 0, Animation.ABSOLUTE, 0,
                Animation.ABSOLUTE, dp(28), Animation.ABSOLUTE, 0));
        entrance.setDuration(280);
        entrance.setInterpolator(new DecelerateInterpolator());
        list.setLayoutAnimation(new LayoutAnimationController(entrance, 0.06f));

        swipe = new SwipeRefreshLayout(ctx);
        swipe.addView(list, new ViewGroup.LayoutParams(-1, -1));
        swipe.setColorSchemeColors(pal.accent);
        swipe.setProgressBackgroundColorSchemeColor(pal.cardBg);
        swipe.setOnRefreshListener(() -> ensureLoaded(true));
        addView(swipe, new LayoutParams(-1, -1));

        progress = new ProgressBar(ctx);
        LayoutParams pl = new LayoutParams(dp(48), dp(48));
        pl.gravity = Gravity.CENTER;
        addView(progress, pl);

        empty = new TextView(ctx);
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(pal.textSecondary);
        empty.setVisibility(GONE);
        LayoutParams el = new LayoutParams(dp(260), -2);
        el.gravity = Gravity.CENTER;
        addView(empty, el);
    }

    // --- header: greeting, date, tiles, settings, topic chips ---

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(28);
    }

    private View buildHeader() {
        Context ctx = getContext();
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(8), dp(12), dp(8), dp(14));

        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        greetingView = new TextView(ctx);
        greetingView.setTextSize(26);
        greetingView.setTextColor(pal.textPrimary);
        greetingView.setTypeface(greetingView.getTypeface(), Typeface.BOLD);
        titles.addView(greetingView);
        dateView = new TextView(ctx);
        dateView.setTextSize(13);
        dateView.setTextColor(pal.textSecondary);
        titles.addView(dateView);
        topRow.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        TextView gear = pill("\u2699\ufe0f");
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-2, -2);
        gp.leftMargin = dp(8);
        gear.setOnClickListener(v -> openSettings());
        topRow.addView(gear, gp);

        header.addView(topRow);

        // Glanceable tiles (weather, markets, crypto, ...). Long-press to configure.
        HorizontalScrollView tilesScroll = new HorizontalScrollView(ctx);
        tilesScroll.setHorizontalScrollBarEnabled(false);
        tilesRow = new LinearLayout(ctx);
        tilesRow.setOrientation(LinearLayout.HORIZONTAL);
        tilesScroll.addView(tilesRow);
        LinearLayout.LayoutParams ts = new LinearLayout.LayoutParams(-1, -2);
        ts.topMargin = dp(14);
        header.addView(tilesScroll, ts);

        // Inline hourly forecast, toggled by the weather tile.
        hourlyScroll = new HorizontalScrollView(ctx);
        hourlyScroll.setHorizontalScrollBarEnabled(false);
        hourlyScroll.setVisibility(GONE);
        LinearLayout.LayoutParams hs = new LinearLayout.LayoutParams(-1, -2);
        hs.topMargin = dp(10);
        header.addView(hourlyScroll, hs);

        HorizontalScrollView chipsScroll = new HorizontalScrollView(ctx);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(ctx);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsScroll.addView(chipsRow);
        LinearLayout.LayoutParams cs = new LinearLayout.LayoutParams(-1, -2);
        cs.topMargin = dp(12);
        header.addView(chipsScroll, cs);

        refreshHeader();
        return header;
    }

    /**
     * Show the settings menu as a dialog attached to the overlay window itself,
     * so the feed stays visible underneath — no jump to MainActivity.
     */
    private void openSettings() {
        SettingsMenu.show(new SettingsMenu.Host() {
            @Override public Context context() {
                return new ContextThemeWrapper(getContext(), pal.dark
                        ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
            }

            @Override public void show(android.app.AlertDialog dialog) {
                Window w = dialog.getWindow();
                WindowManager.LayoutParams lp = w.getAttributes();
                // Attach as a sub-window of the overlay so a service context can show it.
                lp.token = getWindowToken();
                lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG;
                w.setAttributes(lp);
                try {
                    dialog.show();
                } catch (Exception e) {
                    // Window token rejected — fall back to the standalone activity.
                    Intent i = new Intent(getContext(), MainActivity.class);
                    i.putExtra("open_settings", true);
                    Launch.start(getContext(), i);
                }
            }

            @Override public void onFeedChanged() { ensureLoaded(true); }

            @Override public void onHeaderChanged() { refreshHeader(); }

            @Override public void requestPermissions(List<String> perms) {
                // Permission prompts need an activity; bounce through MainActivity.
                Intent i = new Intent(getContext(), MainActivity.class);
                i.putExtra("request_perms", perms.toArray(new String[0]));
                Launch.start(getContext(), i);
            }
        });
    }

    private void rebuildTiles() {
        tilesRow.removeAllViews();
        List<String> enabled = Prefs.getTiles(getContext());
        for (String id : enabled) {
            View tile = buildTile(id);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            tilesRow.addView(tile, lp);
        }
    }

    private View buildTile(String id) {
        Context ctx = getContext();
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pal.cardBg);
        bg.setCornerRadius(dp(16));
        tile.setBackground(bg);
        tile.setPadding(dp(14), dp(10), dp(14), dp(10));
        tile.setMinimumWidth(dp(110));

        TextView label = new TextView(ctx);
        label.setText(Tiles.icon(id) + " " + Tiles.title(id));
        label.setTextSize(11);
        label.setTextColor(pal.textSecondary);
        tile.addView(label);

        TextView value = new TextView(ctx);
        value.setText("\u2026");
        value.setTextSize(14);
        value.setTextColor(pal.textPrimary);
        value.setTypeface(value.getTypeface(), Typeface.BOLD);
        value.setMaxLines(2);
        tile.addView(value);

        tile.setOnClickListener(v -> {
            if ("weather".equals(id)) toggleHourly();
            else if ("calendar".equals(id) && value.getText().toString().contains("enable")) openSettings();
            else if ("steps".equals(id) && value.getText().toString().contains("enable")) openSettings();
            else Tiles.tap(getContext(), id);
        });
        tile.setOnLongClickListener(v -> { openSettings(); return true; });

        Tiles.fetch(ctx, id, value::setText);
        return tile;
    }

    private void toggleHourly() {
        if (hourlyScroll.getVisibility() == VISIBLE) {
            hourlyScroll.setVisibility(GONE);
            return;
        }
        hourlyScroll.setVisibility(VISIBLE);
        if (hourlyScroll.getChildCount() > 0) return;
        Tiles.hourly(data -> {
            hourlyScroll.removeAllViews();
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String entry : data.split("\\|")) {
                String[] parts = entry.split("\n", 2);
                LinearLayout cell = new LinearLayout(getContext());
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(pal.cardBg);
                bg.setCornerRadius(dp(14));
                cell.setBackground(bg);
                cell.setPadding(dp(12), dp(8), dp(12), dp(8));
                TextView hour = new TextView(getContext());
                hour.setText(parts[0]);
                hour.setTextSize(11);
                hour.setTextColor(pal.textSecondary);
                cell.addView(hour);
                TextView temp = new TextView(getContext());
                temp.setText(parts.length > 1 ? parts[1] : "");
                temp.setTextSize(13);
                temp.setTextColor(pal.textPrimary);
                temp.setTypeface(temp.getTypeface(), Typeface.BOLD);
                cell.addView(temp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = dp(6);
                row.addView(cell, lp);
            }
            hourlyScroll.addView(row);
        });
    }

    private TextView pill(String text) {
        TextView t = new TextView(getContext());
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(pal.textPrimary);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pal.cardBg);
        bg.setCornerRadius(dp(20));
        t.setBackground(bg);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        return t;
    }

    private void refreshHeader() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greeting = hour < 5 ? "Up late?"
                : hour < 12 ? "Good morning"
                : hour < 17 ? "Good afternoon"
                : "Good evening";
        greetingView.setText(greeting);
        dateView.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(new Date()));
        rebuildTiles();
        rebuildChips();
    }

    private void rebuildChips() {
        chipsRow.removeAllViews();
        List<String> labels = new ArrayList<>();
        labels.add(CHIP_ALL);
        labels.add(CHIP_SAVED);
        labels.addAll(Prefs.getTopics(getContext()));
        for (String label : labels) {
            TextView chip = pill(label);
            styleChip(chip, label.equals(selectedChip));
            chip.setOnClickListener(v -> {
                selectedChip = label;
                for (int i = 0; i < chipsRow.getChildCount(); i++) {
                    TextView c = (TextView) chipsRow.getChildAt(i);
                    styleChip(c, c.getText().toString().equals(selectedChip));
                }
                applyChipFilter();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chipsRow.addView(chip, lp);
        }
    }

    private void styleChip(TextView chip, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        if (selected) {
            bg.setColor(pal.dark ? 0xff394457 : 0xffd3e3fd);
            chip.setTextColor(pal.dark ? 0xffc2e7ff : 0xff0b57d0);
            chip.setTypeface(null, Typeface.BOLD);
        } else {
            bg.setColor(pal.cardBg);
            chip.setTextColor(pal.textSecondary);
            chip.setTypeface(null, Typeface.NORMAL);
        }
        chip.setBackground(bg);
    }

    private void applyChipFilter() {
        items.clear();
        for (NewsItem n : allItems) {
            if (CHIP_ALL.equals(selectedChip)) items.add(n);
            else if (CHIP_SAVED.equals(selectedChip)) { if (Prefs.isSaved(getContext(), n.link)) items.add(n); }
            else if (selectedChip.equals(n.topic)) items.add(n);
        }
        adapter.notifyDataSetChanged();
        if (items.isEmpty() && loadedOnce && progress.getVisibility() != VISIBLE) {
            empty.setVisibility(VISIBLE);
            empty.setText(CHIP_SAVED.equals(selectedChip)
                    ? "Nothing saved yet. Long-press a story to save it."
                    : "No stories here right now.");
        } else {
            empty.setVisibility(GONE);
        }
        prefetchAhead(0, 10);
    }

    // --- data ---

    /** Load once; call again with force=true to refresh (e.g., pull-down). */
    public void ensureLoaded(boolean force) {
        if (loadedOnce && !force) return;
        boolean firstLoad = !loadedOnce;
        loadedOnce = true;
        if (firstLoad) progress.setVisibility(VISIBLE);
        empty.setVisibility(GONE);
        final Context ctx = getContext();
        final List<String> patterns = BlockStore.getPatterns(ctx);
        final List<String> topics = Prefs.getTopics(ctx);
        io.execute(() -> {
            final List<NewsItem> loaded = NewsRepository.load(ctx, patterns, topics);
            post(() -> {
                allItems.clear();
                allItems.addAll(loaded);
                progress.setVisibility(GONE);
                swipe.setRefreshing(false);
                refreshHeader();
                list.scheduleLayoutAnimation();
                applyChipFilter();
                if (allItems.isEmpty()) {
                    empty.setVisibility(VISIBLE);
                    empty.setText("No news loaded. Check your connection.");
                }
                resolveEntireFeed();
            });
        });
    }

    /**
     * Eagerly resolve every article and warm every image right after load, in
     * feed order, so scrolling never waits on the network. The resolver pool
     * throttles concurrency and its persistent cache makes repeat loads free.
     */
    private void resolveEntireFeed() {
        for (NewsItem it : allItems) {
            if (!it.sourceUrl.isEmpty()) ImageLoader.prefetch(ImageLoader.faviconUrl(it.sourceUrl));
            if (it.imageUrl != null) {
                ImageLoader.prefetch(it.imageUrl);
            } else {
                ArticleResolver.resolve(it.link, (publisherUrl, imageUrl) ->
                        ImageLoader.prefetch(imageUrl));
            }
        }
    }

    /** Warm image caches for items about to scroll in. */
    private void prefetchAhead(int from, int count) {
        int start = Math.max(0, from);
        int end = Math.min(items.size(), start + count);
        for (int i = start; i < end; i++) {
            NewsItem it = items.get(i);
            if (!it.sourceUrl.isEmpty()) ImageLoader.prefetch(ImageLoader.faviconUrl(it.sourceUrl));
            if (it.imageUrl != null) {
                ImageLoader.prefetch(it.imageUrl);
            } else {
                ArticleResolver.resolve(it.link, (publisherUrl, imageUrl) ->
                        ImageLoader.prefetch(imageUrl));
            }
        }
    }

    // --- actions ---

    private void open(NewsItem item) {
        Launch.view(getContext(), item.link);
    }

    private void showActions(View anchor, NewsItem item) {
        boolean saved = Prefs.isSaved(getContext(), item.link);
        PopupMenu menu = new PopupMenu(getContext(), anchor);
        menu.getMenu().add(0, 1, 0, saved ? "\u2605 Unsave" : "\u2606 Save");
        menu.getMenu().add(0, 2, 1, "\u21aa Share");
        menu.getMenu().add(0, 3, 2, "\u2298 Hide " + item.sourceName);
        menu.setOnMenuItemClickListener(mi -> {
            switch (mi.getItemId()) {
                case 1:
                    Prefs.toggleSaved(getContext(), item.link);
                    if (CHIP_SAVED.equals(selectedChip)) applyChipFilter();
                    return true;
                case 2:
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, item.title + "\n" + item.link);
                    Launch.start(getContext(), Intent.createChooser(send, "Share"));
                    return true;
                case 3:
                    List<String> patterns = new ArrayList<>(BlockStore.getPatterns(getContext()));
                    String pattern = !item.sourceName.isEmpty() ? item.sourceName.toLowerCase() : item.sourceUrl;
                    if (!patterns.contains(pattern)) patterns.add(pattern);
                    BlockStore.savePatterns(getContext(), patterns);
                    allItems.removeIf(n -> n.sourceName.equalsIgnoreCase(item.sourceName));
                    applyChipFilter();
                    return true;
            }
            return false;
        });
        menu.show();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    // --- cards ---

    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return position == 0 ? 0 : 1; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            boolean lead = position == 0;
            Holder h;
            if (convertView != null && convertView.getTag() instanceof Holder) {
                h = (Holder) convertView.getTag();
            } else {
                convertView = buildCard(lead);
                h = (Holder) convertView.getTag();
            }
            NewsItem item = items.get(position);
            h.link = item.link;
            h.headline.setText(item.title);
            h.meta.setText(buildMeta(item));
            ImageLoader.load(item.sourceUrl.isEmpty() ? null : ImageLoader.faviconUrl(item.sourceUrl), h.favicon);
            h.hero.setVisibility(GONE);
            h.hero.setImageBitmap(null);
            final Holder fh = h;
            if (item.imageUrl != null) {
                // Thumbnail came with the feed — show it immediately.
                h.hero.setVisibility(VISIBLE);
                ImageLoader.load(item.imageUrl, h.hero);
            } else {
                ArticleResolver.resolve(item.link, true, (publisherUrl, imageUrl) -> {
                    if (!item.link.equals(fh.link) || imageUrl == null) return;
                    fh.hero.setVisibility(VISIBLE);
                    ImageLoader.load(imageUrl, fh.hero);
                });
            }
            return convertView;
        }
    }

    private CharSequence buildMeta(NewsItem item) {
        String when = item.pubDateMs > 0 ? DateUtils.getRelativeTimeSpanString(item.pubDateMs).toString() : "";
        String meta = item.sourceName;
        if (!when.isEmpty()) meta = meta.isEmpty() ? when : item.sourceName + "  \u00b7  " + when;
        boolean fresh = item.pubDateMs > 0 && System.currentTimeMillis() - item.pubDateMs < 60 * 60 * 1000;
        if (!fresh) return meta;
        SpannableString s = new SpannableString("\u25cf " + meta);
        s.setSpan(new ForegroundColorSpan(pal.accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    private static class Holder { ImageView favicon, hero; TextView headline, meta; String link; }

    private View buildCard(boolean lead) {
        Context ctx = getContext();
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pal.cardBg);
        bg.setCornerRadius(dp(16));
        card.setBackground(bg);
        card.setElevation(dp(2));
        int pad = dp(16);
        card.setPadding(pad, pad, pad, pad);
        try {
            TypedValue tv = new TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            card.setForeground(ctx.getDrawable(tv.resourceId));
        } catch (Exception ignored) {}

        ImageView hero = new ImageView(ctx);
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
            }
        });
        hero.setClipToOutline(true);
        hero.setVisibility(GONE);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView favicon = new ImageView(ctx);
        favicon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        favicon.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        favicon.setClipToOutline(true);
        favicon.setBackgroundColor(pal.faviconBg);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(dp(24), dp(24));
        fp.rightMargin = dp(10);
        top.addView(favicon, fp);

        TextView meta = new TextView(ctx);
        meta.setTextSize(13);
        meta.setTextColor(pal.textSecondary);
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));

        TextView headline = new TextView(ctx);
        headline.setTextSize(lead ? 22 : 18);
        headline.setTextColor(pal.textPrimary);
        headline.setLineSpacing(dp(2), 1f);
        headline.setTypeface(headline.getTypeface(), Typeface.BOLD);

        if (lead) {
            // Lead story: full-bleed image on top, then source row, then headline.
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(210));
            hp.bottomMargin = dp(12);
            card.addView(hero, hp);
            card.addView(top);
            headline.setPadding(0, dp(8), 0, 0);
            card.addView(headline);
        } else {
            card.addView(top);
            headline.setPadding(0, dp(10), 0, 0);
            card.addView(headline);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(180));
            hp.topMargin = dp(12);
            card.addView(hero, hp);
        }

        Holder h = new Holder();
        h.favicon = favicon; h.headline = headline; h.meta = meta; h.hero = hero;
        card.setTag(h);
        return card;
    }
}
