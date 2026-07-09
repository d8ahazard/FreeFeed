package co.digitalhigh.freefeed;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

/**
 * Starts activities from the overlay window. Android 14+ blocks plain
 * startActivity() from non-Activity contexts (background activity launch);
 * the sanctioned workaround is a self-sent PendingIntent where both creator
 * and sender explicitly opt in to background starts.
 */
public final class Launch {
    private static final String TAG = "FreeFeed";

    private Launch() {}

    public static void view(Context ctx, String url) {
        start(ctx, new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    public static void start(Context ctx, Intent intent) {
        try {
            if (ctx instanceof Activity) {
                ctx.startActivity(intent);
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            android.os.Bundle creatorOpts = null, senderOpts = null;
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions creator = ActivityOptions.makeBasic();
                creator.setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                creatorOpts = creator.toBundle();
                ActivityOptions sender = ActivityOptions.makeBasic();
                sender.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                senderOpts = sender.toBundle();
            }
            PendingIntent pi = PendingIntent.getActivity(ctx,
                    (int) SystemClock.uptimeMillis(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE,
                    creatorOpts);
            pi.send(ctx, 0, null, null, null, null, senderOpts);
        } catch (Exception e) {
            Log.w(TAG, "launch failed: " + e);
        }
    }
}
