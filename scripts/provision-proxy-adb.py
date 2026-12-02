#!/usr/bin/env python3
"""Provision an encrypted URL-only session through a temporary test APK, without opening the app."""
import argparse
from pathlib import Path
import re
import shlex
import subprocess

ROOT=Path(__file__).resolve().parents[1]
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--serial',required=True)
parser.add_argument('--benchmark',action='store_true')
args=parser.parse_args()
ADB=[str(Path.home()/'Android/Sdk/platform-tools/adb'),'-s',args.serial]
def adb(*argv):return subprocess.check_output(ADB+list(argv),text=True,timeout=65)
package='dev.starfish.tv.benchmark' if args.benchmark else 'dev.starfish.tv'
if args.benchmark:
    assert args.serial.startswith('emulator-') and adb('shell','getprop','ro.boot.qemu.avd_name').strip()=='finesse-tv'
else:
    assert adb('shell','getprop','ro.product.manufacturer').strip()=='Sony'
    assert adb('shell','getprop','ro.product.model').strip()=='BRAVIA 4K VH22'
media=adb('shell','dumpsys','media_session')
assert 'package='+package+'\n' not in media, 'Starfish has a media session; do not replace its active viewing identity'
def foreground():
    text=adb('shell','dumpsys','window')
    match=re.search(r'mCurrentFocus=Window\{[^\n]*? u\d+ ([^ /}]+)',text)
    return match[1] if match else None
before=foreground()
connection=(Path.home()/'.local/share/starfish-proxy-pi/connection-url').read_text().strip()
kind='benchmark' if args.benchmark else 'debug'
test_apk=ROOT/f'apps/tv/build/outputs/apk/androidTest/{kind}/tv-{kind}-androidTest.apk'
assert test_apk.is_file(), 'Build the correct test APK first'
out=ROOT/'artifacts/proxy-native-provision'/args.serial.replace(':','_')
out.mkdir(parents=True,exist_ok=True)
adb('install','-r',str(test_apk))
try:
    result=adb('shell', shlex.join(['am','instrument','-w','-r','-e','installPrivateConnection','true','-e','connectionUrl',connection,'-e','class','dev.starfish.tv.InstallProxySessionTest',package+'.test/androidx.test.runner.AndroidJUnitRunner']))
    redacted=re.sub(r'[A-Za-z0-9_-]{43}', '[redacted-token]',result.replace(connection,'[private-url]'))
    (out/'instrumentation.txt').write_text(redacted)
    assert 'OK (1 test)' in result, 'Provisioning failed; inspect the redacted instrumentation report'
    after=foreground()
    assert before==after, 'Foreground application changed unexpectedly'
    print('Verified encrypted proxy session installed; foreground app preserved:',after)
finally:
    adb('uninstall',package+'.test')
    if args.benchmark:
        adb('shell','am','force-stop',package)
        adb('shell','pm','clear',package)
