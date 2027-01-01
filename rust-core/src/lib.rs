use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::Write;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};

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
}
