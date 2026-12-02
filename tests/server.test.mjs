import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
const origin=process.env.PREVIEW_ORIGIN||'http://127.0.0.1:4173';
test('LAN server serves the exact reviewed sources and artwork',async()=>{
 for(const [url,file,type] of [['/','index.html','text/html'],['/src/app.js','src/app.js','text/javascript'],['/src/model.js','src/model.js','text/javascript'],['/src/style.css','src/style.css','text/css'],['/public/orbit.jpg','public/orbit.jpg','image/jpeg']]){
  const r=await fetch(origin+url,{signal:AbortSignal.timeout(5000)});assert.equal(r.status,200,url);assert.equal(r.headers.get('content-type'),type);assert.deepEqual(Buffer.from(await r.arrayBuffer()),await readFile(file),url);
 }
 for(const url of ['/upstream/jellyfin/README.md','/docs/upstream-lock.json','/src/..%2Fdocs/upstream-lock.json','/public/..%2fartifacts/native/report.json','/artifacts/feedback-watch.log','/artifacts/native/session.json','/artifacts/native/connect-advanced-tv.png','/artifacts/player-integration/player-ux/failed-remote-state.png','/artifacts/emulator/documentary-ready-status-fixed.xml','/artifacts/emulator/subtitles-final-clean.xml','/artifacts/emulator/subtitles-selection-evidence.json','/artifacts/emulator/recovery-lifecycle-evidence.json','/artifacts/player-integration/network-evidence.json','/artifacts/native/player-common-compatible-focused-720p-tv.json','/artifacts/native/player-common-failed-720p-tv.png','/artifacts/tv-common-player-integration/tv-common-player/compatible.json','/artifacts/proxy-live-check.json','/artifacts/proxy-media-read-check.json','/artifacts/proxy-native-provision/192.168.1.9_5555/instrumentation.txt','/tests/player-fixture.py','/local.properties','/.git/config']){const r=await fetch(origin+url,{signal:AbortSignal.timeout(5000)});assert.equal(r.status,404,url)}
});
test('native review serves the current transfer fixtures and APK without exposing other artifacts',async()=>{
 const review=await fetch(origin+'/native-review',{signal:AbortSignal.timeout(5000)});
 assert.equal(review.status,200);assert.equal(review.headers.get('content-type'),'text/html');
 const html=await review.text();assert.equal(html,await readFile('artifacts/native/review.html','utf8'));
 const current=html.indexOf('<h2>TV transport · local Media3 AVD fixtures</h2>');
 const historical=html.indexOf('<h2>Historical Jellyfin delivery · earlier live AVD evidence</h2>');
 if(historical>=0){assert.match(html,/predate the current transport and Media3 changes/);if(current>=0)assert.ok(current<historical,'Current player evidence precedes historical live captures')}
 for(const name of ['connect-tv','connect-720p-tv','connect-error-tv','home-offline-empty-tv','home-offline-saved-tv','request-downloading-tv','request-transfer-stale-tv','request-completed-unverified-tv']){
  const path=`/artifacts/native/${name}.png`;const r=await fetch(origin+path,{signal:AbortSignal.timeout(5000)});
  assert.equal(r.status,200,path);assert.equal(r.headers.get('content-type'),'image/png');assert.deepEqual(Buffer.from(await r.arrayBuffer()),await readFile(`artifacts/native/${name}.png`));
 }
 const r=await fetch(origin+'/downloads/starfish-tv-debug.apk',{signal:AbortSignal.timeout(5000)});
 assert.equal(r.status,200);assert.equal(r.headers.get('content-type'),'application/vnd.android.package-archive');
 assert.deepEqual(Buffer.from(await r.arrayBuffer()),await readFile('artifacts/downloads/starfish-tv-debug.apk'));
});
test('curated player AVD fixtures are served without exposing raw diagnostics',async(t)=>{
 const names=['1080p','720p'].flatMap(size=>['paused','seek','subtitles','audio','loading'].map(state=>`player-${state}-${size}-tv`));
 const files=await Promise.all(names.map(name=>readFile(`artifacts/native/${name}.png`).catch(()=>null)));
 if(files.some(file=>file===null)){t.skip('Run player integration at both TV sizes to generate local fixtures');return}
 for(const [index,name] of names.entries()){
  const path=`/artifacts/native/${name}.png`;const r=await fetch(origin+path,{signal:AbortSignal.timeout(5000)});
  assert.equal(r.status,200,path);assert.equal(r.headers.get('content-type'),'image/png');assert.deepEqual(Buffer.from(await r.arrayBuffer()),files[index]);
 }
});
test('common-model TV journey PNGs have an exact allowlist without exposing session reports',async(t)=>{
 const names=['1080p','720p'].flatMap(size=>['compatible-focused','compatible-playing','season-playing','season-confirmation','season-next'].map(state=>`player-common-${state}-${size}-tv`));
 const files=await Promise.all(names.map(name=>readFile(`artifacts/native/${name}.png`).catch(()=>null)));
 if(files.some(file=>file===null)){t.skip('Run common-player integration at both TV sizes to generate local fixtures');return}
 for(const [index,name] of names.entries()){
  const path=`/artifacts/native/${name}.png`;const r=await fetch(origin+path,{signal:AbortSignal.timeout(5000)});
  assert.equal(r.status,200,path);assert.equal(r.headers.get('content-type'),'image/png');assert.deepEqual(Buffer.from(await r.arrayBuffer()),files[index]);
 }
});
test('curated live AVD PNGs are served exactly when local validation evidence exists',async(t)=>{
 const names=['subtitles-final-clean','subtitles-final-picker','subtitles-final-off-checked','subtitles-missing-documentary'];
 const files=await Promise.all(names.map(name=>readFile(`artifacts/emulator/${name}.png`).catch(()=>null)));
 if(files.some(file=>file===null)){t.skip('Local AVD captures are not generated by fixture tests');return}
 for(const [index,name] of names.entries()){
  const path=`/artifacts/emulator/${name}.png`;const r=await fetch(origin+path,{signal:AbortSignal.timeout(5000)});
  assert.equal(r.status,200,path);assert.equal(r.headers.get('content-type'),'image/png');assert.deepEqual(Buffer.from(await r.arrayBuffer()),files[index]);
 }
});
