package co.digitalhigh.freefeed;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import com.google.android.libraries.launcherclient.ILauncherOverlay;
import com.google.android.libraries.launcherclient.ILauncherOverlayCallback;

/**
 * Lawnchair binds here to render the minus-one page and hosts our filtered
 * news feed. Scroll convention (Launcher3/GSA): progress 0.0 = overlay hidden,
 * 1.0 = overlay fully open. While the user drags, the launcher drives
 * onScroll(); when the finger lifts (endScroll) or on open/closeOverlay the
 * OVERLAY must animate itself to a settled state and continuously report
 * overlayScrollChanged() so the launcher workspace tracks along.
 */
public class OverlayService extends Service {
    private static final String TAG = "FreeFeed";
    private static final int STATUS_ATTACHED = 1;

    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public IBinder onBind(Intent intent) {
        return new OverlayImpl();
    }

    private class OverlayImpl extends ILauncherOverlay.Stub {
        private WindowManager wm;
        private SwipePanel panel;
        private ILauncherOverlayCallback callback;
        private float progress = 0f;
        private ValueAnimator settleAnim;

        // --- attach / detach ---

        @Override public void windowAttached(WindowManager.LayoutParams lp, ILauncherOverlayCallback cb, int flags) {
            main.post(() -> attach(lp, cb));
        }

        @Override public void windowAttached2(Bundle bundle, ILauncherOverlayCallback cb) {
            bundle.setClassLoader(WindowManager.LayoutParams.class.getClassLoader());
            final WindowManager.LayoutParams clientLp = bundle.getParcelable("layout_params");
            main.post(() -> attach(clientLp, cb));
        }

        private void attach(WindowManager.LayoutParams clientLp, ILauncherOverlayCallback cb) {
            try {
                detach();
                callback = cb;
                wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                panel = new SwipePanel(this);

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
                if (clientLp != null) lp.copyFrom(clientLp);
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                // TYPE_DRAWN_APPLICATION, same as GSA's minus-one window.
                lp.type = 4;
                lp.flags = WindowManager.LayoutParams.FLAG_SPLIT_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                lp.dimAmount = 0f;
                lp.format = PixelFormat.TRANSLUCENT;
                lp.alpha = 1f;
                lp.setTitle("FreeFeedPanel");

                progress = 0f;
                panel.setVisibility(View.INVISIBLE);
                wm.addView(panel, lp);
                panel.ensureLoaded(false);
                cb.overlayStatusChanged(STATUS_ATTACHED);
                Log.d(TAG, "overlay attached, token=" + (lp.token != null));
            } catch (Throwable t) {
                Log.w(TAG, "attach failed: " + t);
            }
        }

        @Override public void windowDetached(boolean isChangingConfigurations) {
            main.post(this::detach);
        }

        private void detach() {
            cancelSettle();
            if (wm != null && panel != null) {
                try { wm.removeViewImmediate(panel); } catch (Throwable ignored) {}
            }
            panel = null;
            callback = null;
        }

        // --- scroll driven by the launcher ---

        @Override public void startScroll() {
            main.post(() -> {
                cancelSettle();
                if (panel != null) {
                    panel.ensureLoaded(false);
                    panel.setVisibility(View.VISIBLE);
                }
            });
        }

        @Override public void onScroll(float p) {
            main.post(() -> applyProgress(Math.max(0f, Math.min(1f, p))));
        }

        @Override public void endScroll() {
            main.post(() -> settleTo(progress >= 0.5f ? 1f : 0f));
        }

        @Override public void openOverlay(int flags) {
            main.post(() -> {
                if (panel != null) {
                    panel.ensureLoaded(false);
                    panel.setVisibility(View.VISIBLE);
                }
                settleTo(1f);
            });
        }

        @Override public void closeOverlay(int flags) {
            main.post(() -> settleTo(0f));
        }

