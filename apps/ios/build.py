#!/usr/bin/env python3
"""Compile the real SwiftUI app against a local Apple SDK and StarfishCore.

Linux device build only, unsigned. No SDK acquisition, fake modules, signing or
installation. --typecheck-only does not link an app and may use a header-only
framework. Xcode remains the simulator/native-test build path.
"""
import argparse
import hashlib
import json
import plistlib
import re
import shutil
import struct
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CORE = "StarfishCore"


def settings(root=ROOT):
    """This deliberately supports constant settings only, not Xcode evaluation."""
    values = {}
    for line in (root / "Configuration/Config.xcconfig").read_text().splitlines():
        line = line.split("//", 1)[0].strip()
        if not line:
            continue
        key, separator, value = line.partition("=")
        if not separator or not re.fullmatch(r"[A-Z_]+", key.strip()):
            raise ValueError("Expected a constant KEY = value in Config.xcconfig")
        if "$" in value or ";" in value or key.strip() in values:
            raise ValueError("Duplicate or nonconstant setting in Config.xcconfig")
        values[key.strip()] = value.strip()
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*", values["PRODUCT_NAME"]):
        raise ValueError("PRODUCT_NAME must also be a Swift module name")
    for key in ("IPHONEOS_DEPLOYMENT_TARGET", "SWIFT_VERSION"):
        if not re.fullmatch(r"\d+\.\d+", values[key]):
            raise ValueError(f"Invalid {key}")
    return values


def sources(root=ROOT):
    result = sorted((root / "Starfish").rglob("*.swift"))
    if not result or not any("@main" in path.read_text() for path in result):
        raise ValueError("No real SwiftUI application entry point found")
    return result


def validate_framework(framework, *, typecheck_only):
    if framework.name != f"{CORE}.framework":
        raise ValueError(f"Expected {CORE}.framework")
    for relative in (f"Headers/{CORE}.h", "Modules/module.modulemap"):
        if not (framework / relative).is_file():
            raise ValueError(f"Missing framework interface: {framework / relative}")
    if not typecheck_only:
        binary = framework / CORE
        if not binary.is_file():
            raise ValueError("Header-only StarfishCore is not a linked framework; no app can be built")
        with binary.open("rb") as stream:
            if stream.read(8) != b"!<arch>\n":
                raise ValueError("Expected the declared static StarfishCore archive, not a dynamic/host binary")


def sdk_inputs(sdk, toolchain, *, linking=True):
    # Structural preflight cannot establish provenance: callers must supply
    # legitimately obtained local Apple SDK/toolchain data, never substitutes.
    with (sdk / "SDKSettings.json").open("rb") as stream:
        metadata = json.load(stream)
    if not str(metadata.get("CanonicalName", "")).startswith("iphoneos"):
        raise ValueError("Only an iPhoneOS device SDK is supported; use Xcode for simulator tests")
    version = str(metadata["Version"])
    if not re.fullmatch(r"\d+(\.\d+){1,2}", version):
        raise ValueError("Invalid SDK version")
    resource = toolchain / "usr/lib/swift"
    builtins = resource / "clang/include"
    runtime = sorted({path.resolve() for path in (toolchain / "usr/lib/clang").glob("*/lib/darwin/libclang_rt.ios.a")})
    if not (builtins / "stdarg.h").is_file():
        includes = sorted({path.parent.resolve() for path in (toolchain / "usr/lib/clang").glob("*/include/stdarg.h")})
        if len(includes) == 1:
            builtins = includes[0]
    if not (resource / "iphoneos").is_dir() or not (builtins / "stdarg.h").is_file():
        raise ValueError("Missing Darwin Swift resources/Clang headers; an SDK leaf alone is insufficient")
    if linking and len(runtime) != 1:
        raise ValueError("Missing/ambiguous iOS compiler-rt; select one complete Xcode toolchain")
    return version, resource, builtins, runtime[0] if len(runtime) == 1 else None


