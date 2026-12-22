"""Builds Trawl's ad blocker (native/shield) for every phone type the app ships for.

Needs Rust with the four Android targets, and an Android NDK. The results go to
app/src/main/jniLibs and are committed, so that building the app itself needs neither.

    python tools/build_shield.py --ndk <folder of the NDK> [--cargo <cargo>]
"""
import argparse, os, pathlib, shutil, subprocess, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
TARGETS = {
    "arm64-v8a": ("aarch64-linux-android", "aarch64-linux-android24"),
    "armeabi-v7a": ("armv7-linux-androideabi", "armv7a-linux-androideabi24"),
    "x86": ("i686-linux-android", "i686-linux-android24"),
    "x86_64": ("x86_64-linux-android", "x86_64-linux-android24"),
}

ap = argparse.ArgumentParser()
ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME"), required="ANDROID_NDK_HOME" not in os.environ)
ap.add_argument("--cargo", default="cargo")
ap.add_argument("--only", choices=TARGETS)
a = ap.parse_args()
tools = next((pathlib.Path(a.ndk) / "toolchains/llvm/prebuilt").iterdir()) / "bin"
end = ".cmd" if os.name == "nt" else ""
env = dict(os.environ)
env.setdefault("CARGO_TARGET_DIR", str(ROOT / "native/shield/target"))
# The folder names of whoever built it have no business in the library.
home = pathlib.Path(env.get("CARGO_HOME", pathlib.Path.home() / ".cargo"))
flags = f"-C link-arg=-Wl,-z,max-page-size=16384 --remap-path-prefix={home}=cargo --remap-path-prefix={ROOT}=trawl"
for abi, (target, clang) in TARGETS.items():
    if a.only and a.only != abi:
        continue
    name = target.upper().replace("-", "_")
    env[f"CARGO_TARGET_{name}_LINKER"] = str(tools / f"{clang}-clang{end}")
    env[f"CARGO_TARGET_{name}_RUSTFLAGS"] = flags
    r = subprocess.run([a.cargo, "build", "--release", "--locked", "--target", target], cwd=ROOT / "native/shield", env=env)
    if r.returncode:
        sys.exit(r.returncode)
    to = ROOT / "app/src/main/jniLibs" / abi
    to.mkdir(parents=True, exist_ok=True)
    shutil.copy2(pathlib.Path(env["CARGO_TARGET_DIR"]) / target / "release/libtrawlshield.so", to)
    print(abi, (to / "libtrawlshield.so").stat().st_size // 1024, "KB")
