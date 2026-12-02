// Local render/check loop. Screenshot inspection remains a human/agent review step.
import {spawn} from 'node:child_process';
import {watch} from 'node:fs';
import {mkdir,writeFile,readFile,copyFile} from 'node:fs/promises';
import {resolve} from 'node:path';
process.chdir(resolve(import.meta.dirname,'..'));
const watching=process.argv.includes('--watch');
let running=false,queued=false,debounce;
const escape=s=>String(s).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const images=['home-desktop','home-mobile','home-tv','requests-desktop','journey-not-found','journey-mobile','requests-mobile'];
function run(cmd,args){return new Promise(resolve=>{const child=spawn(cmd,args,{stdio:['ignore','pipe','pipe']});let output='';for(const stream of [child.stdout,child.stderr])stream.on('data',b=>output+=b);child.on('error',e=>resolve({command:[cmd,...args].join(' '),passed:false,output:String(e)}));child.on('close',code=>resolve({command:[cmd,...args].join(' '),passed:code===0,output}));})}
async function cycle(){if(running){queued=true;return}running=true;const startedAt=new Date().toISOString(),checks=[];await mkdir('artifacts/previous',{recursive:true});
 for(const image of images){try{await copyFile(`artifacts/${image}.png`,`artifacts/previous/${image}.png`)}catch{}}
 for(const args of [['--check','src/app.js'],['--test','tests/model.test.mjs','tests/branding.test.mjs','tests/palette.test.mjs'],...(process.env.PREVIEW_ORIGIN?[['--test','tests/server.test.mjs']]:[]),['scripts/build.mjs'],['tests/browser.mjs']]){const check=await run(process.execPath,args);checks.push(check);if(!check.passed)break}
 const passed=checks.every(c=>c.passed),report={startedAt,finishedAt:new Date().toISOString(),passed,checks,renderTarget:process.env.PREVIEW_URL||'standalone preview; HTTP source parity checked separately when PREVIEW_ORIGIN is set',visualReview:'Screenshots generated for agent/human inspection; automated checks do not judge aesthetics.'};
 await writeFile('artifacts/feedback.json',JSON.stringify(report,null,2));
 await writeFile('artifacts/review.html',`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Starfish render review</title><style>body{font:15px system-ui;background:#161616;color:#eee;margin:40px}h1{font-size:30px}p{color:#aaa}article{margin:35px 0}img{max-width:100%;max-height:900px;border:1px solid #444;border-radius:8px}pre{white-space:pre-wrap;background:#222;padding:20px;border-radius:8px}a{color:#ccc}.pass{color:#9dccae}.fail{color:#e9ab91}</style><h1>Starfish · render review</h1><p class="${passed?'pass':'fail'}">${passed?'PASS':'FAIL'} · ${escape(startedAt)}</p><p>Automatic checks: state transitions, request outcomes, retry, playback gating, browser exceptions, image loading, TV focus and overflow at five viewport widths.</p><p>Render target: ${escape(report.renderTarget)}.</p><p>Screenshots still require visual inspection. ${passed?'Current run shown below.':'Run failed: images may be from a previous run.'}</p><details><summary>Check output</summary>${checks.map(c=>`<h3>${escape(c.command)}</h3><pre>${escape(c.output)}</pre>`).join('')}</details>${images.map(name=>`<article><h2>${name}</h2><img src="${name}.png?v=${encodeURIComponent(startedAt)}" alt="${name} screenshot"><p><a href="previous/${name}.png">Previous capture</a></p></article>`).join('')}</html>`);
 console.log(`${report.finishedAt} ${passed?'PASS':'FAIL'} — artifacts/review.html`);if(!passed)console.error(checks.at(-1).output);running=false;
 if(!watching&&!passed)process.exitCode=1;if(queued){queued=false;await cycle()}}
if(watching){for(const path of ['src','public','tests','scripts','index.html'])watch(path,()=>{clearTimeout(debounce);debounce=setTimeout(()=>cycle().catch(console.error),600)});console.log('Watching source, artwork, tests and build scripts.');}
await cycle();