def compiler_command(*, swiftc, linker, sdk, resource, builtins, runtime, framework,
                     config, sdk_version, module_cache, app_sources, executable, typecheck_only,
                     release=False):
    command = [str(swiftc), "-sdk", str(sdk), "-target",
               f"arm64-apple-ios{config['IPHONEOS_DEPLOYMENT_TARGET']}",
               "-resource-dir", str(resource), "-F", str(framework.parent),
               "-module-name", config["PRODUCT_NAME"], "-parse-as-library",
               "-swift-version", config["SWIFT_VERSION"].split(".")[0],
               f"-strict-concurrency={config['SWIFT_STRICT_CONCURRENCY']}",
               "-module-cache-path", str(module_cache),
               "-Xfrontend", "-enable-cross-import-overlays",
               "-Xfrontend", "-disable-modules-validate-system-headers",
               "-Xcc", "-isysroot", "-Xcc", str(sdk),
               "-Xcc", "-isystem", "-Xcc", str(builtins)]
    if not release:
        command += ["-D", "DEBUG"]
    if typecheck_only:
        command += ["-typecheck"]
    else:
        # A Linux clang driver does not supply Apple's linker platform flags
        # or compiler-rt automatically. These follow xcross v2.0.9's real
        # SwiftRunnerBuilder, with this app's 16.0 minimum and static linkage.
        command += [f"-use-ld={linker}", "-framework", CORE, "-lsqlite3", "-lc++",
                    "-Xlinker", "-ObjC", "-Xlinker", "-arch", "-Xlinker", "arm64",
                    "-Xlinker", "-platform_version", "-Xlinker", "ios",
                    "-Xlinker", config["IPHONEOS_DEPLOYMENT_TARGET"], "-Xlinker", sdk_version,
                    "-Xlinker", str(runtime), "-Xlinker", "-dead_strip",
                    "-Xlinker", "-no_adhoc_codesign",
                    "-Xlinker", "-rpath", "-Xlinker", "@executable_path/Frameworks"]
        command += ["-O"] if release else ["-Onone", "-g", "-enable-testing"]
    command += [str(path) for path in app_sources]
    if not typecheck_only:
        command += ["-o", str(executable)]
    return command


def app_plist(config, root=ROOT):
    values = {**config, "EXECUTABLE_NAME": config["PRODUCT_NAME"]}
    def expand(value):
        if isinstance(value, str):
            return re.sub(r"\$\(([^)]+)\)", lambda match: values[match[1]], value)
        if isinstance(value, list):
            return [expand(item) for item in value]
        if isinstance(value, dict):
            return {key: expand(item) for key, item in value.items()}
        return value
    with (root / "Info.plist").open("rb") as stream:
        result = expand(plistlib.load(stream))
    result.update(MinimumOSVersion=config["IPHONEOS_DEPLOYMENT_TARGET"],
                  CFBundleSupportedPlatforms=["iPhoneOS"], UIDeviceFamily=[1, 2])
    return result


