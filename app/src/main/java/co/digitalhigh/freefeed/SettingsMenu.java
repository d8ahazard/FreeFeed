package co.digitalhigh.freefeed;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All settings dialogs, shared by MainActivity and the overlay feed panel.
 * The host decides how dialogs get shown (plain activity dialog vs. a
 * sub-window attached to the overlay's window token) and reacts to changes.
 */
public final class SettingsMenu {

    public interface Host {
        /** Themed context to build dialogs with. */
        Context context();
        /** Show the prepared dialog (overlay host retargets its window first). */
        void show(AlertDialog dialog);
        /** Feed contents changed: topics, custom feeds, or blocklist. */
        void onFeedChanged();
        /** Header config changed: tiles or market symbols. */
        void onHeaderChanged();
        /** Ask for runtime permissions (activity host asks directly). */
        void requestPermissions(List<String> perms);
    }

    private SettingsMenu() {}

    public static void show(Host host) {
        String[] opts = {"Choose topics", "Custom feeds", "Header tiles",
                "Markets & crypto symbols", "Edit blocked sources"};
        host.show(new AlertDialog.Builder(host.context())
                .setItems(opts, (d, which) -> {
                    switch (which) {
                        case 0: chooseTopics(host); break;
                        case 1: editCustomFeeds(host); break;
                        case 2: chooseTiles(host); break;
                        case 3: editSymbols(host); break;
                        default: editBlocklist(host); break;
                    }
                })
                .create());
    }

    private static void chooseTopics(Host host) {
        Context ctx = host.context();
        final List<String> all = new ArrayList<>(NewsRepository.FEEDS.keySet());
        for (String[] feed : Prefs.getCustomFeeds(ctx)) all.add(feed[0]);
        List<String> current = Prefs.getTopics(ctx);
        final boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < all.size(); i++) checked[i] = current.contains(all.get(i));
        host.show(new AlertDialog.Builder(ctx)
                .setTitle("Topics")
                .setMultiChoiceItems(all.toArray(new String[0]), checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Save", (d, w) -> {
                    List<String> picked = new ArrayList<>();
                    for (int i = 0; i < all.size(); i++) if (checked[i]) picked.add(all.get(i));
                    if (picked.isEmpty()) picked.add("Top");
                    Prefs.setTopics(ctx, picked);
                    host.onFeedChanged();
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    private static void editCustomFeeds(Host host) {
        Context ctx = host.context();
        final EditText input = new EditText(ctx);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(6);
        input.setHint("My Site | https://example.com/feed.xml");
        input.setText(Prefs.getCustomFeedsRaw(ctx));
        host.show(new AlertDialog.Builder(ctx)
                .setTitle("Custom feeds (Name | RSS URL, one per line)")
                .setView(input)
                .setPositiveButton("Save & refresh", (d, w) -> {
                    Prefs.setCustomFeedsRaw(ctx, input.getText().toString());
                    // Newly added feeds should show up immediately: opt them into topics.
                    List<String> topics = Prefs.getTopics(ctx);
                    for (String[] feed : Prefs.getCustomFeeds(ctx)) {
                        if (!topics.contains(feed[0])) topics.add(feed[0]);
                    }
                    Prefs.setTopics(ctx, topics);
                    host.onFeedChanged();
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    private static void editSymbols(Host host) {
        Context ctx = host.context();
        Palette pal = Palette.of(ctx);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(ctx, 20), dp(ctx, 10), dp(ctx, 20), 0);

        TextView stocksLabel = new TextView(ctx);
        stocksLabel.setText("Stocks (Yahoo symbols, e.g. AAPL,TSLA,^GSPC)");
        stocksLabel.setTextColor(pal.textSecondary);
        box.addView(stocksLabel);
        final EditText stocks = new EditText(ctx);
        stocks.setText(Prefs.getStockSymbols(ctx));
        box.addView(stocks);

        TextView cryptoLabel = new TextView(ctx);
        cryptoLabel.setText("Crypto (tickers, e.g. BTC,ETH,SOL,DOGE)");
        cryptoLabel.setTextColor(pal.textSecondary);
        box.addView(cryptoLabel);
        final EditText crypto = new EditText(ctx);
        crypto.setText(Prefs.getCryptoCoins(ctx));
        box.addView(crypto);

        host.show(new AlertDialog.Builder(ctx)
                .setTitle("Markets & crypto symbols")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    Prefs.setStockSymbols(ctx, stocks.getText().toString());
                    Prefs.setCryptoCoins(ctx, crypto.getText().toString());
                    host.onHeaderChanged();
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    /**
     * Tile chooser with ordering: checkbox toggles a tile, arrows move it.
     * Row order == display order in the feed header.
     */
    private static void chooseTiles(Host host) {
        Context ctx = host.context();
        // Enabled tiles first (in saved order), then the rest in canonical order.
        final List<String> order = new ArrayList<>(Prefs.getTiles(ctx));
        for (String id : Tiles.ALL) if (!order.contains(id)) order.add(id);
        final Set<String> enabled = new HashSet<>(Prefs.getTiles(ctx));

        final LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(list);

        Runnable rebuild = new Runnable() {
            @Override public void run() {
                list.removeAllViews();
                for (int i = 0; i < order.size(); i++) {
                    final int pos = i;
                    final String id = order.get(i);
                    LinearLayout row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(ctx, 4), 0, dp(ctx, 4));

                    CheckBox check = new CheckBox(ctx);
                    check.setChecked(enabled.contains(id));
                    check.setText(Tiles.icon(id) + "  " + Tiles.title(id));
                    check.setOnCheckedChangeListener((b, isChecked) -> {
                        if (isChecked) enabled.add(id); else enabled.remove(id);
                    });
                    row.addView(check, new LinearLayout.LayoutParams(0, -2, 1));

                    Button up = new Button(ctx);
                    up.setText("\u25b2");
                    up.setMinWidth(dp(ctx, 44)); up.setMinimumWidth(dp(ctx, 44));
                    up.setEnabled(pos > 0);
                    up.setOnClickListener(v -> {
                        Collections.swap(order, pos, pos - 1);
                        this.run();
                    });
                    row.addView(up);

                    Button down = new Button(ctx);
                    down.setText("\u25bc");
                    down.setMinWidth(dp(ctx, 44)); down.setMinimumWidth(dp(ctx, 44));
                    down.setEnabled(pos < order.size() - 1);
                    down.setOnClickListener(v -> {
                        Collections.swap(order, pos, pos + 1);
                        this.run();
                    });
                    row.addView(down);

                    list.addView(row);
                }
            }
        };
        rebuild.run();

        host.show(new AlertDialog.Builder(ctx)
                .setTitle("Header tiles (check to show, arrows to reorder)")
                .setView(scroll)
                .setPositiveButton("Save", (d, w) -> {
                    List<String> picked = new ArrayList<>();
                    for (String id : order) if (enabled.contains(id)) picked.add(id);
                    Prefs.setTiles(ctx, picked);
                    host.onHeaderChanged();
                    requestTilePermissions(host, picked);
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    /** Calendar and steps tiles need runtime permissions; ask only for what's enabled. */
    private static void requestTilePermissions(Host host, List<String> tiles) {
        Context ctx = host.context();
        List<String> needed = new ArrayList<>();
        if (tiles.contains("calendar")
                && ctx.checkSelfPermission(android.Manifest.permission.READ_CALENDAR)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            needed.add(android.Manifest.permission.READ_CALENDAR);
        }
        if (tiles.contains("steps")
                && ctx.checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            needed.add(android.Manifest.permission.ACTIVITY_RECOGNITION);
        }
        if (!needed.isEmpty()) host.requestPermissions(needed);
    }

    private static void editBlocklist(Host host) {
        Context ctx = host.context();
        final EditText input = new EditText(ctx);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(8);
        input.setText(String.join("\n", BlockStore.getPatterns(ctx)));
        host.show(new AlertDialog.Builder(ctx)
                .setTitle("Blocked sources (one per line)")
                .setView(input)
                .setPositiveButton("Save & refresh", (d, w) -> {
                    BlockStore.savePatterns(ctx,
                            new ArrayList<>(Arrays.asList(input.getText().toString().split("\\n"))));
                    host.onFeedChanged();
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    private static int dp(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }
}
