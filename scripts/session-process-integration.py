#!/usr/bin/env python3
"""Real committed session persistence across host-verified death of a separate test UID.

Runs existing crypto cases first, then kills two LIVE fixture checkpoints per AVD.
Those interrupted checkpoints are NOT JUnit passes. Two readers per AVD assert
common-model restore/absence; HTTP metadata, settings and cache remain fixtures.
"""
from pathlib import Path
import fcntl
import hashlib
import json
import os
import re
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "dev.starfish.core.test"
RUNNER = PACKAGE + "/androidx.test.runner.AndroidJUnitRunner"
TEST = "dev.starfish.platform.SessionProcessIntegrationTest"
APK = ROOT / "shared/build/outputs/apk/androidTest/debug/shared-debug-androidTest.apk"


def parse_checkpoint(text, stage, run, uid):
    # A fresh per-command log, not a prior receipt/OK line, is the protocol input.
    fields = dict(re.findall(r"^INSTRUMENTATION_STATUS: ([a-z_][a-z_0-9]*)=([^\r\n]*)", text, re.M))
    if fields.get("starfish_checkpoint") != stage or fields.get("fixture_run") != run:
        raise RuntimeError("Checkpoint phase/run mismatch")
    try:
        pid, reported_uid = int(fields["fixture_pid"]), int(fields["fixture_uid"])
    except (KeyError, ValueError) as error:
        raise RuntimeError("Missing/malformed process identity") from error
    if reported_uid != uid or uid < 10000 or pid <= 0:
        raise RuntimeError("Checkpoint is not the separate fixture UID/process")
    if not re.fullmatch(r"[0-9a-f]{64}", fields.get("envelope_sha256", "")):
        raise RuntimeError("Missing/malformed committed envelope digest")
    return {"stage": stage, "pid": pid, "uid": uid, "envelopeSha256": fields["envelope_sha256"]}


def require_test_pass(text, code):
    statuses = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)\s*$", text, re.M)
    if code != 0 or statuses.count("0") != 1 or any(int(status) < 0 for status in statuses) or "OK (1 test)" not in text:
        raise RuntimeError("Fixture must actually pass once, not skip/fail or merely exit zero")