def validate_executable(data, minimum):
    """Reject host/simulator/object output; this is not signing/runtime proof."""
    if len(data) < 32:
        raise ValueError("Truncated Mach-O header")
    magic, cpu, _, kind, count, size, _, _ = struct.unpack_from("<8I", data)
    if magic != 0xFEEDFACF or cpu != 0x100000C or kind != 2:
        raise ValueError("Expected an arm64 Mach-O executable, not host/object output")
    if count > 4096 or size > len(data) - 32:
        raise ValueError("Truncated/invalid Mach-O load commands")
    position, end, found = 32, 32 + size, False
    major, minor = map(int, minimum.split("."))
    for _ in range(count):
        if position + 8 > end:
            raise ValueError("Truncated Mach-O load command")
        command, length = struct.unpack_from("<2I", data, position)
        if length < 8 or length % 4 or position + length > end:
            raise ValueError("Invalid Mach-O load command length")
        if command == 0x32:  # LC_BUILD_VERSION; platform 2 = iOS, 7 = simulator.
            if length < 24:
                raise ValueError("Truncated LC_BUILD_VERSION")
            platform, deployment = struct.unpack_from("<2I", data, position + 8)
            if platform != 2 or deployment != (major << 16 | minor << 8):
                raise ValueError("Wrong Apple platform/deployment target")
            found = True
        position += length
    if position != end or not found:
        raise ValueError("Missing/inconsistent iOS build-version commands")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--framework", required=True, type=Path)
    parser.add_argument("--sdk", required=True, type=Path, help="Legitimate local iPhoneOS.sdk leaf")
    parser.add_argument("--toolchain", required=True, type=Path, help="Apple XcodeDefault.xctoolchain data, not an executable")
    parser.add_argument("--output", type=Path, default=ROOT.parents[1] / "artifacts/apple-linux")
    parser.add_argument("--typecheck-only", action="store_true")
    parser.add_argument("--release", action="store_true")
    args = parser.parse_args()
    try:
        config = settings()
        framework, sdk, toolchain = (path.resolve() for path in (args.framework, args.sdk, args.toolchain))
        validate_framework(framework, typecheck_only=args.typecheck_only)
        sdk_version, resource, builtins, runtime = sdk_inputs(sdk, toolchain, linking=not args.typecheck_only)
        swiftc, linker = shutil.which("swiftc"), shutil.which("ld64.lld")
        if not swiftc or (not linker and not args.typecheck_only):
            raise ValueError("Put native Linux swiftc/clang and ld64.lld on PATH")
        app_sources = sources()
        output = args.output.resolve()
        final = output / f"{config['PRODUCT_NAME']}.app"
        if final.exists() and not args.typecheck_only:
            raise ValueError(f"Preserving existing app: {final}; choose a fresh --output directory")
        output.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix=".starfish-staging-", dir=output) as staging:
            bundle = Path(staging) / final.name
            bundle.mkdir()
            executable = bundle / config["PRODUCT_NAME"]
            command = compiler_command(swiftc=swiftc, linker=linker, sdk=sdk, resource=resource,
                builtins=builtins, runtime=runtime, framework=framework, config=config, sdk_version=sdk_version,
                module_cache=output / "swift-module-cache", app_sources=app_sources,
                executable=executable, typecheck_only=args.typecheck_only, release=args.release)
            mode = "typecheck" if args.typecheck_only else "link"
            (output / f"{mode}-command.json").write_text(json.dumps(command, indent=2) + "\n")
            print(f"Running real Swift {mode} on {len(app_sources)} app sources", flush=True)
            with (output / f"{mode}.log").open("w") as log:
                subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, check=True)
            if args.typecheck_only:
                print("Swift type checking succeeded. NO framework binary/app/signing/runtime proof.")
                return 0
            with executable.open("rb") as stream:
                header = stream.read(32)
                if len(header) != 32:
                    raise ValueError("Compiler produced no executable header")
                command_size = struct.unpack_from("<I", header, 20)[0]
                if command_size > 16 * 1024 * 1024:
                    raise ValueError("Excessive executable load-command size")
                validate_executable(header + stream.read(command_size), config["IPHONEOS_DEPLOYMENT_TARGET"])
            (bundle / "Info.plist").write_bytes(plistlib.dumps(app_plist(config)))
            shutil.copyfile(ROOT / "Starfish/PrivacyInfo.xcprivacy", bundle / "PrivacyInfo.xcprivacy")
            (bundle / "PkgInfo").write_bytes(b"APPL????")
            receipt = dict(status="linked-unsigned-device-app", runtimeAcceptance=False,
                command=command, sources={str(path.relative_to(ROOT)): digest(path) for path in app_sources},
                frameworkSha256=digest(framework / CORE), executableSha256=digest(executable),
                settings=config, sdkVersion=sdk_version)
            bundle.rename(final)
            (output / "link-receipt.json").write_text(json.dumps(receipt, indent=2) + "\n")
        print(f"Linked unsigned device app: {final}. No signing, installation or runtime acceptance.")
        return 0
    except (OSError, ValueError, KeyError, subprocess.CalledProcessError) as error:
        print(f"Apple build stopped: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
