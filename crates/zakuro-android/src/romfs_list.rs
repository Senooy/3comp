//! The paths of a game's RomFS files, for the mod importer (GameRomfs.java).

#![cfg(target_os = "android")]

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

fn paths(rom: &str) -> Result<String, String> {
    let title = zakuro_fs::Title::load(rom).map_err(|e| format!("The game file can't be read: {e}"))?;
    let romfs = title.romfs.as_ref().ok_or("The game has no RomFS.")?;
    let paths = romfs.file_paths().map_err(|e| format!("The game's RomFS can't be read: {e}"))?;
    Ok(paths.join("\n"))
}

/// One path per line; an IOException saying why when the game can't be read.
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_GameRomfs_nativePaths<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, rom: JString<'a>) -> jstring {
    let rom = env.get_string(&rom).map(String::from).unwrap_or_default();
    let result = std::panic::catch_unwind(|| paths(&rom)).unwrap_or_else(|_| Err("Reading the game's files failed unexpectedly.".to_owned()));
    match result.and_then(|paths| env.new_string(paths).map_err(|e| e.to_string())) {
        Ok(text) => text.into_raw(),
        Err(error) => {
            // on a failure to throw, Java gets the null and fails on it
            let _ = env.throw_new("java/io/IOException", error);
            std::ptr::null_mut()
        }
    }
}
