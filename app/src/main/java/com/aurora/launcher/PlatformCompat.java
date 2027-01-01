package com.aurora.launcher;

import android.content.Context;
import android.os.Build;
import android.os.UserManager;

public final class PlatformCompat {
    private PlatformCompat() {}

    public static boolean isCredentialStorageUnlocked(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true;
        UserManager userManager = context.getSystemService(UserManager.class);
        return userManager != null && userManager.isUserUnlocked();
    }

    public static boolean supportsHomeRole() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }
}
