#!/usr/bin/env python3
"""WatchArt Lab helpers. Run from any directory with Python 3.9+."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import gzip
import zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / ".tools"
SDK = LOCAL / "sdk"
if not SDK.is_dir():
    SDK = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or ROOT / "sdk")
LAB = "dev.watchart.tv.pluginlab"
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"


def run(*args, timeout=30):
    result = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    if result.returncode:
        raise SystemExit(f"{Path(args[0]).name} failed ({result.returncode})")
    return result.stdout.strip()


def build(offline):
    env = os.environ.copy()
    for key, path in {"JAVA_HOME": LOCAL / "jdk/Contents/Home", "ANDROID_HOME": SDK,
                      "GRADLE_USER_HOME": LOCAL / "gradle-home", "ANDROID_USER_HOME": LOCAL / "android"}.items():
        if path.is_dir():
            env[key] = str(path)
    log = ROOT / "dist/lab-build.log"
    log.parent.mkdir(exist_ok=True)
    cmd = ["./gradlew", "-PpluginLab", ":app:testDebugUnitTest", ":app:assembleDebug"]
    if offline:
        cmd.append("--offline")
    with log.open("w") as out:
        status = subprocess.run(cmd, cwd=ROOT, env=env, stdout=out, stderr=subprocess.STDOUT)
    if status.returncode:
        raise SystemExit(f"Build failed. See {log}")
    aapt = SDK / "build-tools/35.0.0/aapt"
    package = run(aapt, "dump", "badging", APK).splitlines()[0]
    if not package.startswith(f"package: name='{LAB}'"):
        raise SystemExit("Unexpected APK package. Installation blocked.")
    with zipfile.ZipFile(APK) as apk:
        seed = ROOT / "app/src/main/assets/media.db.gz"
        if "assets/media.db" not in apk.namelist() or apk.read("assets/media.db") != gzip.decompress(seed.read_bytes()):
            raise SystemExit("Missing or incorrect media index in Lab APK")
    suites = [ET.parse(p).getroot() for p in (ROOT / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml")]
    counts = {key: sum(int(s.get(key, 0)) for s in suites) for key in ("tests", "skipped", "failures", "errors")}
    print(json.dumps({"apk": str(APK.relative_to(ROOT)), "package": LAB, **counts}), flush=True)


def device():
    serial = os.getenv("WATCHART_TV")
    if not serial and (ROOT / ".env").exists():
        for line in (ROOT / ".env").read_text().splitlines():
            if line.startswith("WATCHART_TV="):
                serial = line.partition("=")[2].strip()
                break
    if not serial:
        raise SystemExit("Set WATCHART_TV to the TV serial from adb devices.")
    adb = SDK / "platform-tools/adb"
    target = [adb, "-s", serial]
    if serial not in run(adb, "devices").split() and ":" in serial:
        run(adb, "connect", serial, timeout=10)
    if run(*target, "get-state") != "device":
        raise SystemExit("Check TV connection and ADB authorization.")
    return target


def history(adb):
    xml = run(*adb, "exec-out", "run-as", LAB, "cat", "shared_prefs/history.xml")
    if not xml.startswith("<"):
        return {}
    rows = json.loads(ET.fromstring(xml).findtext("string[@name='recent']", "[]"))
    return {row["id"]: row for row in rows}


def summary(log):
    events = {}
    current = None
    for run_id, attempt, ms, event in re.findall(r"run=(\d+) attempt=(\d+) ms=(\d+) event=(\w+)", log):
        if current != run_id:
            events = {}
        elif attempt != events.get("attempt"):
            events = {k: v for k, v in events.items() if k in ("watch", "direct", "episode", "start_over")}
        current = run_id
        events["attempt"] = attempt
        events[event] = int(ms)
    if not events:
        return {"trace": "unavailable"}
    return {"attempt": int(events["attempt"]), "fullscreen_ms": events.get("fullscreen_draw"),
            "first_frame_ms": events.get("video_frame"), "advancing_ms": events.get("clock_advancing"),
            "errors": [e for e in ("episode_mismatch", "load_error", "fullscreen_timeout",
                                   "lookup_error", "no_match", "no_target") if e in events]}


def resume_matches(old, new, seconds):
    if not old or not new or old.get("updated") == new.get("updated"):
        return None
    if any(old.get(k) != new.get(k) for k in ("season", "episode")):
        return False
    delta = new.get("time", 0) - old.get("time", 0)
    return 0 < delta <= seconds + 2


def diagnose(adb, play, seconds, resume_id):
    pid = run(*adb, "shell", "pidof", LAB)
    if not pid.isdigit():
        raise SystemExit("Open WatchArt Lab first.")
    logcat = [*adb, "logcat", "--pid=" + pid, "-s", "WatchArtStartup:I"]
    if play:
        before = history(adb)
        if resume_id and not before.get(resume_id, {}).get("time"):
            raise SystemExit("No saved position for this ID.")
        focus = run(*adb, "shell", "dumpsys window | grep mCurrentFocus")
        if LAB + "/" not in focus:
            raise SystemExit("WatchArt Lab must be in the foreground.")
        # Keep the trace even when the TV's small log buffer rolls over.
        with subprocess.Popen([*logcat, "-T", "1"], stdout=subprocess.PIPE, text=True) as stream:
            try:
                time.sleep(0.4)
                run(*adb, "shell", "input", "keyevent", "23")
                time.sleep(seconds)
            finally:
                stream.terminate()
                log = stream.communicate()[0]
        # Discard the possible single pre-existing log line.
        if not re.search(r"attempt=0 ms=\d+ event=(watch|episode|direct|start_over)\b", log):
            log = ""
    else:
        log = run(*logcat, "-d")
    result = summary(log)
    rows = history(adb)
    if rows:
        key = next(iter(rows))
        last = rows[key]
        result["last_saved"] = {k: last.get(k) for k in ("season", "episode", "time")}
        if play and key in before and last.get("updated") != before[key].get("updated"):
            old = before[key]
            result["previous"] = {k: old.get(k) for k in ("season", "episode", "time")}
    if resume_id:
        result["resume_consistent"] = resume_matches(before[resume_id], rows.get(resume_id), seconds)
    print(json.dumps(result))
    if play and (result.get("advancing_ms") is None or result["errors"] or not result["fullscreen_ms"]
                 or (resume_id and not result["resume_consistent"])):
        raise SystemExit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("build", "install"):
        sub = commands.add_parser(name, help="Test and build Lab" + (" and install via ADB" if name == "install" else ""))
        sub.add_argument("--offline", action="store_true", help="Use cached Gradle dependencies")
    commands.add_parser("diagnose", help="Read recent Lab timing and last saved position only")
    play = commands.add_parser("play", help="Press OK once on a focused Lab playback button and record timing")
    play.add_argument("--seconds", default=25, type=int, choices=range(5, 121), metavar="5..120")
    play.add_argument("--resume-id", type=int, help="Compare saved progress for this source ID before and after OK")
    args = parser.parse_args()
    if args.command in ("build", "install"):
        build(args.offline)
        if args.command == "install":
            print(run(*device(), "install", "-r", APK, timeout=180))
    else:
        diagnose(device(), args.command == "play", getattr(args, "seconds", 0), getattr(args, "resume_id", None))


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.TimeoutExpired, ET.ParseError, ValueError) as error:
        raise SystemExit(f"Lab command failed ({type(error).__name__}). Check SDK, TV and Lab data.") from None
