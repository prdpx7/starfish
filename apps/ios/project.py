#!/usr/bin/env python3
"""Deterministic Xcode project, without a host-specific XcodeGen installation.

--check detects stale membership/build settings; it is NOT an iOS compiler.
"""
import argparse
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET
from build import settings

ROOT = Path(__file__).resolve().parent
objects = {}


class Ref(str):
    pass


def add(identity, isa, **values):
    key = Ref(hashlib.sha256(identity.encode()).hexdigest()[:24].upper())
    objects[key] = dict(isa=isa, **values)
    return key


def encode(value, depth=0):
    if isinstance(value, Ref):
        return str(value)
    if isinstance(value, str):
        return json.dumps(value, ensure_ascii=False)
    if isinstance(value, int):
        return str(value)
    if isinstance(value, list):
        return "(" + ", ".join(encode(item, depth + 1) for item in value) + ")"
    if isinstance(value, dict):
        lines = ["{"]
        for key, item in value.items():
            lines.append("\t" * (depth + 1) + encode(key) + " = " + encode(item, depth + 1) + ";")
        return "\n".join(lines) + "\n" + "\t" * depth + "}"
    raise TypeError(value)


project = Ref(hashlib.sha256(b"project").hexdigest()[:24].upper())
app = Ref(hashlib.sha256(b"app").hexdigest()[:24].upper())
tests = Ref(hashlib.sha256(b"tests").hexdigest()[:24].upper())
source_refs = []
app_sources, test_sources = [], []
for folder, members in [("Starfish", app_sources), ("StarfishTests", test_sources)]:
    for path in sorted((ROOT / folder).rglob("*.swift")):
        relative = path.relative_to(ROOT).as_posix()
        file = add(relative, "PBXFileReference", lastKnownFileType="sourcecode.swift", path=relative, sourceTree="<group>")
        source_refs.append(file)
        members.append(add("build:" + relative, "PBXBuildFile", fileRef=file))
privacy = add("privacy", "PBXFileReference", lastKnownFileType="text.xml", path="Starfish/PrivacyInfo.xcprivacy", sourceTree="<group>")
info = add("info", "PBXFileReference", lastKnownFileType="text.plist.xml", path="Info.plist", sourceTree="<group>")
config = add("app config", "PBXFileReference", lastKnownFileType="text.xcconfig", path="Configuration/Config.xcconfig", sourceTree="<group>")
app_settings = settings(ROOT)
app_product = add("product:app", "PBXFileReference", explicitFileType="wrapper.application", path="Starfish.app", sourceTree="BUILT_PRODUCTS_DIR")
test_product = add("product:tests", "PBXFileReference", explicitFileType="wrapper.cfbundle", path="StarfishTests.xctest", sourceTree="BUILT_PRODUCTS_DIR")
products = add("products", "PBXGroup", children=[app_product, test_product], name="Products", sourceTree="<group>")
main = add("main", "PBXGroup", children=source_refs + [info, privacy, config, products], sourceTree="<group>")


def configs(name, settings, base=None):
    references = []
    for configuration in ["Debug", "Release"]:
        values = settings.copy()
        values.update(SWIFT_OPTIMIZATION_LEVEL="-Onone" if configuration == "Debug" else "-O",
                      DEBUG_INFORMATION_FORMAT="dwarf" if configuration == "Debug" else "dwarf-with-dsym")
        if configuration == "Debug":
            values.update(ENABLE_TESTABILITY="YES", SWIFT_ACTIVE_COMPILATION_CONDITIONS="DEBUG $(inherited)")
        references.append(add(name + configuration, "XCBuildConfiguration", name=configuration, buildSettings=values,
                              **({"baseConfigurationReference": base} if base else {})))
    return add(name + " configurations", "XCConfigurationList", buildConfigurations=references, defaultConfigurationIsVisible=0, defaultConfigurationName="Release")


shared = dict(SDKROOT="iphoneos", CLANG_ENABLE_MODULES="YES", ENABLE_USER_SCRIPT_SANDBOXING="NO")
project_configs = configs("project", shared, base=config)
framework_path = "$(SRCROOT)/../../shared/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)"
app_configs = configs("app", dict(INFOPLIST_FILE="Info.plist", GENERATE_INFOPLIST_FILE="NO", TARGETED_DEVICE_FAMILY="1,2",
    SUPPORTED_PLATFORMS="iphoneos iphonesimulator", CODE_SIGN_STYLE="Automatic",
    FRAMEWORK_SEARCH_PATHS=["$(inherited)", framework_path],
    OTHER_LDFLAGS=["$(inherited)", "-framework", "StarfishCore", "-lsqlite3", "-lc++", "-ObjC"]))
test_configs = configs("tests", dict(PRODUCT_BUNDLE_IDENTIFIER=app_settings["PRODUCT_BUNDLE_IDENTIFIER"] + ".tests", PRODUCT_NAME="StarfishTests",
    GENERATE_INFOPLIST_FILE="YES", TARGETED_DEVICE_FAMILY="1,2", CODE_SIGN_STYLE="Automatic",
    FRAMEWORK_SEARCH_PATHS=["$(inherited)", framework_path], OTHER_LDFLAGS=["$(inherited)", "-lsqlite3"],
    TEST_HOST=f"$(BUILT_PRODUCTS_DIR)/{app_settings['PRODUCT_NAME']}.app/{app_settings['PRODUCT_NAME']}", BUNDLE_LOADER="$(TEST_HOST)"))


