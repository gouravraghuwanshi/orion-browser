//! JNI bridge between Ember (Kotlin) and Brave's adblock-rust engine.
//! Kotlin side: app.ember.browser.adblock.AdblockNative
//!
//! Engines are passed to Kotlin as opaque `jlong` handles (Box<Engine> pointers).

use std::collections::HashSet;

use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;
use jni::objects::{JByteArray, JClass, JObjectArray, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;

// The engine is used from several threads at once (read only), so it must be Sync.
const _: fn() = || {
    fn assert_sync<T: Sync + Send>() {}
    assert_sync::<Engine>();
};

fn engine<'a>(h: jlong) -> Option<&'a Engine> {
    if h == 0 {
        None
    } else {
        Some(unsafe { &*(h as *const Engine) })
    }
}

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(|s| s.into()).unwrap_or_default()
}

fn jstr_array(env: &mut JNIEnv, arr: &JObjectArray) -> Vec<String> {
    if arr.is_null() {
        return Vec::new();
    }
    let len = env.get_array_length(arr).unwrap_or(0);
    let mut out = Vec::with_capacity(len as usize);
    for i in 0..len {
        if let Ok(obj) = env.get_object_array_element(arr, i) {
            let js = JString::from(obj);
            out.push(jstr(env, &js));
            let _ = env.delete_local_ref(js);
        }
    }
    out
}

fn new_jstring(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// Build an engine from the text of several filter lists.
#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_createFromLists(
    mut env: JNIEnv,
    _c: JClass,
    lists: JObjectArray,
) -> jlong {
    let lists = jstr_array(&mut env, &lists);
    let mut fs = FilterSet::new(false);
    for l in lists {
        fs.add_filter_list(l, ParseOptions::default());
    }
    Box::into_raw(Box::new(Engine::new_with_filter_set(fs))) as jlong
}

/// Load an engine from bytes produced by `serialize`. Returns 0 on failure.
#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_deserialize(
    env: JNIEnv,
    _c: JClass,
    data: JByteArray,
) -> jlong {
    let bytes = match env.convert_byte_array(&data) {
        Ok(b) => b,
        Err(_) => return 0,
    };
    let mut e = Engine::new_with_filter_set(FilterSet::new(false));
    match e.deserialize(&bytes) {
        Ok(()) => Box::into_raw(Box::new(e)) as jlong,
        Err(_) => 0,
    }
}

#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_serialize<'a>(
    env: JNIEnv<'a>,
    _c: JClass,
    h: jlong,
) -> JByteArray<'a> {
    let data = engine(h).map(|e| e.serialize()).unwrap_or_default();
    env.byte_array_from_slice(&data)
        .unwrap_or_else(|_| JByteArray::default())
}

#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_destroy(
    _env: JNIEnv,
    _c: JClass,
    h: jlong,
) {
    if h != 0 {
        unsafe { drop(Box::from_raw(h as *mut Engine)) };
    }
}

/// Returns 0 = allow, 1 = block, 2 = block but "important"/redirect not supported yet (treated as block).
#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_check(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    url: JString,
    source: JString,
    rtype: JString,
) -> jint {
    let Some(e) = engine(h) else { return 0 };
    let url = jstr(&mut env, &url);
    let source = jstr(&mut env, &source);
    let rtype = jstr(&mut env, &rtype);
    let Ok(req) = Request::new(&url, &source, &rtype, "GET") else {
        return 0;
    };
    let r = e.check_network_request(&req);
    if r.filter.is_some() && r.exception.is_none() {
        1
    } else {
        0
    }
}

/// Cosmetic resources for a page URL as JSON:
/// {"hide":[...], "exceptions":[...], "generichide":bool, "script":"..."}
#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_cosmetic(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    url: JString,
) -> jstring {
    let Some(e) = engine(h) else {
        return new_jstring(&mut env, "{}");
    };
    let url = jstr(&mut env, &url);
    let r = e.url_cosmetic_resources(&url);
    let json = serde_json::json!({
        "hide": r.hide_selectors,
        "exceptions": r.exceptions,
        "generichide": r.generichide,
        "script": r.injected_script,
    });
    new_jstring(&mut env, &json.to_string())
}

/// Generic hide selectors for the classes / ids seen on a page. Returns a JSON array.
#[no_mangle]
pub extern "system" fn Java_app_ember_browser_adblock_AdblockNative_hiddenClassIdSelectors(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    classes: JObjectArray,
    ids: JObjectArray,
    exceptions: JObjectArray,
) -> jstring {
    let Some(e) = engine(h) else {
        return new_jstring(&mut env, "[]");
    };
    let classes = jstr_array(&mut env, &classes);
    let ids = jstr_array(&mut env, &ids);
    let exceptions: HashSet<String> = jstr_array(&mut env, &exceptions).into_iter().collect();
    let sel = e.hidden_class_id_selectors(&classes, &ids, &exceptions);
    new_jstring(&mut env, &serde_json::to_string(&sel).unwrap_or_else(|_| "[]".into()))
}
