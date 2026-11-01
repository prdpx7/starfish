#!/usr/bin/env python3
"""Fetch upstream default branches for research, without running upstream code."""
import concurrent.futures, datetime, json, pathlib, subprocess, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
REPOS = {'jellyfin':'jellyfin/jellyfin','jellyseerr':'fallenbagel/jellyseerr','seerr':'seerr-team/seerr','prowlarr':'Prowlarr/Prowlarr','radarr':'Radarr/Radarr','sonarr':'Sonarr/Sonarr','qbittorrent':'qbittorrent/qBittorrent','bazarr':'morpheus65535/bazarr'}
def fetch(item):
    name, repo = item
    path = ROOT / 'upstream' / name
    row = {'name':name,'repo':repo,'retrievedAt':datetime.datetime.now(datetime.timezone.utc).isoformat()}
    def git(*args):
        return subprocess.check_output(['git', '-C', str(path), *args], text=True, stderr=subprocess.PIPE, timeout=180).strip()
    try:
        if not path.exists():
            subprocess.run(['git','clone','--depth','1','https://github.com/'+repo+'.git',str(path)],check=True,capture_output=True,text=True,timeout=180)
        else:
            if git('status','--porcelain'):
                raise RuntimeError('Local changes present; refusing to change this research checkout.')
            if git('remote','get-url','origin') != 'https://github.com/'+repo+'.git':
                raise RuntimeError('Unexpected remote; refusing to fetch.')
            git('fetch','--depth','1','origin','HEAD')
            git('checkout','--detach','FETCH_HEAD')
        row.update(commit=git('rev-parse','HEAD'),branch=git('branch','--show-current'),commitDate=git('show','-s','--format=%cI'),status='downloaded')
    except (subprocess.SubprocessError,RuntimeError) as exc:
        row.update(status='failed',error=str(getattr(exc,'stderr',None) or exc)[-800:])
    return row
(ROOT/'upstream').mkdir(exist_ok=True)
with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
    rows=list(pool.map(fetch,REPOS.items()))
(ROOT/'docs'/'upstream-lock.json').write_text(json.dumps(rows,indent=2)+'\n')
for row in rows: print(row['name']+': '+row['status']+' '+row.get('commit',row.get('error','')))
sys.exit(1 if any(r['status']=='failed' for r in rows) else 0)
