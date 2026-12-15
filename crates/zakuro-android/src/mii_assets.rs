//! The models and textures Mii faces are drawn from (CFL_Res.dat), for MiiAssets.java. They are part of the 3DS's own
//! system, and some games carry a copy (Animal Crossing: New Leaf does): it is read from the player's own game file,
//! or taken as the file itself. Nothing of it is shipped with the app.

const NAME: &str = "CFL_Res.dat";
/// What the file starts with: how many sections it has, its version, then where each section starts.
const SECTIONS: usize = 20;
const VERSION: u16 = 0x0509;

/// Whether data is a whole Mii resource file, by its header.
fn is_resource(data: &[u8]) -> bool {
    let half = |at: usize| data.get(at..at + 2).map(|b| u16::from_le_bytes([b[0], b[1]]));
    if half(0) != Some(SECTIONS as u16) || half(2) != Some(VERSION) { return false; }
    let Some(starts) = data.get(4..4 + 4 * SECTIONS) else { return false };
    let starts: Vec<usize> = starts.chunks_exact(4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize).collect();
    starts[0] == 4 + 4 * SECTIONS && starts.windows(2).all(|pair| pair[0] < pair[1]) && starts[SECTIONS - 1] < data.len()
}

/// The Mii resource file in image: the image itself, or the copy in the game it holds. None when the game has none.
fn find(image: zakuro_fs::RomImage) -> Result<Option<Vec<u8>>, String> {
    if is_resource(image.data()) { return Ok(Some(image.data().to_vec())); }
    let title = zakuro_fs::Title::from_rom(image)
        .map_err(|e| format!("The file can't be read: {e}. It must be a decrypted .3ds, .cci or .cia, or {NAME} itself."))?;
    let Some(romfs) = &title.romfs else { return Ok(None) };
    Ok(romfs.files_named(NAME).iter()
        .filter_map(|file| title.read_romfs(file, 0, file.data_size as usize))
        .find(|data| is_resource(data))
        .map(<[u8]>::to_vec))
}

#[cfg(target_os = "android")]
mod jni_bridge {
    use jni::objects::{JClass, JString};
    use jni::sys::{jint, jstring};
    use jni::JNIEnv;
    use std::path::Path;

    fn extract(file: jint, out: &Path) -> Result<bool, String> {
        let image = crate::setup::handed_over(file, "game").ok_or("The file can't be opened.")?
            .map_err(|e| format!("The file can't be opened: {e}."))?;
        let Some(data) = super::find(image)? else { return Ok(false) };
        std::fs::write(out, data).map_err(|e| format!("{}: {e}", out.display()))?;
        Ok(true)
    }

    /// Null when the Mii assets were written to out, empty when the game has none, else what went wrong. The file is
    /// an open descriptor, closed here.
    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_MiiAssets_nativeExtract<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, file: jint, out: JString<'a>) -> jstring {
        crate::platform::init_log();
        let out = crate::setup::string(&mut env, &out);
        let result = std::panic::catch_unwind(|| extract(file, Path::new(&out)))
            .unwrap_or_else(|_| Err("The file can't be read; the diagnostic log has the details.".to_owned()));
        let said = match result { Ok(true) => None, Ok(false) => Some(String::new()), Err(problem) => Some(problem) };
        crate::setup::answer(&mut env, said)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn resource() -> Vec<u8> {
        let mut data = vec![0u8; 4 + 4 * SECTIONS + 8 * SECTIONS];
        data[..2].copy_from_slice(&(SECTIONS as u16).to_le_bytes());
        data[2..4].copy_from_slice(&VERSION.to_le_bytes());
        for i in 0..SECTIONS {
            data[4 + 4 * i..8 + 4 * i].copy_from_slice(&((4 + 4 * SECTIONS + 8 * i) as u32).to_le_bytes());
        }
        data
    }

    #[test]
    fn only_a_whole_mii_resource_is_one() {
        let good = resource();
        assert!(is_resource(&good));
        assert!(!is_resource(&good[..good.len() - 8]), "cut short");
        assert!(!is_resource(&good[..40]));
        assert!(!is_resource(&[0; 0x1000]), "the stand-in of old versions");
        assert!(!is_resource(b""));
    }

    /// `MII_GAMES=<files, separated by ;> cargo test -p zakuro-android mii_assets -- --ignored --nocapture`
    #[test]
    #[ignore = "needs the player's own game files"]
    fn games_mii_resources() {
        for game in std::env::var("MII_GAMES").expect("MII_GAMES").split(';') {
            let start = std::time::Instant::now();
            let found = zakuro_fs::RomImage::open(game).map_err(|e| e.to_string()).and_then(find);
            println!("{game}: {:?} in {:?}", found.map(|data| data.map(|data| data.len())), start.elapsed());
        }
    }

    #[test]
    fn the_file_itself_is_taken() {
        let path = std::env::temp_dir().join(format!("mii-assets-{}", std::process::id()));
        std::fs::write(&path, resource()).unwrap();
        assert_eq!(find(zakuro_fs::RomImage::open(&path).unwrap()), Ok(Some(resource())));
        std::fs::write(&path, b"a picture").unwrap();
        assert!(find(zakuro_fs::RomImage::open(&path).unwrap()).is_err());
        std::fs::remove_file(&path).unwrap();
    }
}
