//! Trawl's ad blocker: Brave's `adblock` engine behind a few calls the app can make.
//!
//! Everything in and out is text, and nothing here may take the app down: a panic or bad input reads
//! as "nothing to block".

use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::resources::{PermissionMask, Resource};
use adblock::Engine;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::sync::RwLock;

/// uBlock's most powerful scripts, such as those that set cookies, are for its own lists only.
const TRUSTED: PermissionMask = PermissionMask::from_bits(1);

static ENGINE: RwLock<Option<Engine>> = RwLock::new(None);

/// Reads every `.txt` list in `lists` and writes the finished engine to `out`.
pub fn build(lists: &Path, out: &Path) -> Option<()> {
    let mut set = FilterSet::new(false);
    let mut names: Vec<_> = std::fs::read_dir(lists)
        .ok()?
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.extension().is_some_and(|x| x == "txt"))
        .collect();
    names.sort();
    if names.is_empty() {
        return None;
    }
    for name in names {
        let ours = name.file_name().is_some_and(|n| n.to_string_lossy().starts_with("ubo-"));
        let permissions = if ours { TRUSTED } else { PermissionMask::default() };
        let text = String::from_utf8_lossy(&std::fs::read(name).ok()?).into_owned();
        set.add_filter_list(text, ParseOptions { permissions, ..Default::default() });
    }
    let engine = Engine::new_with_filter_set(set);
    // Whole or not at all: a half-written engine must never be loaded.
    let part = out.with_extension("part");
    std::fs::write(&part, engine.serialize()).ok()?;
    std::fs::rename(&part, out).ok()
}

pub fn open(engine: &Path, resources: &Path) -> Option<Engine> {
    let mut ready = Engine::new_with_filter_set(FilterSet::new(false));
    ready.deserialize(&std::fs::read(engine).ok()?).ok()?;
    if let Some(all) = std::fs::read(resources)
        .ok()
        .and_then(|b| serde_json::from_slice::<Vec<Resource>>(&b).ok())
    {
        ready.use_resources(all);
    }
    Some(ready)
}

/// Empty: let it through. "block": refuse it. "data:...": answer with this harmless stand-in.
pub fn verdict(engine: &Engine, url: &str, page: &str, kind: &str) -> String {
    let Ok(request) = Request::new(url, page, kind, "GET") else {
        return String::new();
    };
    let result = engine.check_network_request(&request);
    if result.exception.is_some() && !result.important {
        return String::new();
    }
    match (result.redirect, result.filter) {
        (Some(stand_in), _) => stand_in,
        (None, Some(_)) => "block".into(),
        _ => String::new(),
    }
}

/// What to hide on a page, and the script that disarms it, as JSON.
pub fn page(engine: &Engine, url: &str) -> String {
    let r = engine.url_cosmetic_resources(url);
    serde_json::json!({
        "hide": r.hide_selectors,
        "except": r.exceptions,
        "generic": !r.generichide,
        "script": r.injected_script,
    })
    .to_string()
}

/// The general hiding rules for the classes and ids a page really uses, as a JSON list.
pub fn general(engine: &Engine, seen: &str) -> String {
    let v: serde_json::Value = serde_json::from_str(seen).unwrap_or_default();
    let list = |key: &str| -> Vec<String> {
        v[key]
            .as_array()
            .map(|a| a.iter().filter_map(|x| x.as_str().map(String::from)).collect())
            .unwrap_or_default()
    };
    let except = list("except").into_iter().collect();
    serde_json::json!(engine.hidden_class_id_selectors(list("classes"), list("ids"), &except)).to_string()
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(|s| s.into()).unwrap_or_default()
}

fn with(ask: impl FnOnce(&Engine) -> String) -> String {
    catch_unwind(AssertUnwindSafe(|| {
        ENGINE.read().ok().and_then(|e| e.as_ref().map(ask)).unwrap_or_default()
    }))
    .unwrap_or_default()
}

fn answer(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_junkfood_seal_util_ShieldEngine_build(
    mut env: JNIEnv, _: JClass, lists: JString, out: JString,
) -> jboolean {
    let (lists, out) = (text(&mut env, &lists), text(&mut env, &out));
    catch_unwind(|| build(Path::new(&lists), Path::new(&out)).is_some()).unwrap_or(false) as jboolean
}

#[no_mangle]
pub extern "system" fn Java_com_junkfood_seal_util_ShieldEngine_open(
    mut env: JNIEnv, _: JClass, engine: JString, resources: JString,
) -> jboolean {
    let (engine, resources) = (text(&mut env, &engine), text(&mut env, &resources));
    let ready = catch_unwind(|| open(Path::new(&engine), Path::new(&resources))).ok().flatten();
    let ok = ready.is_some();
    if ok {
        if let Ok(mut now) = ENGINE.write() {
            *now = ready;
        }
    }
    ok as jboolean
}

#[no_mangle]
pub extern "system" fn Java_com_junkfood_seal_util_ShieldEngine_verdict(
    mut env: JNIEnv, _: JClass, url: JString, page: JString, kind: JString,
) -> jstring {
    let (url, page, kind) = (text(&mut env, &url), text(&mut env, &page), text(&mut env, &kind));
    let said = with(|e| verdict(e, &url, &page, &kind));
    answer(&mut env, said)
}

#[no_mangle]
pub extern "system" fn Java_com_junkfood_seal_util_ShieldEngine_page(
    mut env: JNIEnv, _: JClass, url: JString,
) -> jstring {
    let url = text(&mut env, &url);
    let said = with(|e| page(e, &url));
    answer(&mut env, said)
}

#[no_mangle]
pub extern "system" fn Java_com_junkfood_seal_util_ShieldEngine_general(
    mut env: JNIEnv, _: JClass, seen: JString,
) -> jstring {
    let seen = text(&mut env, &seen);
    let said = with(|e| general(e, &seen));
    answer(&mut env, said)
}