        private void applyProgress(float p) {
            progress = p;
            if (panel == null) return;
            int w = panel.getWidth() > 0 ? panel.getWidth()
                    : getResources().getDisplayMetrics().widthPixels;
            panel.setTranslationX(-w * (1f - p));
            panel.setVisibility(p > 0f ? View.VISIBLE : View.INVISIBLE);
        }

        private void settleTo(float target) {
            cancelSettle();
            if (panel == null || callback == null) return;
            if (progress == target) {
                notifyScroll(target);
                applyProgress(target);
                return;
            }
            settleAnim = ValueAnimator.ofFloat(progress, target);
            settleAnim.setDuration((long) (250 * Math.abs(target - progress)) + 50);
            settleAnim.setInterpolator(new DecelerateInterpolator());
            settleAnim.addUpdateListener(a -> {
                float v = (float) a.getAnimatedValue();
                applyProgress(v);
                notifyScroll(v);
            });
            settleAnim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    applyProgress(target);
                    notifyScroll(target);
                }
            });
            settleAnim.start();
        }

        private void cancelSettle() {
            if (settleAnim != null) {
                settleAnim.cancel();
                settleAnim = null;
            }
        }

        private void notifyScroll(float p) {
            try { if (callback != null) callback.overlayScrollChanged(p); } catch (RemoteException ignored) {}
        }

        // --- misc protocol stubs ---

        @Override public void onPause() {}
        @Override public void onResume() {}
        @Override public void requestVoiceDetection(boolean start) {}
        @Override public String getVoiceSearchLanguage() { return ""; }
        @Override public boolean isVoiceDetectionRunning() { return false; }
        @Override public boolean hasOverlayContent() { return true; }
        @Override public void unusedMethod() {}
        @Override public void setActivityState(int flags) {}
        @Override public boolean startSearch(byte[] data, Bundle bundle) { return false; }
    }

    /**
     * Hosts the feed and owns the close gesture. Once the overlay is fully open
     * our window sits on top of the launcher, so the launcher never sees the
     * closing swipe; we track horizontal drags ourselves, slide the panel, and
     * report progress back through the overlay callback.
     */
    private class SwipePanel extends FrameLayout {
        private final OverlayImpl overlay;
        private final FeedPanelView feed;
        private final int touchSlop;
        private float downX, downY;
        private float dragStartProgress;
        private boolean dragging;

        SwipePanel(OverlayImpl overlay) {
            super(OverlayService.this);
            this.overlay = overlay;
            feed = new FeedPanelView(getContext());
            addView(feed, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        }

        void ensureLoaded(boolean force) {
            feed.ensureLoaded(force);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    dragging = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    // Leftward horizontal drag = closing gesture, unless a child
                    // under the finger (tiles/chips rows) can scroll that way itself.
                    if (!dragging && dx < -touchSlop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        if (canChildScrollLeft(this, ev.getX(), ev.getY())) return false;
                        dragging = true;
                        dragStartProgress = overlay.progress;
                        return true;
                    }
                    break;
            }
            return false;
        }

        /** True if any horizontally-scrollable child under (x, y) can consume a leftward drag. */
        private boolean canChildScrollLeft(ViewGroup group, float x, float y) {
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View child = group.getChildAt(i);
                if (child.getVisibility() != android.view.View.VISIBLE) continue;
                float cx = x + group.getScrollX() - child.getLeft();
                float cy = y + group.getScrollY() - child.getTop();
                if (cx < 0 || cy < 0 || cx > child.getWidth() || cy > child.getHeight()) continue;
                if (child.canScrollHorizontally(1)) return true;
                if (child instanceof ViewGroup && canChildScrollLeft((ViewGroup) child, cx, cy)) return true;
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        float dx = ev.getX() - downX;
                        float p = dragStartProgress + dx / Math.max(1, getWidth());
                        p = Math.max(0f, Math.min(1f, p));
                        overlay.applyProgress(p);
                        overlay.notifyScroll(p);
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        dragging = false;
                        overlay.settleTo(overlay.progress >= 0.5f ? 1f : 0f);
                        return true;
                    }
                    break;
            }
            return dragging;
        }
    }
}
