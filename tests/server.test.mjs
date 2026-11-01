import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
const origin=process.env.PREVIEW_ORIGIN||'http://127.0.0.1:4173';
test('LAN server serves the exact reviewed sources and artwork',async()=>{
 for(const [url,file,type] of [['/','index.html','text/html'],['/src/app.js','src/app.js','text/javascript'],['/src/model.js','src/model.js','text/javascript'],['/src/style.css','src/style.css','text/css'],['/public/orbit.jpg','public/orbit.jpg','image/jpeg']]){
  const r=await fetch(origin+url,{signal:AbortSignal.timeout(5000)});assert.equal(r.status,200,url);assert.equal(r.headers.get('content-type'),type);assert.deepEqual(Buffer.from(await r.arrayBuffer()),await readFile(file),url);
 }
 for(const url of ['/upstream/jellyfin/README.md','/docs/upstream-lock.json','/artifacts/feedback-watch.log']){const r=await fetch(origin+url,{signal:AbortSignal.timeout(5000)});assert.equal(r.status,404,url)}
});
