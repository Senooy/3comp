//! The cheats screen's list for one game: the cheats database's codes for its title ID (and its update's), merged by
//! name with the game's own cheat file, `data/cheats/<title id>.txt` in Citra's format (zakuro_core::cheats), which the
//! runtime reads at start. The file holds only the cheats the player turned on or added; the database is read-only.

use std::collections::{BTreeMap, HashMap};
use std::path::Path;

use zakuro_core::cheats::{self, Cheat};

/// The database: cheat names and their lines, by 16-digit title ID.
type Database = HashMap<String, BTreeMap<String, Vec<String>>>;

/// An update's title ID: the game's with the update's high word.
fn update_id(program_id: u64) -> u64 {
    0x0004_000E_0000_0000 | (program_id & 0xFFFF_FFFF)
}

/// The database's cheats for the game, and for its update when it has one installed; an update's cheat named as one of
/// the game's gets " (update)" after its name.
fn database(db: &[u8], program_id: u64, update: bool) -> Result<Vec<Cheat>, String> {
    let mut all: Database = serde_json::from_slice(db).map_err(|e| format!("The cheats database could not be read: {e}"))?;
    let mut found: Vec<Cheat> = Vec::new();
    let ids = [Some(program_id), update.then(|| update_id(program_id))];
    for id in ids.into_iter().flatten() {
        for (name, lines) in all.remove(&format!("{id:016X}")).unwrap_or_default() {
            let name = if found.iter().any(|cheat| cheat.name == name) { format!("{name} (update)") } else { name };
            found.push(Cheat::new(&name, lines, Vec::new()));
        }
    }
    Ok(found)
}

/// One row of the list, for the app.
fn row(cheat: &Cheat, mine: bool) -> serde_json::Value {
    serde_json::json!({
        "name": cheat.name,
        "on": cheat.enabled,
        "mine": mine,
        "lines": cheat.lines().len(),
        "unsupported": cheat.unsupported,
        "notes": cheat.notes.join("\n"),
    })
}

/// The player's own cheats (in the file, not in the database) first, then the database's, each with whether it is on.
pub fn list(data: &Path, db: &[u8], program_id: u64, update: bool) -> Result<serde_json::Value, String> {
    let file = cheats::load(&cheats::path(data, program_id));
    let database = database(db, program_id, update)?;
    let in_database = |name: &str| database.iter().any(|cheat| cheat.name == name);
    let mut rows: Vec<_> = file.iter().filter(|cheat| !in_database(&cheat.name)).map(|cheat| row(cheat, true)).collect();
    for cheat in &database {
        let cheat = file.iter().find(|saved| saved.name == cheat.name).unwrap_or(cheat);
        rows.push(row(cheat, false));
    }
    Ok(serde_json::Value::Array(rows))
}

fn save(data: &Path, program_id: u64, file: &[Cheat]) -> Result<(), String> {
    let path = cheats::path(data, program_id);
    cheats::save(&path, file).map_err(|e| format!("Could not save the cheats to {}: {e}", path.display()))
}

/// Turns a cheat on or off. A database cheat goes into the file when turned on and leaves it when turned off; the
/// player's own stay in it, off.
pub fn set(data: &Path, db: &[u8], program_id: u64, update: bool, name: &str, on: bool) -> Result<(), String> {
    let mut file = cheats::load(&cheats::path(data, program_id));
    let database = database(db, program_id, update)?;
    let from_database = database.iter().find(|cheat| cheat.name == name);
    match file.iter().position(|cheat| cheat.name == name) {
        Some(index) => {
            if on {
                if let Some(why) = &file[index].unsupported {
                    return Err(format!("{name} can't run: {why}"));
                }
            }
            file[index].enabled = on;
            if !on && from_database.is_some_and(|cheat| cheat.lines() == file[index].lines()) {
                file.remove(index);
            }
        }
        None => {
            let mut cheat = from_database.cloned().ok_or_else(|| format!("No cheat named {name} for this game"))?;
            if !on {
                return Ok(());
            }
            if let Some(why) = &cheat.unsupported {
                return Err(format!("{name} can't run: {why}"));
            }
            cheat.enabled = true;
            file.push(cheat);
        }
    }
    save(data, program_id, &file)
}

