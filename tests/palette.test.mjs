import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFile,readdir} from 'node:fs/promises';
import {join} from 'node:path';

const read = path => readFile(new URL('../'+path,import.meta.url),'utf8');
const css = await read('src/style.css');
const spec = await read('docs/UI_SPEC.md');
const tv = await read('apps/tv/src/main/kotlin/dev/starfish/tv/StarfishTheme.kt');
const phone = await read('apps/android/src/main/kotlin/dev/starfish/mobile/MobileTheme.kt');
const apple = await read('apps/ios/Starfish/Views/CinemaStyle.swift');
const canonical = Object.fromEntries([...spec.matchAll(/\| `color\.(\w+)` \| `#([0-9A-F]{6})`/g)].map(([,name,value])=>[name,value]));
const cssTokens = Object.fromEntries([...css.matchAll(/--([\w-]+):([^;}]+)/g)].map(([,name,value])=>[name,value]));
const kotlinColor = (source,name) => source.match(new RegExp(`val ${name} = Color\\(0xFF([0-9A-F]{6})\\)`))?.[1];
function swiftColor(name) {
  const match = apple.match(new RegExp(`static let ${name} = Color\\(red: (\\d+)/255, green: (\\d+)/255, blue: (\\d+)/255\\)`));
  assert.ok(match,'Missing Apple role: '+name);
  return match.slice(1).map(value=>Number(value).toString(16).padStart(2,'0')).join('').toUpperCase();
}
const luminance = hex => {
  const channels = hex.match(/../g).map(value=>parseInt(value,16)/255).map(c=>c<=0.04045?c/12.92:((c+0.055)/1.055)**2.4);
  return channels[0]*0.2126+channels[1]*0.7152+channels[2]*0.0722;
};
const contrast = (a,b) => {
  const x=luminance(a),y=luminance(b);
  return (Math.max(x,y)+0.05)/(Math.min(x,y)+0.05);
};

test('browser, Android clients, Apple source and launcher art agree with the canonical role palette',async()=>{
  for(const [role,variable,tvName,phoneName,swiftName] of [
    ['canvas','bg','Canvas','Cinema','canvas'],
    ['brand','brand','Brand','Brand','brand'],
    ['transferProgress','transfer-progress','TransferProgress','TransferProgress','transferProgress'],
  ]) {
    const expected=canonical[role];
    assert.ok(expected,'Missing canonical role '+role);
    const cssValue=cssTokens[variable].slice(1);
    assert.equal(cssValue.length===3?cssValue.split('').map(c=>c+c).join('').toUpperCase():cssValue.toUpperCase(),expected);
    assert.equal(kotlinColor(tv,tvName),expected,'TV '+role);
    assert.equal(kotlinColor(phone,phoneName),expected,'Phone '+role);
    assert.equal(swiftColor(swiftName),expected,'Apple '+role);
  }
  for(const path of ['apps/tv/src/main/res/drawable/app_icon.xml','apps/tv/src/main/res/drawable/tv_banner.xml','apps/android/src/main/res/drawable/app_icon.xml']) {
    const vector=await read(path);
    assert.ok(vector.includes(`android:fillColor="#${canonical.canvas}"`),path+' starts from the canvas');
    assert.ok(vector.includes(`android:color="#FF${canonical.brand}"`),path+' lights the mark with the brand gradient');
  }
  for(const path of ['apps/tv/src/main/res/values/styles.xml','apps/android/src/main/res/values/styles.xml']) {
    assert.ok((await read(path)).includes(`name="android:windowBackground">#${canonical.canvas}<`),path);
  }
});

test('palette role combinations meet text, progress and focus contrast on opaque surfaces',()=>{
  for(const [role,variable] of [['primaryFill','primary-fill'],['primaryText','primary-text'],['focus','focus'],['success','success'],['warning','warning'],['error','error']]) {
    assert.equal(cssTokens[variable].slice(1).toUpperCase(),canonical[role]);
  }
  for(const surface of ['canvas','surface','surfaceRaised']) {
    for(const text of ['text','textSecondary','textMuted','brand','success','warning','error']) {
      assert.ok(contrast(canonical[text],canonical[surface])>=4.5,`${text} on ${surface}`);
    }
    for(const control of ['progress','transferProgress','focus']) {
      assert.ok(contrast(canonical[control],canonical[surface])>=3,`${control} on ${surface}`);
    }
  }
  assert.ok(contrast(canonical.primaryText,canonical.primaryFill)>=4.5);
  assert.equal(new Set(['brand','transferProgress','success','warning','error'].map(role=>canonical[role])).size,5);
});

test('watch progress uses brand, while transfer, focus and semantic status retain separate roles',async()=>{
  assert.equal(cssTokens['watch-progress'],'var(--brand)');
  assert.equal(cssTokens.accent,'var(--focus)');
  assert.match(css,/\.meter i\{background:var\(--transfer-progress\)\}/);
  assert.match(css,/\.seek\{[^}]*accent-color:var\(--watch-progress\)/);
  assert.match(tv,/val WatchProgress = Brand/);
  const paths=[
    ['apps/tv/src/main/kotlin/dev/starfish/tv/ServiceScreens.kt',/fill = (if \([^)]*\) StarfishColors\.Secondary else )?StarfishColors\.TransferProgress/],
    ['apps/tv/src/main/kotlin/dev/starfish/tv/PlayerTransport.kt',/drawLine\(StarfishColors\.WatchProgress/],
    ['apps/android/src/main/kotlin/dev/starfish/mobile/DetailScreens.kt',/color = TransferProgress, trackColor/],
    ['apps/android/src/main/kotlin/dev/starfish/mobile/MobilePlayer.kt',/setPlayedColor\(Brand\.toArgb\(\)\)/],
    ['apps/ios/Starfish/Views/DetailScreens.swift',/ProgressView\(value: min\(1, max\(0, percent \/ 100\)\)\)\.tint\(StarfishColor\.transferProgress\)/],
  ];
  for(const [path,pattern] of paths) assert.match(await read(path),pattern,path);
  const player=await read('apps/android/src/main/kotlin/dev/starfish/mobile/MobilePlayer.kt');
  const buffered=player.match(/setBufferedColor\(Color\(0xFF([0-9A-F]{6})\)/)?.[1];
  assert.ok(buffered,'Configure the native buffered rail rather than leaving the bright Media3 default');
  assert.ok(contrast(canonical.progress,buffered)>=3,'Played and buffered positions must remain distinguishable');
  for(const role of ['success','warning','error']) assert.equal(swiftColor(role),canonical[role]);
  assert.match(await read('apps/ios/Starfish/Views/DetailScreens.swift'),/request\.stage == "ready" \? StarfishColor\.success : StarfishColor\.warning/);
});

async function productionFiles(root) {
  const entries=await readdir(new URL('../'+root,import.meta.url),{withFileTypes:true});
  const paths=await Promise.all(entries.map(entry=>entry.isDirectory()?productionFiles(join(root,entry.name)):/\.(css|kt|xml|swift)$/.test(entry.name)?[join(root,entry.name)]:[]));
  return paths.flat();
}
test('owned production UI contains no orphaned scarlet brand or progress literals',async()=>{
  for(const root of ['src','apps/tv/src/main','apps/android/src/main','apps/ios/Starfish']) {
    for(const path of await productionFiles(root)) {
      assert.doesNotMatch(await read(path),/#(?:f13643|e33342|e53945|ec3544)\b|0xFF(?:F13643|E33342)\b|green: 54\/255, blue: 67\/255/i,path);
    }
  }
});
