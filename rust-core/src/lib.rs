use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jfloat, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::Write;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::Once;

static FOREGROUND: AtomicBool = AtomicBool::new(false);
static MEMORY_TRIM_COUNT: AtomicU32 = AtomicU32::new(0);
static LOGGER: Once = Once::new();
const LAUNCHER_PACKAGE: &str = "com.aurora.launcher";

fn init_logger() {
    LOGGER.call_once(|| {
        android_logger::init_once(android_logger::Config::default().with_tag("AuroraCore"));
    });
}

fn optional_string(env: &mut JNIEnv, value: JString) -> Option<String> {
    if value.is_null() {
        return None;
    }
    env.get_string(&value).ok().map(Into::into)
}

fn should_launch_on_boot(is_unlocked: bool, is_foreground: bool) -> bool {
    if !is_unlocked {
        log::info!("Skipping boot launch: credential-protected storage is locked");
        return false;
    }
    if is_foreground {
        log::info!("Skipping boot launch: Aurora is already foreground");
        return false;
    }
    true
}

fn evaluate_home_app(resolved_package: Option<&str>) -> bool {
    if resolved_package == Some(LAUNCHER_PACKAGE) {
        return false;
    }

    log::info!(
        "Set Aurora as default Home with: adb shell cmd role add-role-holder android.app.role.HOME com.aurora.launcher"
    );
    log::info!(
        "Set Aurora as default Home with: adb shell cmd package set-home-activity com.aurora.launcher/.MainActivity"
    );
    true
}

fn fallback_preload_score(launch_count: i32, recency_hours: i32, is_pinned: bool) -> f32 {
    let frequency_score = launch_count.clamp(0, 30) * 2;
    let recency_score = 40 - recency_hours.clamp(0, 40);
    (frequency_score + recency_score + if is_pinned { 20 } else { 0 }).min(100) as f32
}

#[cfg(feature = "blood_experimental")]
/// Link-safe Rust placeholder until the optional Blood implementation is available.
pub fn aurora_compute_preload_score(launch_count: i32, recency_hours: i32, is_pinned: bool) -> f32 {
    fallback_preload_score(launch_count, recency_hours, is_pinned)
}

fn compute_preload_score(launch_count: i32, recency_hours: i32, is_pinned: bool) -> f32 {
    #[cfg(feature = "blood_experimental")]
    {
        aurora_compute_preload_score(launch_count, recency_hours, is_pinned)
    }
    #[cfg(not(feature = "blood_experimental"))]
    {
        fallback_preload_score(launch_count, recency_hours, is_pinned)
    }
}

