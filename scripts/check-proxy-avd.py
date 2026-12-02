#!/usr/bin/env python3
"""Exercise URL-only enrollment in the isolated benchmark app on finesse-tv AVD."""
import json
from pathlib import Path
import shlex
import subprocess
import time
import urllib.request
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
ADB=[str(Path.home()/'Android/Sdk/platform-tools/adb'),'-s','emulator-5554']
PACKAGE='dev.starfish.tv.benchmark'
OUT=ROOT/'artifacts/proxy-avd'
OUT.mkdir(parents=True,exist_ok=True)
def adb(*args,binary=False):return subprocess.check_output(ADB+list(args),text=not binary,timeout=35)
def ui():
    adb('shell','uiautomator','dump','/sdcard/starfish-proxy-check.xml')
    return ET.fromstring(adb('shell','cat','/sdcard/starfish-proxy-check.xml'))
def focused(root):return [n for n in root.iter('node') if n.get('focused')=='true']
assert adb('shell','getprop','ro.boot.qemu.avd_name').strip()=='finesse-tv'
connection=(Path.home()/'.local/share/starfish-proxy-pi/connection-url').read_text().strip()
opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
with opener.open(connection,timeout=10) as r:metadata=json.load(r)
origin=connection.split('/connect/')[0]
headers={'Authorization':'Bearer '+metadata['token']}
with opener.open(urllib.request.Request(origin+'/jellyfin/Items?UserId='+metadata['userId']+'&Recursive=true&IncludeItemTypes=Movie&Limit=40',headers=headers),timeout=10) as r:
    names={item['Name'] for item in json.load(r)['Items']}
adb('install','-r',str(ROOT/'apps/tv/build/outputs/apk/benchmark/tv-benchmark.apk'))
assert 'Success' in adb('shell','pm','clear',PACKAGE)
adb('shell','am','start','-W','-n',PACKAGE+'/dev.starfish.tv.MainActivity')
try:
    root=ui()
    fields=[n for n in root.iter('node') if n.get('class')=='android.widget.EditText' and n.get('package')==PACKAGE]
    assert len(fields)==1 and fields[0].get('focused')=='true' and fields[0].get('password')=='true'
    (OUT/'one-url-empty.png').write_bytes(adb('exec-out','screencap','-p',binary=True))
    adb('shell','input','text',shlex.quote(connection))
    adb('shell','input','keyevent','KEYCODE_TAB')
    root=ui()
    assert any(any(c.get('text')=='Connect' for c in n.iter('node')) and n.get('enabled')=='true' for n in focused(root)), 'Connect not focused'
    adb('shell','input','keyevent','KEYCODE_ENTER')
    for _ in range(8):
        root=ui()
        texts={n.get('text') for n in root.iter('node') if n.get('package')==PACKAGE}
        if 'Home' in texts and names.intersection(texts):break
        time.sleep(.5)
    else:raise RuntimeError('Verified library did not render after URL enrollment')
    (OUT/'connected-library.png').write_bytes(adb('exec-out','screencap','-p',binary=True))
    stored=adb('shell','run-as',PACKAGE,'cat','shared_prefs/session.xml')
    assert connection not in stored and metadata['token'] not in stored and 'encrypted' in stored
    (OUT/'results.json').write_text(json.dumps({'url_only_enrollment':True,'real_library_loaded':True,'session_encrypted':True,'environment':'API31 finesse-tv AVD, isolated benchmark package; deployed Pi proxy'},indent=2))
    print('URL-only enrollment, real library and encrypted session verified in AVD.')
finally:
    adb('shell','am','force-stop',PACKAGE)
    adb('shell','pm','clear',PACKAGE)
    adb('shell','rm','-f','/sdcard/starfish-proxy-check.xml')