/// Whether a name is taken, in the file or the database.
fn taken(file: &[Cheat], database: &[Cheat], name: &str) -> bool {
    file.iter().chain(database).any(|cheat| cheat.name == name)
}

/// The player's own cheat, from its name and its code, one "XXXXXXXX YYYYYYYY" line each; turned on.
pub fn add(data: &Path, db: &[u8], program_id: u64, update: bool, name: &str, code: &str) -> Result<(), String> {
    let name = name.trim();
    if name.is_empty() || name.contains(['\n', '\r']) {
        return Err("Give the cheat a name on one line.".to_owned());
    }
    let mut file = cheats::load(&cheats::path(data, program_id));
    if taken(&file, &database(db, program_id, update)?, name) {
        return Err(format!("A cheat named {name} is already in the list."));
    }
    let lines: Vec<String> = code.lines().map(str::trim).filter(|line| !line.is_empty()).map(str::to_owned).collect();
    if lines.is_empty() {
        return Err("Type the cheat's code, one line like 00000000 00000000 each.".to_owned());
    }
    let mut cheat = Cheat::new(name, lines, Vec::new());
    if let Some(why) = &cheat.unsupported {
        return Err(format!("This code can't run: {why}."));
    }
    cheat.enabled = true;
    file.push(cheat);
    save(data, program_id, &file)
}

/// Adds the cheats of a file in Citra's or Luma's format, off, but for those whose names are already in the list.
/// Says what it added.
pub fn import(data: &Path, db: &[u8], program_id: u64, update: bool, text: &str) -> Result<String, String> {
    let found = cheats::parse(text);
    if found.is_empty() {
        return Err("No cheats were found in that file. Citra's [Name] format and Luma's cheats.txt are read.".to_owned());
    }
    let mut file = cheats::load(&cheats::path(data, program_id));
    let database = database(db, program_id, update)?;
    let (mut added, mut there, mut cant_run) = (0, 0, 0);
    for mut cheat in found {
        if taken(&file, &database, &cheat.name) {
            there += 1;
            continue;
        }
        cheat.enabled = false;
        cant_run += cheat.unsupported.is_some() as usize;
        added += 1;
        file.push(cheat);
    }
    if added > 0 {
        save(data, program_id, &file)?;
    }
    let mut said = format!("Added {added} cheat{}.", if added == 1 { "" } else { "s" });
    if there > 0 {
        said += &format!(" {there} with a name already in the list were left out.");
    }
    if cant_run > 0 {
        said += &format!(" {cant_run} use codes 3comp can't run and stay off.");
    }
    Ok(said)
}

/// Removes one of the player's own cheats.
pub fn remove(data: &Path, program_id: u64, name: &str) -> Result<(), String> {
    let mut file = cheats::load(&cheats::path(data, program_id));
    let before = file.len();
    file.retain(|cheat| cheat.name != name);
    if file.len() == before {
        return Err(format!("No cheat named {name} to remove"));
    }
    save(data, program_id, &file)
}

#[cfg(target_os = "android")]
mod jni_bridge {
    use std::path::PathBuf;

    use jni::objects::{JClass, JString};
    use jni::sys::{jboolean, jstring};
    use jni::JNIEnv;

    /// What the app asked for: the game's data folder, the database file, the game's title ID and whether it has an
    /// update installed.
    struct Game {
        data: PathBuf,
        db: PathBuf,
        program_id: u64,
        update: bool,
    }

    impl Game {
        fn database(&self) -> Result<Vec<u8>, String> {
            std::fs::read(&self.db).map_err(|e| format!("The cheats database {} could not be read: {e}", self.db.display()))
        }
    }

    fn text(env: &mut JNIEnv, s: &JString) -> String {
        env.get_string(s).map(String::from).unwrap_or_default()
    }

    fn game(env: &mut JNIEnv, data: &JString, db: &JString, program_id: &JString, update: jboolean) -> Result<Game, String> {
        let id = text(env, program_id);
        let program_id = u64::from_str_radix(&id, 16).map_err(|_| format!("Not a title ID: {id:?}"))?;
        Ok(Game { data: PathBuf::from(text(env, data)), db: PathBuf::from(text(env, db)), program_id, update: update != 0 })
    }

