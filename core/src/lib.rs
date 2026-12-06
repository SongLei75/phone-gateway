//! 平台无关的客户端消息解析、命令路由及命令鉴权。
//! Android JNI 仅提供窄接口，不包含任何 Android 系统业务。
pub mod command;
pub mod message;
pub mod security;

use jni::{
    JNIEnv,
    objects::{JObject, JString},
    sys::jstring,
};
use serde_json::json;

fn jni_result<'a>(env: &mut JNIEnv<'a>, result: serde_json::Value) -> jstring {
    match env.new_string(result.to_string()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn from_java(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Result<String, String> {
    env.get_string(value)
        .map(|s| s.into())
        .map_err(|_| "invalid Java string".to_owned())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_phonegateway_android_core_NativeCore_inspect(
    mut env: JNIEnv,
    _this: JObject,
    content_type: JString,
    raw: JString,
    secret: JString,
    now: jni::sys::jlong,
) -> jstring {
    let result = (|| {
        let ct = from_java(&mut env, &content_type)?;
        let raw = from_java(&mut env, &raw)?;
        let secret = from_java(&mut env, &secret)?;
        message::parse_incoming(&ct, &raw, &secret, now)
    })();
    jni_result(
        &mut env,
        result.unwrap_or_else(|e| json!({"kind":"error","message":e})),
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_phonegateway_android_core_NativeCore_parseLocal(
    mut env: JNIEnv,
    _this: JObject,
    raw: JString,
) -> jstring {
    let result = from_java(&mut env, &raw)
        .and_then(|s| command::parse(&s).map_err(str::to_owned))
        .map(|cmd| json!({"kind":"command","id":"local","name":cmd.name,"args":cmd.args}));
    jni_result(
        &mut env,
        result.unwrap_or_else(|e| json!({"kind":"error","message":e})),
    )
}
