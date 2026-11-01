import {readFile,writeFile} from 'node:fs/promises';
let html=await readFile('index.html','utf8');
let css=await readFile('src/style.css','utf8');
let js=(await readFile('src/model.js','utf8')).replaceAll('export ','')+'\n'+(await readFile('src/app.js','utf8')).replace(/^import .*\n/,'');
const assets={};for(const name of ['orbit','ocean','mountain','city','desert'])assets[name]='data:image/jpeg;base64,'+Buffer.from(await readFile(`public/${name}.jpg`)).toString('base64');
for(const [name,data] of Object.entries(assets)){css=css.replaceAll(`/public/${name}.jpg`,data);js=js.replaceAll(`/public/${name}.jpg`,data)}
js=js.replaceAll('/public/${t.art}.jpg','${ART[t.art]}');
html=html.replace('<link rel="stylesheet" href="/src/style.css">',`<style>${css}</style>`).replace('<script type="module" src="/src/app.js"></script>',`<script type="module">const ART=${JSON.stringify(assets)};${js}</script>`);
await writeFile('preview.html',html);console.log('Built preview.html — open directly in a browser, no server required.');
