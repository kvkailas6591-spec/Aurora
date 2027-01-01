package com.aurora.launcher

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "AuroraBootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            val isUnlocked = PlatformCompat.isCredentialStorageUnlocked(context)
            RustBridge.init()
            if (!RustBridge.shouldLaunchOnBoot(isUnlocked)) {
                android.util.Log.i(TAG, "Skipping boot launch")
                return
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(launchIntent)
            } catch (exception: ActivityNotFoundException) {
                android.util.Log.e(TAG, "Unable to launch Aurora after boot", exception)
                RustBridge.logBackgroundLaunchError(exception.message ?: "Aurora activity not found")
            } catch (exception: SecurityException) {
                android.util.Log.e(TAG, "Device policy blocked Aurora from starting after boot", exception)
                RustBridge.logBackgroundLaunchError(exception.message ?: "Device policy blocked boot launch")
            } catch (exception: IllegalStateException) {
                android.util.Log.e(TAG, "Android blocked Aurora's background launch after boot", exception)
                RustBridge.logBackgroundLaunchError(exception.message ?: "Android blocked boot launch")
            }
        }
    }
}