    /// Runs a request, a panic reported as its failure, and gives the app `{"error": ...}` or the request's answer.
    fn answer(env: &mut JNIEnv, run: impl FnOnce() -> Result<serde_json::Value, String> + std::panic::UnwindSafe) -> jstring {
        crate::platform::init_log();
        let result = std::panic::catch_unwind(run).unwrap_or_else(|_| Err("The cheats could not be read: the native code stopped unexpectedly.".to_owned()));
        let json = match result {
            Ok(value) => value,
            Err(error) => {
                log::warn!("cheats: {error}");
                serde_json::json!({ "error": error })
            }
        };
        env.new_string(json.to_string()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    }

    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_Cheats_nativeList<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, data: JString<'a>, db: JString<'a>, program_id: JString<'a>, update: jboolean) -> jstring {
        let game = game(&mut env, &data, &db, &program_id, update);
        answer(&mut env, move || {
            let game = game?;
            Ok(serde_json::json!({ "cheats": super::list(&game.data, &game.database()?, game.program_id, game.update)? }))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_Cheats_nativeSet<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, data: JString<'a>, db: JString<'a>, program_id: JString<'a>, update: jboolean, name: JString<'a>, on: jboolean) -> jstring {
        let game = game(&mut env, &data, &db, &program_id, update);
        let name = text(&mut env, &name);
        answer(&mut env, move || {
            let game = game?;
            super::set(&game.data, &game.database()?, game.program_id, game.update, &name, on != 0).map(|()| serde_json::json!({}))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_Cheats_nativeAdd<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, data: JString<'a>, db: JString<'a>, program_id: JString<'a>, update: jboolean, name: JString<'a>, code: JString<'a>) -> jstring {
        let game = game(&mut env, &data, &db, &program_id, update);
        let (name, code) = (text(&mut env, &name), text(&mut env, &code));
        answer(&mut env, move || {
            let game = game?;
            super::add(&game.data, &game.database()?, game.program_id, game.update, &name, &code).map(|()| serde_json::json!({}))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_Cheats_nativeImport<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, data: JString<'a>, db: JString<'a>, program_id: JString<'a>, update: jboolean, file: JString<'a>) -> jstring {
        let game = game(&mut env, &data, &db, &program_id, update);
        let file = text(&mut env, &file);
        answer(&mut env, move || {
            let game = game?;
            super::import(&game.data, &game.database()?, game.program_id, game.update, &file).map(|said| serde_json::json!({ "said": said }))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_Cheats_nativeRemove<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, data: JString<'a>, db: JString<'a>, program_id: JString<'a>, update: jboolean, name: JString<'a>) -> jstring {
        let game = game(&mut env, &data, &db, &program_id, update);
        let name = text(&mut env, &name);
        answer(&mut env, move || {
            let game = game?;
            super::remove(&game.data, game.program_id, &name).map(|()| serde_json::json!({}))
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const GAME: u64 = 0x0004_0000_0012_3400;
    const DB: &str = r#"{
        "0004000000123400": {"Max money": ["00100000 0001869F"], "Bad": ["D3000001 00000000"], "Same": ["00100004 00000001"]},
        "0004000E00123400": {"Same": ["00100004 00000002"], "Update only": ["00100008 00000003"]},
        "0004000000999900": {"Other game": ["00100000 00000000"]}
    }"#;

    fn folder(name: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("zakuro-cheat-list-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        dir
    }

    fn names(list: &serde_json::Value) -> Vec<String> {
        list.as_array().unwrap().iter().map(|row| row["name"].as_str().unwrap().to_owned()).collect()
    }

    /// The game's cheats and, with its update installed, the update's, one taking the other's name told apart.
    #[test]
    fn the_database_gives_the_games_cheats_and_its_updates() {
        let data = folder("database");
        let list = list(&data, DB.as_bytes(), GAME, false).unwrap();
        assert_eq!(names(&list), ["Bad", "Max money", "Same"]);
        assert!(list[0]["unsupported"].as_str().unwrap().contains("second offset"));
        let list = super::list(&data, DB.as_bytes(), GAME, true).unwrap();
        assert_eq!(names(&list), ["Bad", "Max money", "Same", "Same (update)", "Update only"]);
        assert!(database(b"{", GAME, false).is_err());
    }

    /// Turning a database cheat on writes it to the game's file, on; off takes it out again. The player's own cheat
    /// stays in the file, listed first, and only it can be removed.
    #[test]
    fn cheats_turned_on_and_added_go_in_the_games_file() {
        let data = folder("file");
        let db = DB.as_bytes();
        set(&data, db, GAME, false, "Max money", true).unwrap();
        let file = cheats::load(&cheats::path(&data, GAME));
        assert_eq!((file.len(), file[0].enabled, file[0].lines()), (1, true, &["00100000 0001869F".to_owned()][..]));
        assert!(set(&data, db, GAME, false, "Bad", true).unwrap_err().contains("can't run"));
        assert!(set(&data, db, GAME, false, "Nothing", true).is_err());

        add(&data, db, GAME, false, "Mine", "00100010 00000005\n").unwrap();
        assert!(add(&data, db, GAME, false, "Max money", "00100010 00000005").is_err(), "a name in the database");
        assert!(add(&data, db, GAME, false, "Broken", "0010001 5").is_err());
        let list = list(&data, db, GAME, false).unwrap();
        assert_eq!(names(&list), ["Mine", "Bad", "Max money", "Same"]);
        assert_eq!((list[0]["mine"].as_bool(), list[0]["on"].as_bool(), list[2]["on"].as_bool()), (Some(true), Some(true), Some(true)));

        set(&data, db, GAME, false, "Max money", false).unwrap();
        set(&data, db, GAME, false, "Mine", false).unwrap();
        let file = cheats::load(&cheats::path(&data, GAME));
        assert_eq!((file.len(), file[0].name.as_str(), file[0].enabled), (1, "Mine", false));
        remove(&data, GAME, "Mine").unwrap();
        assert!(remove(&data, GAME, "Mine").is_err());
        std::fs::remove_dir_all(&data).unwrap();
    }

    /// Every cheat of a whole database reads, and those the engine can't run are counted and named. Run with the
    /// database's path in CHEAT_DB: `cargo test -p zakuro-android --lib -- --ignored --nocapture every_cheat`.
    #[test]
    #[ignore = "needs CHEAT_DB, the path of a cheats database"]
    fn every_cheat_in_a_database_reads() {
        let path = std::env::var("CHEAT_DB").expect("CHEAT_DB: the cheats database's path");
        let all: Database = serde_json::from_slice(&std::fs::read(&path).unwrap()).unwrap();
        let (mut count, mut cant_run) = (0, Vec::new());
        for (id, cheats) in &all {
            for (name, lines) in cheats {
                count += 1;
                if let Some(why) = Cheat::new(name, lines.clone(), Vec::new()).unsupported {
                    cant_run.push(format!("{id} {name}: {why}"));
                }
            }
        }
        println!("{} titles, {count} cheats, {} can't run:", all.len(), cant_run.len());
        cant_run.iter().for_each(|line| println!("  {line}"));
        assert!(count > 0);
    }

    /// A Luma file's cheats come in off, a name already listed left out, one with codes the engine can't run counted.
    #[test]
    fn a_cheat_file_is_imported() {
        let data = folder("import");
        let db = DB.as_bytes();
        let said = import(&data, db, GAME, false, "Infinite HP\n00100000 00000063\nMax money\n00100000 00000001\nOdd\nF9000000 00000000\n").unwrap();
        assert_eq!(said, "Added 2 cheats. 1 with a name already in the list were left out. 1 use codes 3comp can't run and stay off.");
        let file = cheats::load(&cheats::path(&data, GAME));
        assert!(file.iter().all(|cheat| !cheat.enabled));
        assert!(import(&data, db, GAME, false, "nothing here").is_err());
        std::fs::remove_dir_all(&data).unwrap();
    }
}