fn track_memory_trim(level: i32) -> u32 {
    let previous = MEMORY_TRIM_COUNT
        .try_update(Ordering::Relaxed, Ordering::Relaxed, |count| {
            Some(count.saturating_add(1))
        })
        .unwrap_or_else(|count| count);
    let count = previous.saturating_add(1);
    if level >= 10 {
        log::info!(
            "Memory trim level {level} signals cache cleanup for low-RAM TV hardware (trim #{count})"
        );
    }
    count
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeInit(
    _env: JNIEnv,
    _class: JClass,
) {
    init_logger();
    log::info!("Aurora native bridge initialized");
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeSetForeground(
    _env: JNIEnv,
    _class: JClass,
    foreground: jboolean,
) {
    FOREGROUND.store(foreground == JNI_TRUE, Ordering::Release);
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeIsForeground(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if FOREGROUND.load(Ordering::Acquire) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeShouldLaunchOnBoot(
    _env: JNIEnv,
    _class: JClass,
    is_unlocked: jboolean,
) -> jboolean {
    init_logger();
    if should_launch_on_boot(is_unlocked == JNI_TRUE, FOREGROUND.load(Ordering::Acquire)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeLogBackgroundLaunchError(
    mut env: JNIEnv,
    _class: JClass,
    message: JString,
) {
    init_logger();
    let message = optional_string(&mut env, message)
        .filter(|message| !message.trim().is_empty())
        .unwrap_or_else(|| "Android blocked the background activity launch".to_owned());
    log::warn!(
        "{message}. Setting Aurora as the default HOME app is the reliable boot-launch path."
    );
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeEvaluateHomeApp(
    mut env: JNIEnv,
    _class: JClass,
    resolved_package: JString,
) -> jboolean {
    init_logger();
    let package = optional_string(&mut env, resolved_package);
    if evaluate_home_app(package.as_deref()) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeOnMemoryTrim(
    _env: JNIEnv,
    _class: JClass,
    level: jint,
) {
    init_logger();
    track_memory_trim(level);
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustBridge_nativeGetPreloadScore(
    _env: JNIEnv,
    _class: JClass,
    launch_count: jint,
    recency_hours: jint,
    is_pinned: jboolean,
) -> jfloat {
    init_logger();
    compute_preload_score(launch_count, recency_hours, is_pinned == JNI_TRUE)
}

#[derive(Default, Deserialize, Serialize)]
struct PackageLists {
    pinned: Vec<String>,
    hidden: Vec<String>,
}

fn clean_packages(values: Vec<String>) -> Vec<String> {
    let mut unique = HashSet::new();
    let mut cleaned: Vec<String> = values
        .into_iter()
        .map(|value| value.trim().to_owned())
        .filter(|value| valid_package_name(value) && unique.insert(value.clone()))
        .collect();
    cleaned.sort();
    cleaned
}

fn valid_package_name(value: &str) -> bool {
    let parts: Vec<&str> = value.split('.').collect();
    parts.len() >= 2
        && parts.iter().all(|part| {
            let mut characters = part.chars();
            characters.next().is_some_and(|first| {
                first.is_ascii_alphabetic()
                    && characters
                        .all(|character| character.is_ascii_alphanumeric() || character == '_')
            })
        })
}

fn read_string(env: &mut JNIEnv, value: JString) -> Result<String, String> {
    env.get_string(&value)
        .map(|value| value.into())
        .map_err(|error| error.to_string())
}

fn return_string(env: &mut JNIEnv, value: String) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        env.new_string(value).map(|value| value.into_raw()).ok()
    }))
    .ok()
    .flatten()
    .unwrap_or(std::ptr::null_mut())
}

fn scan_wallpapers(directory: &Path) -> Result<Vec<String>, String> {
    let entries = fs::read_dir(directory).map_err(|error| error.to_string())?;
    let mut paths = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        let is_mp4 = path
            .extension()
            .and_then(|extension| extension.to_str())
            .is_some_and(|extension| extension.eq_ignore_ascii_case("mp4"));
        if !is_mp4 {
            continue;
        }
        let usable = fs::metadata(&path)
            .map(|metadata| metadata.is_file() && metadata.len() > 0)
            .unwrap_or(false)
            && File::open(&path).is_ok();
        if usable {
            paths.push(path.to_string_lossy().into_owned());
        }
    }
    paths.sort_by_key(|path| path.to_lowercase());
    Ok(paths)
}

fn save_package_lists(path: &Path, pinned: &str, hidden: &str) -> Result<(), String> {
    let pinned: Vec<String> = serde_json::from_str(pinned).map_err(|error| error.to_string())?;
    let hidden: Vec<String> = serde_json::from_str(hidden).map_err(|error| error.to_string())?;
    let lists = PackageLists {
        pinned: clean_packages(pinned),
        hidden: clean_packages(hidden),
    };
    let json = serde_json::to_vec(&lists).map_err(|error| error.to_string())?;
    let temporary = PathBuf::from(format!("{}.tmp", path.to_string_lossy()));
    let mut file = File::create(&temporary).map_err(|error| error.to_string())?;
    file.write_all(&json).map_err(|error| error.to_string())?;
    file.sync_all().map_err(|error| error.to_string())?;
    fs::rename(&temporary, path).map_err(|error| error.to_string())
}

fn load_package_lists(path: &Path) -> Result<PackageLists, String> {
    let bytes = fs::read(path).map_err(|error| error.to_string())?;
    let mut lists: PackageLists =
        serde_json::from_slice(&bytes).map_err(|error| error.to_string())?;
    lists.pinned = clean_packages(lists.pinned);
    lists.hidden = clean_packages(lists.hidden);
    Ok(lists)
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustCore_nativeScanWallpapers(
    mut env: JNIEnv,
    _class: JClass,
    directory: JString,
) -> jstring {
    let json = catch_unwind(AssertUnwindSafe(|| {
        read_string(&mut env, directory)
            .and_then(|directory| scan_wallpapers(Path::new(&directory)).map_err(|e| e.to_string()))
            .and_then(|paths| serde_json::to_string(&paths).map_err(|e| e.to_string()))
    }))
    .ok()
    .and_then(Result::ok)
    .unwrap_or_else(|| "[]".to_owned());
    return_string(&mut env, json)
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustCore_nativeSavePackageLists(
    mut env: JNIEnv,
    _class: JClass,
    file_path: JString,
    pinned_json: JString,
    hidden_json: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let path = read_string(&mut env, file_path)?;
        let pinned = read_string(&mut env, pinned_json)?;
        let hidden = read_string(&mut env, hidden_json)?;
        save_package_lists(Path::new(&path), &pinned, &hidden)?;
        Ok::<(), String>(())
    }));
    let response = catch_unwind(AssertUnwindSafe(|| match result {
        Ok(Ok(())) => r#"{"ok":true}"#.to_owned(),
        Ok(Err(error)) => serde_json::json!({"ok": false, "error": error}).to_string(),
        Err(_) => r#"{"ok":false,"error":"native panic"}"#.to_owned(),
    }))
    .unwrap_or_else(|_| r#"{"ok":false,"error":"native panic"}"#.to_owned());
    return_string(&mut env, response)
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustCore_nativeLoadPackageLists(
    mut env: JNIEnv,
    _class: JClass,
    file_path: JString,
) -> jstring {
    let response = catch_unwind(AssertUnwindSafe(|| {
        read_string(&mut env, file_path)
            .and_then(|path| {
                load_package_lists(Path::new(&path)).map_err(|error| error.to_string())
            })
            .and_then(|lists| serde_json::to_string(&lists).map_err(|error| error.to_string()))
    }))
    .ok()
    .and_then(Result::ok)
    .unwrap_or_else(|| r#"{"pinned":[],"hidden":[]}"#.to_owned());
    return_string(&mut env, response)
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_launcher_RustCore_nativeHealth(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = catch_unwind(AssertUnwindSafe(|| "aurora_core/1.0".to_owned()))
        .unwrap_or_else(|_| "aurora_core/unavailable".to_owned());
    return_string(&mut env, response)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temporary_directory() -> PathBuf {
        let unique = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("system time")
            .as_nanos();
        std::env::temp_dir().join(format!("aurora-core-test-{unique}"))
    }

    #[test]
    fn wallpaper_scan_sorts_and_skips_empty_or_non_mp4_files() {
        let directory = temporary_directory();
        fs::create_dir_all(&directory).expect("create test directory");
        fs::write(directory.join("zeta.MP4"), b"video").expect("write non-empty file");
        fs::write(directory.join("empty.mp4"), b"").expect("write empty file");
        fs::write(directory.join("ignore.txt"), b"other").expect("write non-video file");
        fs::write(directory.join("alpha.mp4"), b"video").expect("write another video");

        let results = scan_wallpapers(&directory).expect("scan directory");
        assert_eq!(
            results,
            vec![
                directory.join("alpha.mp4").to_string_lossy().into_owned(),
                directory.join("zeta.MP4").to_string_lossy().into_owned()
            ]
        );
        fs::remove_dir_all(directory).expect("remove test directory");
    }

    #[test]
    fn wallpaper_scan_handles_empty_and_missing_directories() {
        let directory = temporary_directory();
        fs::create_dir_all(&directory).expect("create empty directory");
        assert!(scan_wallpapers(&directory)
            .expect("scan empty directory")
            .is_empty());
        fs::remove_dir_all(&directory).expect("remove empty directory");
        assert!(scan_wallpapers(&directory).is_err());
    }

    #[test]
    fn package_lists_remove_blanks_duplicates_and_invalid_names() {
        assert_eq!(
            clean_packages(vec![
                " com.aurora.launcher ".to_owned(),
                "com.aurora.launcher".to_owned(),
                "".to_owned(),
                "../invalid".to_owned()
            ]),
            vec!["com.aurora.launcher"]
        );
    }

    #[test]
    fn package_lists_save_and_load_as_clean_json() {
        let directory = temporary_directory();
        fs::create_dir_all(&directory).expect("create test directory");
        let path = directory.join("packages.json");

        save_package_lists(
            &path,
            r#"["com.zeta.app"," com.alpha.app ","com.zeta.app"]"#,
            r#"["com.hidden.app"]"#,
        )
        .expect("save package lists");
        let lists = load_package_lists(&path).expect("load package lists");
        assert_eq!(lists.pinned, vec!["com.alpha.app", "com.zeta.app"]);
        assert_eq!(lists.hidden, vec!["com.hidden.app"]);
        assert!(save_package_lists(&path, "not-json", "[]").is_err());

        fs::remove_dir_all(directory).expect("remove test directory");
    }

    #[test]
    fn boot_launch_requires_unlocked_storage_and_a_background_launcher() {
        assert!(!should_launch_on_boot(false, false));
        assert!(!should_launch_on_boot(true, true));
        assert!(should_launch_on_boot(true, false));
    }

    #[test]
    fn home_evaluation_only_accepts_aurora_as_the_default() {
        assert!(!evaluate_home_app(Some(LAUNCHER_PACKAGE)));
        assert!(evaluate_home_app(Some("com.android.tv.launcher")));
        assert!(evaluate_home_app(None));
    }

    #[test]
    fn preload_score_is_bounded_and_rewards_recent_pinned_apps() {
        assert_eq!(fallback_preload_score(0, 0, false), 40.0);
        assert_eq!(fallback_preload_score(10, 10, true), 70.0);
        assert_eq!(fallback_preload_score(i32::MAX, i32::MIN, true), 100.0);
        assert_eq!(fallback_preload_score(i32::MIN, i32::MAX, false), 0.0);
    }

    #[cfg(feature = "blood_experimental")]
    #[test]
    fn experimental_preload_stub_uses_the_safe_local_calculation() {
        assert_eq!(
            aurora_compute_preload_score(10, 10, true),
            fallback_preload_score(10, 10, true)
        );
    }
}
