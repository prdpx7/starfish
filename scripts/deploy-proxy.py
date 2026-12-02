#!/usr/bin/env python3
"""Build on this PC and install the first private proxy on the existing Pi, without replacing state."""
import argparse
import getpass
import hashlib
import json
import os
from pathlib import Path
import shlex
import subprocess
import sys
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--host', default='user@192.168.1.20')
    parser.add_argument('--public-url', default='http://192.168.1.20:4180')
    parser.add_argument('--state-dir', default=str(Path.home()/'.local/share/starfish-proxy-pi'))
    args = parser.parse_args()
    ssh=['ssh','-n','-F','/dev/null','-o','BatchMode=yes','-o','ConnectTimeout=10',args.host]
    def remote(*argv):
        return subprocess.check_output(ssh+[shlex.join(argv)],text=True,timeout=45).strip()
    assert remote('hostname') == 'raspberrypi', 'Wrong deployment host'
    assert remote('uname','-m') == 'aarch64', 'Expected Pi arm64'
    assert '4180' not in remote('ss','-ltn'), 'Port 4180 is already in use'
    assert 'starfish-proxy' not in remote('docker','ps','-a','--format','{{.Names}}').splitlines(), 'Proxy already installed; review an update separately'
    home=remote('sh','-c','printf %s "$HOME"')
    remote_data=home+'/.local/share/starfish-proxy'
    remote_binary=home+'/.local/lib/starfish-proxy'
    remote('test','!','-e',remote_data)
    subprocess.run(['go','test','-race','./...'],cwd=ROOT/'services/proxy',check=True,stdin=subprocess.DEVNULL)
    for arch in ('amd64','arm64'):
        env=dict(os.environ,CGO_ENABLED='0',GOOS='linux',GOARCH=arch)
        subprocess.run(['go','build','-trimpath','-o',str(ROOT/f'artifacts/starfish-proxy-linux-{arch}'),'.'],cwd=ROOT/'services/proxy',env=env,check=True,stdin=subprocess.DEVNULL)
    data=Path(args.state_dir)
    if not (data/'state.enc').exists():
        if sys.stdin.isatty():
            credentials={'username':input('Existing Jellyfin username: '), 'password':getpass.getpass('Existing Jellyfin password: ')}
        else:
            credentials=json.load(sys.stdin)
        result=subprocess.run([str(ROOT/'artifacts/starfish-proxy-linux-amd64'),'setup','-data',str(data),'-jellyfin','http://192.168.1.20:8096','-seerr','http://192.168.1.20:5055','-public-url',args.public_url],input=json.dumps(credentials),text=True,capture_output=True,timeout=60)
        credentials.clear()
        if result.returncode: raise RuntimeError('Proxy setup failed: '+result.stderr.strip())
        fd=os.open(data/'connection-url',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
        with os.fdopen(fd,'w') as f:f.write(result.stdout)
    else:
        assert (data/'connection-url').is_file(), 'Existing state is missing its private URL'
    remote('mkdir','-p','-m','700',remote_data,remote_binary)
    files=[data/'state.key',data/'state.enc']
    for source in files:
        subprocess.run(['scp','-F','/dev/null','-o','BatchMode=yes','-p',str(source),args.host+':'+remote_data+'/'],check=True,stdout=subprocess.DEVNULL,stdin=subprocess.DEVNULL)
    binary=ROOT/'artifacts/starfish-proxy-linux-arm64'
    digest=hashlib.sha256(binary.read_bytes()).hexdigest()
    name='starfish-proxy-'+digest[:16]
    subprocess.run(['scp','-F','/dev/null','-o','BatchMode=yes',str(binary),args.host+':'+remote_binary+'/'+name],check=True,stdout=subprocess.DEVNULL,stdin=subprocess.DEVNULL)
    assert remote('sha256sum',remote_binary+'/'+name).split()[0]==digest, 'Transferred binary mismatch'
    remote('chmod','500',remote_binary+'/'+name)
    image=remote('docker','image','inspect','alpine:latest','--format','{{.Id}}')
    uid,gid=remote('id','-u'),remote('id','-g')
    remote('docker','run','-d','--name','starfish-proxy','--restart','unless-stopped','--read-only','--cap-drop','ALL','--security-opt','no-new-privileges','--user',uid+':'+gid,'--pids-limit','128','--memory','256m','--log-opt','max-size=2m','--log-opt','max-file=2','--publish','192.168.1.20:4180:4180','--mount','type=bind,src='+remote_binary+'/'+name+',dst=/starfish-proxy,readonly','--mount','type=bind,src='+remote_data+',dst=/state,readonly','--health-cmd','wget -q -T 3 -O /dev/null http://127.0.0.1:4180/health','--health-interval','30s','--health-timeout','5s','--health-retries','3','--entrypoint','/starfish-proxy',image,'serve','-data','/state','-listen','0.0.0.0:4180')
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
    for _ in range(30):
        try:
            with opener.open(args.public_url+'/health',timeout=3) as r:
                assert json.load(r)['service']=='starfish-proxy'
            break
        except OSError:time.sleep(.3)
    else:raise RuntimeError('Installed proxy did not become healthy; inspect its container')
    print('Proxy installed; health verified. Private connection URL saved at '+str(data/'connection-url'))
    print('Binary SHA-256: '+digest)

if __name__=='__main__':main()
