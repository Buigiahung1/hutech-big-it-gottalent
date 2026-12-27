"""Build and verify a staged Android candidate before publishing its matched assets."""

import os
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path
from common import ROOT, PROJECT, PACK, check_file, digest, read, sha, write

APP = "com.uth.smsguard.zaloprotect.field.debug"
CERT = "3d84c86210806d2b0be53386c17c713770a237e2f1debc0c212723b18edc7b28"


def verify(apk, expected, tools, log):
    results = []
    for name, args in (
        ("aapt", ["dump", "badging"]),
        ("apksigner", ["verify", "--verbose", "--print-certs"]),
    ):
        suffix = (".bat" if name == "apksigner" else ".exe") if os.name == "nt" else ""
        res = subprocess.run(
            [str(tools / (name + suffix)), *args, str(apk)],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            encoding="utf-8",
            errors="replace",
        )
        log.write(res.stdout + f"\nexit={res.returncode}\n")
        res.check_returncode()
        results.append(res.stdout)
    metadata, cert = results
    if (
        not metadata.startswith(f"package: name='{APP}' versionCode='14' versionName='1.4.0'")
        or f"Signer #1 certificate SHA-256 digest: {CERT}" not in cert
        or "Verified using v2 scheme (APK Signature Scheme v2): true" not in cert
        or "Number of signers: 1" not in cert
    ):
        raise ValueError("INVALID Vivo debug package/version/signer")
    with zipfile.ZipFile(apk) as z:
        for name in PACK:
            path = "assets/" + name
            if (
                z.namelist().count(path) != 1
                or z.getinfo(path).compress_type != zipfile.ZIP_STORED
                or digest(z.read(path)) != expected[name]
            ):
                raise ValueError("INVALID packaged model")
        for lib in ("libonnxruntime.so", "libtensorflowlite_jni.so"):
            if f"lib/arm64-v8a/{lib}" not in z.namelist():
                raise ValueError("missing Vivo native library")
    return dict(
        apk_sha256=sha(apk),
        applicationId=APP,
        versionCode=14,
        versionName="1.4.0",
        cert_sha256=CERT,
        assets={k: expected[k] for k in PACK},
    )


def build(candidate, assets, report, offline):
    if (
        report.get("approved") is not True
        or report.get("reasons")
        or report.get("run") != candidate.name
    ):
        raise ValueError("blocked build: unapproved run")
    if report != read(candidate / "evaluation.json"):
        raise ValueError("invalid evaluation metadata")
    from model_training import gate, hashes

    if hashes(candidate) != report["sha256"]:
        raise ValueError("candidate bytes changed")
    for split in ("validation", "golden"):
        scores = report[split]
        if set(scores) != {"qr", "sms"} or gate(split, scores):
            raise ValueError("blocked build: quality regression")
    cfg = read(ROOT / "local.json") if (ROOT / "local.json").exists() else {}
    env = os.environ.copy()
    env.pop("URLHAUS_AUTH_KEY", None)
    sdk = Path(cfg.get("sdk", env.get("ANDROID_HOME", "")))
    tools = sdk / "build-tools" / "35.0.0"
    if not tools.is_dir():
        raise ValueError("BLOCKED configure sdk with build-tools/35.0.0")
    env["ANDROID_HOME"] = env["ANDROID_SDK_ROOT"] = str(sdk)
    if "android_user_home" in cfg:
        env["ANDROID_USER_HOME"] = cfg["android_user_home"]
        env.pop("ANDROID_PREFS_ROOT", None)
    if "gradle_home" in cfg:
        env["GRADLE_USER_HOME"] = cfg["gradle_home"]
    key = Path.home() / ".android/debug.keystore"
    if not key.is_file():
        raise ValueError("BLOCKED existing debug key required")
    module = assets.parents[2]
    with tempfile.TemporaryDirectory(dir=cfg.get("build_temp")) as tmp:
        dest = Path(tmp)
        for n in ("build.gradle.kts", "settings.gradle.kts", "gradle.properties"):
            shutil.copyfile(PROJECT / n, dest / n)
        app = dest / module.relative_to(PROJECT)
        app.mkdir(parents=True)
        shutil.copyfile(module / "build.gradle.kts", app / "build.gradle.kts")
        for part in ("src", "libs"):
            shutil.copytree(module / part, app / part)
        for name in PACK:
            shutil.copyfile(
                check_file(candidate / name, report["sha256"][name]), app / "src/main/assets" / name
            )
        script = dest / "debug.gradle"
        script.write_text(
            """allprojects { p ->
    p.plugins.withId("com.android.application") {
        p.android.signingConfigs.getByName("debug").storeFile =
            new File(System.getProperty("user.home"), ".android/debug.keystore")
    }
}
""",
            encoding="ascii",
        )
        gradle = cfg.get("gradle", str(PROJECT / ("gradlew.bat" if os.name == "nt" else "gradlew")))
        cmd = [
            gradle,
            "--no-daemon",
            "--max-workers=2",
            "--console=plain",
            "--init-script",
            str(script),
            "-Pkotlin.compiler.execution.strategy=in-process",
            "-Pkotlin.incremental=false",
        ]
        if offline:
            cmd.append("--offline")
        cmd += [":app:lintDebug", ":app:assembleDebug"]
        with (candidate / "build.log").open("x", encoding="utf8") as log:
            log.write(str(cmd) + "\n")
            log.flush()
            result = subprocess.run(
                cmd, cwd=dest, stdout=log, stderr=subprocess.STDOUT, env=env, timeout=1200
            )
            log.write(f"\nexit={result.returncode}\n")
            result.check_returncode()
            apk = app / "build/outputs/apk/debug/app-debug.apk"
            verified = verify(apk, report["sha256"], tools, log)
            target = candidate / "app-debug.apk"
            with apk.open("rb") as src, target.open("xb") as dst:
                shutil.copyfileobj(src, dst)
            check_file(target, verified["apk_sha256"])
            write(candidate / "apk.json", verified)
            return verified