def phase(identity, isa, **values):
    return add(identity, isa, buildActionMask=2147483647, runOnlyForDeploymentPostprocessing=0, **values)


shell = phase("kmp framework", "PBXShellScriptBuildPhase", name="Build shared Kotlin framework", alwaysOutOfDate=1,
    inputPaths=[], outputPaths=[], shellPath="/bin/sh",
    shellScript='set -eu\nif [ "${OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED:-NO}" = "YES" ]; then exit 0; fi\ncd "$SRCROOT/../.."\n./gradlew :shared:embedAndSignAppleFrameworkForXcode\n')
app_phases = [shell, phase("app sources", "PBXSourcesBuildPhase", files=app_sources),
              phase("app frameworks", "PBXFrameworksBuildPhase", files=[]),
              phase("app resources", "PBXResourcesBuildPhase", files=[add("privacy build", "PBXBuildFile", fileRef=privacy)])]
proxy = add("app proxy", "PBXContainerItemProxy", containerPortal=project, proxyType=1, remoteGlobalIDString=app, remoteInfo="Starfish")
dependency = add("test dependency", "PBXTargetDependency", target=app, targetProxy=proxy)
objects[app] = dict(isa="PBXNativeTarget", buildConfigurationList=app_configs, buildPhases=app_phases, buildRules=[], dependencies=[],
    name="Starfish", productName="Starfish", productReference=app_product, productType="com.apple.product-type.application")
objects[tests] = dict(isa="PBXNativeTarget", buildConfigurationList=test_configs,
    buildPhases=[phase("test sources", "PBXSourcesBuildPhase", files=test_sources), phase("test frameworks", "PBXFrameworksBuildPhase", files=[])],
    buildRules=[], dependencies=[dependency], name="StarfishTests", productName="StarfishTests", productReference=test_product,
    productType="com.apple.product-type.bundle.unit-test")
objects[project] = dict(isa="PBXProject", attributes={"LastUpgradeCheck": "1600", "BuildIndependentTargetsInParallel": "YES"},
    buildConfigurationList=project_configs, compatibilityVersion="Xcode 14.0", developmentRegion="en", knownRegions=["en", "Base"],
    mainGroup=main, productRefGroup=products, projectDirPath="", projectRoot="", targets=[app, tests])
pbx = "// !$*UTF8*$!\n" + encode(dict(archiveVersion=1, classes={}, objectVersion=56, objects=objects, rootObject=project)) + "\n"

scheme = ET.Element("Scheme", LastUpgradeVersion="1600", version="1.3")

def buildable(parent, target, name):
    ET.SubElement(parent, "BuildableReference", BuildableIdentifier="primary", BlueprintIdentifier=target,
                  BuildableName=name, BlueprintName=name.split(".")[0], ReferencedContainer="container:Starfish.xcodeproj")

build = ET.SubElement(scheme, "BuildAction", parallelizeBuildables="YES", buildImplicitDependencies="YES")
entry = ET.SubElement(ET.SubElement(build, "BuildActionEntries"), "BuildActionEntry", buildForTesting="YES", buildForRunning="YES", buildForProfiling="YES", buildForArchiving="YES", buildForAnalyzing="YES")
buildable(entry, app, "Starfish.app")
test = ET.SubElement(scheme, "TestAction", buildConfiguration="Debug", selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB", selectedLauncherIdentifier="Xcode.IDEFoundation.Launcher.LLDB", shouldUseLaunchSchemeArgsEnv="YES")
buildable(ET.SubElement(ET.SubElement(test, "Testables"), "TestableReference", skipped="NO"), tests, "StarfishTests.xctest")
launch = ET.SubElement(scheme, "LaunchAction", buildConfiguration="Debug", selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB", selectedLauncherIdentifier="Xcode.IDEFoundation.Launcher.LLDB", launchStyle="0", useCustomWorkingDirectory="NO", ignoresPersistentStateOnLaunch="NO", debugDocumentVersioning="YES", allowLocationSimulation="YES")
buildable(ET.SubElement(launch, "BuildableProductRunnable", runnableDebuggingMode="0"), app, "Starfish.app")
profile = ET.SubElement(scheme, "ProfileAction", buildConfiguration="Release", shouldUseLaunchSchemeArgsEnv="YES", savedToolIdentifier="", useCustomWorkingDirectory="NO", debugDocumentVersioning="YES")
buildable(ET.SubElement(profile, "BuildableProductRunnable", runnableDebuggingMode="0"), app, "Starfish.app")
ET.SubElement(scheme, "AnalyzeAction", buildConfiguration="Debug")
ET.SubElement(scheme, "ArchiveAction", buildConfiguration="Release", revealArchiveInOrganizer="YES")
ET.indent(scheme)
xml = ET.tostring(scheme, encoding="unicode", xml_declaration=True) + "\n"

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--check", action="store_true")
args = parser.parse_args()
for name, content in [("Starfish.xcodeproj/project.pbxproj", pbx), ("Starfish.xcodeproj/xcshareddata/xcschemes/Starfish.xcscheme", xml)]:
    path = ROOT / name
    if args.check:
        if not path.exists() or path.read_text() != content:
            raise SystemExit(f"Stale {path}: run python3 apps/ios/project.py")
    else:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
print(f"Project source membership/config {'checked' if args.check else 'generated'}: {len(app_sources)} app / {len(test_sources)} test Swift files. This is not an iOS build.")
