package com.aurora.launcher;

import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

public final class RustBridge {
    private static final String TAG = "AuroraRustBridge";
    private static final String LAUNCHER_PACKAGE = "com.aurora.launcher";
    private static final String SET_HOME_COMMAND =
            "adb shell cmd package set-home-activity com.aurora.launcher/.MainActivity";

    private static final AtomicBoolean FOREGROUND = new AtomicBoolean(false);
    private static volatile boolean libraryLoaded;

    static {
        try {
            System.loadLibrary("aurora_core");
            libraryLoaded = true;
        } catch (UnsatisfiedLinkError error) {
            Log.e(TAG, "Native core is unavailable", error);
        }
    }

    private RustBridge() {}

    public static void init() {
        if (libraryLoaded) {
            try {
                nativeInit();
            } catch (UnsatisfiedLinkError error) {
                Log.e(TAG, "Unable to initialize native core", error);
            }
        }
    }

    public static void setForeground(boolean foreground) {
        FOREGROUND.set(foreground);
        if (libraryLoaded) {
            try {
                nativeSetForeground(foreground);
            } catch (UnsatisfiedLinkError error) {
                Log.e(TAG, "Unable to update native foreground state", error);
            }
        }
    }

    public static boolean isForeground() {
        if (!libraryLoaded) return FOREGROUND.get();
        try {
            return nativeIsForeground();
        } catch (UnsatisfiedLinkError error) {
            Log.e(TAG, "Unable to read native foreground state", error);
            return FOREGROUND.get();
        }
    }

    public static boolean shouldLaunchOnBoot(boolean isUnlocked) {
        if (!libraryLoaded) return isUnlocked && !FOREGROUND.get();
        try {
            return nativeShouldLaunchOnBoot(isUnlocked);
        } catch (UnsatisfiedLinkError error) {
            Log.e(TAG, "Unable to check native boot-launch state", error);
            return isUnlocked && !FOREGROUND.get();
        }
    }

    public static void logBackgroundLaunchError(String errorMsg) {
        if (libraryLoaded) {
            try {
                nativeLogBackgroundLaunchError(errorMsg);
                return;
            } catch (UnsatisfiedLinkError error) {
                Log.e(TAG, "Unable to report native background-launch error", error);
            }
        }
        Log.w(TAG, backgroundLaunchMessage(errorMsg));
    }

    public static boolean evaluateHomeApp(String resolvedPkg) {
        if (libraryLoaded) {
            try {
                return nativeEvaluateHomeApp(resolvedPkg);
            } catch (UnsatisfiedLinkError error) {
                Log.e(TAG, "Unable to evaluate the current HOME app", error);
            }
        }
        if (LAUNCHER_PACKAGE.equals(resolvedPkg)) return false;

        Log.i(
                TAG,
                "Set Aurora as default Home with: "
                        + "adb shell cmd role add-role-holder android.app.role.HOME "
                        + "com.aurora.launcher"
        );
        Log.i(TAG, "Set Aurora as default Home with: " + SET_HOME_COMMAND);
        return true;
    }

    public static void onMemoryTrim(int level) {
        if (!libraryLoaded) return;
        try {
            nativeOnMemoryTrim(level);
        } catch (UnsatisfiedLinkError error) {
            Log.e(TAG, "Unable to report memory trim to native core", error);
        }
    }

    public static float getPreloadScore(int launchCount, int recencyHours, boolean isPinned) {
        if (!libraryLoaded) return fallbackPreloadScore(launchCount, recencyHours, isPinned);
        try {
            return nativeGetPreloadScore(launchCount, recencyHours, isPinned);
        } catch (UnsatisfiedLinkError error) {
            Log.e(TAG, "Unable to calculate native preload score", error);
            return fallbackPreloadScore(launchCount, recencyHours, isPinned);
        }
    }

    private static float fallbackPreloadScore(
            int launchCount, int recencyHours, boolean isPinned
    ) {
        int frequencyScore = Math.max(0, Math.min(launchCount, 30)) * 2;
        int recencyScore = 40 - Math.max(0, Math.min(recencyHours, 40));
        return Math.min(100, frequencyScore + recencyScore + (isPinned ? 20 : 0));
    }

    private static String backgroundLaunchMessage(String errorMsg) {
        String message = errorMsg == null || errorMsg.trim().isEmpty()
                ? "Android blocked the background activity launch"
                : errorMsg;
        return message
                + ". Setting Aurora as the default HOME app is the reliable boot-launch path.";
    }

    private static native void nativeInit();
    private static native void nativeSetForeground(boolean foreground);
    private static native boolean nativeIsForeground();
    private static native boolean nativeShouldLaunchOnBoot(boolean isUnlocked);
    private static native void nativeLogBackgroundLaunchError(String errorMsg);
    private static native boolean nativeEvaluateHomeApp(String resolvedPkg);
    private static native void nativeOnMemoryTrim(int level);
    private static native float nativeGetPreloadScore(
            int launchCount, int recencyHours, boolean isPinned
    );
}
