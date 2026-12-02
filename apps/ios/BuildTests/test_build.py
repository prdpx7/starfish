"""Host-side build-driver tests. No SDKs/modules or actual Apple apps are mocked.

Mach-O bytes below are parser fixtures only, never compiled/link evidence.
"""
import importlib.util
import plistlib
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("apple_build", ROOT / "build.py")
build = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build)


class BuildDriverTests(unittest.TestCase):
    def command(self, **overrides):
        # Unresolved paths exercise pure command construction. No SDK directory,
        # Apple headers, substitute Swift modules or compiler output is created.
        values = dict(swiftc="/tools/swiftc", linker="/tools/ld64.lld", sdk=Path("/input/iPhoneOS.sdk"),
            resource=Path("/input/swift"), builtins=Path("/input/clang/include"), runtime=Path("/input/libclang_rt.ios.a"),
            framework=Path("/input/StarfishCore.framework"), config=build.settings(), sdk_version="26.0",
            module_cache=Path("/output/cache"), app_sources=build.sources(), executable=Path("/output/Starfish"), typecheck_only=False)
        values.update(overrides)
        return build.compiler_command(**values)

    def test_full_app_command_includes_every_real_app_source_not_transport_subset(self):
        command = self.command()
        included = {Path(arg) for arg in command if arg.endswith(".swift")}
        self.assertEqual(included, set((ROOT / "Starfish").rglob("*.swift")))
        for relative in ["StarfishApp.swift", "AppStore.swift", "Playback/ApplePlayback.swift",
                         "Playback/AuthenticatedMedia.swift", "Storage/ProtectedStorage.swift"]:
            self.assertIn(ROOT / "Starfish" / relative, included)
        self.assertFalse(any("Tests" in part for path in included for part in path.parts))
        self.assertEqual(command[command.index("-module-name") + 1], build.settings()["PRODUCT_NAME"])

    def test_device_link_passes_real_darwin_runtime_and_not_host_linux_defaults(self):
        command = self.command()
        self.assertEqual(command[command.index("-target") + 1], "arm64-apple-ios" + build.settings()["IPHONEOS_DEPLOYMENT_TARGET"])
        self.assertIn("-use-ld=/tools/ld64.lld", command)
        self.assertIn("/input/libclang_rt.ios.a", command)
        platform = command.index("-platform_version")
        self.assertEqual(command[platform + 2], "ios")
        self.assertEqual(command[platform + 4], build.settings()["IPHONEOS_DEPLOYMENT_TARGET"])
        self.assertIn("-lsqlite3", command)
        self.assertIn("-ObjC", command)
        self.assertIn("-no_adhoc_codesign", command)

    def test_typecheck_cannot_emit_or_link_an_app(self):
        command = self.command(typecheck_only=True)
        self.assertIn("-typecheck", command)
        for flag in ["-o", "-framework", "-use-ld=/tools/ld64.lld", "-Xlinker"]:
            self.assertNotIn(flag, command)
        self.assertEqual(sum(arg.endswith(".swift") for arg in command), len(build.sources()))
        self.assertIn("DEBUG", command)
        self.assertNotIn("DEBUG", self.command(typecheck_only=True, release=True))

    def test_debug_and_release_have_separate_optimization_and_testability(self):
        self.assertIn("-enable-testing", self.command())
        release = self.command(release=True)
        self.assertIn("-O", release)
        self.assertNotIn("-enable-testing", release)
        self.assertNotIn("DEBUG", release)

    def test_plist_resolves_identity_versions_without_changing_privacy_or_lan_policy(self):
        settings = build.settings()
        result = build.app_plist(settings)
        self.assertEqual(result["CFBundleExecutable"], settings["PRODUCT_NAME"])
        self.assertEqual(result["CFBundleDisplayName"], settings["PRODUCT_NAME"])
        self.assertEqual(result["CFBundleIdentifier"], settings["PRODUCT_BUNDLE_IDENTIFIER"])
        self.assertEqual(result["CFBundleShortVersionString"], settings["MARKETING_VERSION"])
        self.assertEqual(result["MinimumOSVersion"], settings["IPHONEOS_DEPLOYMENT_TARGET"])
        self.assertNotIn("$(", plistlib.dumps(result).decode())
        original = plistlib.loads((ROOT / "Info.plist").read_bytes())
        for key in ["NSAppTransportSecurity", "NSLocalNetworkUsageDescription", "UISupportedInterfaceOrientations"]:
            self.assertEqual(result[key], original[key])

    def test_unknown_plist_variables_fail_instead_of_publishing_wrong_identity(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "Info.plist").write_bytes(plistlib.dumps({"CFBundleIdentifier": "$(UNKNOWN)"}))
            with self.assertRaises(KeyError):
                build.app_plist(build.settings(), root)

    def test_nonconstant_or_duplicate_configuration_is_not_silently_evaluated(self):
        for suffix in ["PRODUCT_NAME = Other\n", "CUSTOM = $(INHERITED)\n", "INVALID LINE\n"]:
            with self.subTest(suffix=suffix), tempfile.TemporaryDirectory() as folder:
                root = Path(folder)
                (root / "Configuration").mkdir()
                (root / "Configuration/Config.xcconfig").write_text((ROOT / "Configuration/Config.xcconfig").read_text() + suffix)
                with self.assertRaises(ValueError):
                    build.settings(root)

    def test_header_only_interface_is_allowed_for_typing_but_never_for_app_link(self):
        # A deliberately incomplete interface fixture, not a pretend SDK or
        # an importable StarfishCore implementation. No compiler is invoked.
        with tempfile.TemporaryDirectory() as folder:
            framework = Path(folder) / "StarfishCore.framework"
            (framework / "Headers").mkdir(parents=True)
            (framework / "Modules").mkdir()
            (framework / "Headers/StarfishCore.h").touch()
            (framework / "Modules/module.modulemap").touch()
            build.validate_framework(framework, typecheck_only=True)
            with self.assertRaisesRegex(ValueError, "Header-only"):
                build.validate_framework(framework, typecheck_only=False)
            (framework / "StarfishCore").write_bytes(b"\x7fELFhost-not-ios")
            with self.assertRaisesRegex(ValueError, "static"):
                build.validate_framework(framework, typecheck_only=False)

    def test_failed_preflight_keeps_previous_app_and_never_publishes_a_receipt(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            previous = root / "output" / (build.settings()["PRODUCT_NAME"] + ".app")
            previous.mkdir(parents=True)
            (previous / "previous-build").write_bytes(b"preserve-me")
            command = [sys.executable, str(ROOT / "build.py"), "--framework", str(root / "missing/StarfishCore.framework"),
                       "--sdk", str(root / "no-sdk"), "--toolchain", str(root / "no-toolchain"), "--output", str(root / "output")]
            result = subprocess.run(command, capture_output=True, text=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("Missing framework interface", result.stderr)
            self.assertEqual((previous / "previous-build").read_bytes(), b"preserve-me")
            self.assertEqual(list((root / "output").iterdir()), [previous])
            self.assertFalse((root / "no-sdk").exists())

    def macho(self, *, platform=2, kind=2, minimum=None):
        major, minor = map(int, (minimum or build.settings()["IPHONEOS_DEPLOYMENT_TARGET"]).split("."))
        return struct.pack("<8I", 0xFEEDFACF, 0x100000C, 0, kind, 1, 24, 0, 0) + struct.pack("<6I", 0x32, 24, platform, major << 16 | minor << 8, 26 << 16, 0)

    def test_structural_parser_accepts_only_device_executable_at_declared_minimum(self):
        minimum = build.settings()["IPHONEOS_DEPLOYMENT_TARGET"]
        build.validate_executable(self.macho(), minimum)
        for data in [b"\x7fELF" + bytes(80), self.macho(platform=7), self.macho(platform=1),
                     self.macho(kind=1), self.macho(kind=6), self.macho(minimum="15.0")]:
            with self.subTest(data=data), self.assertRaises(ValueError):
                build.validate_executable(data, minimum)

    def test_structural_parser_rejects_truncation_and_forged_command_lengths(self):
        minimum = build.settings()["IPHONEOS_DEPLOYMENT_TARGET"]
        for data in [self.macho()[:20], self.macho()[:-1],
                     self.macho()[:36] + struct.pack("<I", 0) + self.macho()[40:],
                     self.macho()[:36] + struct.pack("<I", 80) + self.macho()[40:]]:
            with self.subTest(data=data), self.assertRaises(ValueError):
                build.validate_executable(data, minimum)


if __name__ == "__main__":
    unittest.main()
