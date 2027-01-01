package com.aurora.launcher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class RustCore {
    private static final boolean LOADED;

    static {
        boolean loaded;
        try {
            System.loadLibrary("aurora_core");
            loaded = true;
        } catch (UnsatisfiedLinkError error) {
            loaded = false;
            Log.w("RustCore", "Native core unavailable; using Java fallbacks", error);
        }
        LOADED = loaded;
    }

    private RustCore() {}

    static boolean isLoaded() {
        return LOADED;
    }

    static String health() {
        if (!LOADED) return "aurora_core/unavailable";
        try {
            return nativeHealth();
        } catch (UnsatisfiedLinkError error) {
            Log.w("RustCore", "Native health check failed", error);
            return "aurora_core/unavailable";
        }
    }

    static List<String> scanWallpapers(File directory) {
        if (!LOADED || directory == null) return new ArrayList<>();
        try {
            JSONArray result = new JSONArray(nativeScanWallpapers(directory.getAbsolutePath()));
            List<String> paths = new ArrayList<>(result.length());
            for (int index = 0; index < result.length(); index++) {
                paths.add(result.getString(index));
            }
            return paths;
        } catch (JSONException | UnsatisfiedLinkError error) {
            Log.w("RustCore", "Wallpaper index unavailable", error);
            return new ArrayList<>();
        }
    }

    static boolean savePackageLists(File file, Set<String> pinned, Set<String> hidden) {
        if (!LOADED || file == null || pinned == null || hidden == null) return false;
        try {
            String result = nativeSavePackageLists(
                    file.getAbsolutePath(),
                    new JSONArray(pinned).toString(),
                    new JSONArray(hidden).toString());
            return new JSONObject(result).optBoolean("ok", false);
        } catch (JSONException | UnsatisfiedLinkError error) {
            Log.w("RustCore", "Unable to save package lists", error);
            return false;
        }
    }

    static PackageLists loadPackageLists(File file) {
        if (!LOADED || file == null) return new PackageLists();
        try {
            JSONObject result = new JSONObject(nativeLoadPackageLists(file.getAbsolutePath()));
            return new PackageLists(readList(result.optJSONArray("pinned")),
                    readList(result.optJSONArray("hidden")));
        } catch (JSONException | UnsatisfiedLinkError error) {
            Log.w("RustCore", "Unable to load package lists", error);
            return new PackageLists();
        }
    }

    private static List<String> readList(JSONArray array) {
        List<String> values = new ArrayList<>();
        if (array == null) return values;
        for (int index = 0; index < array.length(); index++) {
            String value = array.optString(index, "").trim();
            if (!value.isEmpty() && !values.contains(value)) values.add(value);
        }
        return values;
    }

    private static native String nativeScanWallpapers(String directory);
    private static native String nativeSavePackageLists(String file, String pinned, String hidden);
    private static native String nativeLoadPackageLists(String file);
    private static native String nativeHealth();

    static final class PackageLists {
        final List<String> pinned;
        final List<String> hidden;

        PackageLists() {
            this(new ArrayList<>(), new ArrayList<>());
        }

        PackageLists(List<String> pinned, List<String> hidden) {
            this.pinned = pinned;
            this.hidden = hidden;
        }
    }
}
