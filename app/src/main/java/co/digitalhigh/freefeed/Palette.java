package co.digitalhigh.freefeed;

import android.content.Context;
import android.content.res.Configuration;

/** Feed colors; follows the system light/dark setting (Discover dark palette). */
public final class Palette {
    public final boolean dark;
    public final int windowBg;
    public final int cardBg;
    public final int textPrimary;
    public final int textSecondary;
    public final int divider;
    public final int accent;
    public final int faviconBg;

    private Palette(boolean dark) {
        this.dark = dark;
        if (dark) {
            windowBg = 0xff1f1f1f;
            cardBg = 0xff2d2e31;
            textPrimary = 0xffe8eaed;
            textSecondary = 0xff9aa0a6;
            divider = 0xff3c4043;
            accent = 0xff8ab4f8;
            faviconBg = 0xff3c4043;
        } else {
            windowBg = 0xfff1f3f4;
            cardBg = 0xffffffff;
            textPrimary = 0xff202124;
            textSecondary = 0xff5f6368;
            divider = 0xffeeeeee;
            accent = 0xff1565c0;
            faviconBg = 0xffe8eaed;
        }
    }

    public static Palette of(Context ctx) {
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return new Palette(night == Configuration.UI_MODE_NIGHT_YES);
    }
}
