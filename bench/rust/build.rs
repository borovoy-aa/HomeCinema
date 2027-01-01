use std::{env, fs, path::PathBuf};

fn main() -> std::io::Result<()> {
    // Keep private helpers and all benchmark dependencies out of the APK.
    // Compile a fresh copy as one module with child benchmarks, preserving
    // crate-relative imports and allowing the bench to call the real parsers.
    let root = PathBuf::from(env::var_os("CARGO_MANIFEST_DIR").unwrap());
    let src = root.join("../../native/metrics/src");
    let out = PathBuf::from(env::var_os("OUT_DIR").unwrap());
    println!("cargo:rerun-if-changed={}", src.display());
    for entry in fs::read_dir(&src)? {
        let path = entry?.path();
        if path.extension().is_some_and(|ext| ext == "rs") {
            fs::copy(&path, out.join(path.file_name().unwrap()))?;
        }
    }
    let bench = root.join("metrics.rs");
    let file = out.join("lib.rs");
    let code = fs::read_to_string(&file)?;
    fs::write(
        &file,
        format!("{code}\n#[path = {bench:?}] pub mod bench;\n"),
    )?;
    fs::write(
        out.join("import.rs"),
        format!("#[path = {file:?}] mod subject;\n"),
    )
}