def main():
    os.chdir(ROOT)
    home = Path(os.environ.get("ANDROID_HOME", str(Path.home() / "Android/Sdk")))
    adb = str(home / "platform-tools/adb")
    devices = [(os.environ.get("TV_SERIAL", "emulator-5554"), "finesse-tv", "tv"),
               (os.environ.get("PHONE_SERIAL", "emulator-5556"), "finesse-phone", "phone")]
    base = ROOT / "artifacts/session-process-integration"
    base.mkdir(parents=True, exist_ok=True)
    # Serial native fixture drivers only; never race this test UID's state.
    with (base / ".lock").open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        run = str(uuid.uuid4())
        folder = base / run
        folder.mkdir()
        for serial, name, _ in devices:
            actual = subprocess.check_output([adb, "-s", serial, "shell", "getprop", "ro.boot.qemu.avd_name"], text=True).strip()
            if actual != name:
                raise RuntimeError("Refusing process fixtures on a different device")
        # Reuses APK manifest/self-target/no-shared-UID checks and reruns all 7 crypto cases per device.
        with (folder / "crypto.log").open("w") as log:
            subprocess.run(["bash", "scripts/secure-session-integration.sh"], stdout=log, stderr=subprocess.STDOUT, check=True)
        apk_hash = hashlib.sha256(APK.read_bytes()).hexdigest()
        receipt = {"run": run, "testPackage": PACKAGE, "testApkSha256": apk_hash,
                   "readerAcceptanceTests": 0, "intentionallyKilledCheckpoints": 0, "cleanupOnlyTests": 0,
                   "complete": False, "devices": [],
                   "scope": "Synthetic encrypted sessions in self-targeted UID; actual common model and production SessionStore/Keystore. MockEngine metadata/logout is NOT live authentication/revocation; cache/settings are fixture adapters. Fully verified removal before death is NOT crash-durable deletion intent or power-loss proof."}
        for serial, _, label in devices:
            target = folder / label
            target.mkdir()
            uid_listing = subprocess.check_output([adb, "-s", serial, "shell", "pm", "list", "packages", "-U", "dev.starfish"], text=True)
            (target / "packages.log").write_text(uid_listing)
            match = re.search(r"^package:dev\.starfish\.core\.test uid:(\d+)\s*$", uid_listing, re.M)
            if not match:
                raise RuntimeError("Separate installed fixture UID not found")
            uid = int(match[1])
            device = {"label": label, "serial": serial, "uid": uid, "killed": [], "passed": []}
            receipt["devices"].append(device)

            def shell(*args, timeout=20):
                return subprocess.run([adb, "-s", serial, "shell", *args], text=True,
                                      stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)

            def command(method):
                return [adb, "-s", serial, "shell", "am", "instrument", "-w", "-r",
                        "-e", "disableAnalytics", "true", "-e", "fixtureRun", run,
                        "-e", "class", TEST + "#" + method, RUNNER]

            def passed(method, stage=None, cleanup=False):
                output = subprocess.run(command(method), text=True, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, timeout=45)
                (target / (method + ".log")).write_text(output.stdout)
                require_test_pass(output.stdout, output.returncode)
                if cleanup:
                    receipt["cleanupOnlyTests"] += 1
                else:
                    proof = parse_checkpoint(output.stdout, stage, run, uid)
                    killed = device["killed"][-1]
                    if proof["pid"] == killed["pidAliveBeforeStop"] or proof["envelopeSha256"] != killed["envelopeSha256"]:
                        raise RuntimeError("Reader must be a fresh process with the same committed fixture digest")
                    proof["method"] = method
                    receipt["readerAcceptanceTests"] += 1
                    device["passed"].append(proof)

            def kill_checkpoint(method, stage):
                log_path = target / (method + ".log")
                with log_path.open("w") as log:
                    child = subprocess.Popen(command(method), stdout=log, stderr=subprocess.STDOUT)
                    try:
                        deadline = time.monotonic() + 40
                        while True:
                            text = log_path.read_text()
                            if "INSTRUMENTATION_STATUS_CODE: 2" in text:
                                break
                            if child.poll() is not None or time.monotonic() > deadline:
                                raise RuntimeError("Live committed checkpoint was not reached: " + stage)
                            time.sleep(.1)
                        proof = parse_checkpoint(text, stage, run, uid)
                        pid = proof["pid"]
                        live = shell("pidof", PACKAGE)
                        if live.returncode != 0 or live.stdout.strip() != str(pid):
                            raise RuntimeError("Checkpoint must still be alive before host force-stop")
                        # PACKAGE is fixed, not caller/marker-controlled. Never force-stop a viewer.
                        stopped = shell("am", "force-stop", PACKAGE)
                        if stopped.returncode != 0:
                            raise RuntimeError("Unable to stop fixture process")
                        for _ in range(100):
                            if not shell("pidof", PACKAGE).stdout.strip():
                                break
                            time.sleep(.1)
                        else:
                            raise RuntimeError("Fixture process survived force-stop")
                        code = child.wait(timeout=15)
                        item = {"stage": stage, "pidAliveBeforeStop": pid, "uid": uid,
                                "pidAbsentAfterStop": True, "adbInstrumentationExit": code,
                                "outcome": "intentionally-forced-stop-not-a-JUnit-pass",
                                "envelopeSha256": proof["envelopeSha256"]}
                        device["killed"].append(item)
                        receipt["intentionallyKilledCheckpoints"] += 1
                        (target / (stage + "-death.json")).write_text(json.dumps(item, indent=2) + "\n")
                    finally:
                        if child.poll() is None:
                            shell("am", "force-stop", PACKAGE)
                            child.wait(timeout=15)

            try:
                kill_checkpoint("writeEncryptedConnectionAndWaitForHostDeath", "saved")
                passed("restoreEncryptedConnectionInCommonModelAfterForcedDeath", "restored")
                kill_checkpoint("verifiedCommonSignOutAndWaitForHostDeath", "removed")
                passed("verifiedRemovalStaysAbsentInCommonModelAfterForcedDeath", "absent")
            finally:
                # Test-side package/UID/run guards apply here as well; no pm clear or key access through adb.
                passed("cleanFixture", cleanup=True)
                (folder / "receipt.json").write_text(json.dumps(receipt, indent=2) + "\n")
        assert receipt["readerAcceptanceTests"] == 4
        assert receipt["intentionallyKilledCheckpoints"] == 4
        assert receipt["cleanupOnlyTests"] == 2
        receipt["complete"] = True  # Only this fixture protocol, NEVER the three-app goal.
        (folder / "receipt.json").write_text(json.dumps(receipt, indent=2) + "\n")
        (base / "latest.json").write_text(json.dumps({"run": run, "receipt": str(folder.relative_to(ROOT) / "receipt.json")}, indent=2) + "\n")
        print("PASS: 4 process-persistence reader cases, 4 verified live-process deaths, 2 cleanup-only cases; 14 crypto cases rerun.")
        print(folder.relative_to(ROOT))


if __name__ == "__main__":
    main()
