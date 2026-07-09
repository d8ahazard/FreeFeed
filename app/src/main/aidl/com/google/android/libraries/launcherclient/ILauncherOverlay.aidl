package com.google.android.libraries.launcherclient;

import com.google.android.libraries.launcherclient.ILauncherOverlayCallback;

interface ILauncherOverlay {
    oneway void startScroll();
    oneway void onScroll(float progress);
    oneway void endScroll();
    oneway void windowAttached(in android.view.WindowManager.LayoutParams lp, ILauncherOverlayCallback cb, int flags);
    oneway void windowDetached(boolean isChangingConfigurations);
    oneway void closeOverlay(int flags);
    oneway void onPause();
    oneway void onResume();
    oneway void openOverlay(int flags);
    oneway void requestVoiceDetection(boolean start);
    String getVoiceSearchLanguage();
    boolean isVoiceDetectionRunning();
    boolean hasOverlayContent();
    oneway void windowAttached2(in Bundle bundle, ILauncherOverlayCallback cb);
    oneway void unusedMethod();
    oneway void setActivityState(int flags);
    boolean startSearch(in byte[] data, in Bundle bundle);
}
