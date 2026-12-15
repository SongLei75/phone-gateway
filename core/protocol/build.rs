use serde_json::Value;
use std::{env, fs, path::PathBuf};

fn main() {
    println!("cargo:rerun-if-changed=wire.json");
    // The same constants are embedded in the Shortcuts adapter. No runtime schema parser.
    let spec: Value = serde_json::from_str(include_str!("wire.json")).unwrap();
    // JS must accept exactly the ranges represented by the Rust command fields.
    assert_eq!(spec["SIM_SLOT_MAX"], u32::MAX);
    assert_eq!(spec["SMS_SLOT_MAX"], u16::MAX);
    assert_eq!(spec["SUBSCRIPTION_MAX"], i32::MAX);
    let mut code = String::new();
    for (key, value) in spec.as_object().unwrap() {
        let ty = match value {
            Value::String(_) => "&str",
            Value::Number(n) if n.is_u64() => "usize",
            _ => panic!("invalid wire constant: {key}"),
        };
        code.push_str(&format!("pub const {key}: {ty} = {value};\n"));
    }
    let out = PathBuf::from(env::var_os("OUT_DIR").unwrap());
    fs::write(out.join("wire.rs"), code).unwrap();
}
