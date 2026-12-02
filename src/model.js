export const titles = [
 {id:'orbit',name:'The Last Orbit',year:2025,type:'Movie',genre:'Sci-fi',duration:128,color:'#9f7650',art:'orbit',tag:'A little further from ordinary.',description:'One final signal. A world beyond the familiar. An astronaut on the edge of the solar system discovers that the longest journey is the one that brings us home.',available:true,progress:32},
 {id:'blue',name:'Into the Blue',year:2024,type:'Series',genre:'Nature',duration:48,color:'#367e89',art:'ocean',description:'Beneath the surface, another world is waiting. Explore the extraordinary lives hidden in our oceans.',available:true,progress:61,episode:2},
 {id:'quiet',name:'The Quiet Hours',year:2025,type:'Movie',genre:'Drama',duration:112,color:'#716b8e',art:'city',description:'Two strangers, one sleepless city, and a conversation that changes everything.',available:true,progress:0},
 {id:'wild',name:'Somewhere Wild',year:2025,type:'Series',genre:'Adventure',duration:44,color:'#5d8059',art:'mountain',description:'Leave the familiar behind. Follow a small group of explorers into the last quiet corners of the world.',available:false,progress:0},
 {id:'after',name:'After the Rain',year:2024,type:'Movie',genre:'Drama',duration:106,color:'#b57960',art:'city',description:'A lost letter brings three generations back to the house they once called home.',available:true,progress:0},
 {id:'dune',name:'Desert Light',year:2025,type:'Movie',genre:'Adventure',duration:121,color:'#b88951',art:'desert',description:'Across a landscape without borders, a photographer follows a story that refuses to stand still.',available:false,progress:0},
 {id:'north',name:'True North',year:2024,type:'Series',genre:'Mystery',duration:52,color:'#537379',art:'mountain',description:'In a town where the sun never rises, a disappearance brings an old secret into the light.',available:true,progress:0},
 {id:'parallel',name:'Parallel Lives',year:2025,type:'Movie',genre:'Sci-fi',duration:118,color:'#75678e',art:'orbit',description:'Every choice creates a different tomorrow. What happens when those tomorrows meet?',available:false,progress:0}
];

// Production adapters will supply observations. A missing queue item is NOT evidence of no results.
export function deriveAcquisition(o={}) {
 if(o.stale)return 'unknown';
 if(o.jellyfinPlayable===true)return 'ready';
 if(o.importError)return 'import_failed';
 if(o.imported)return 'scanning';
 if(o.downloadComplete)return 'preparing';
 if(o.downloadState==='paused')return 'paused';
 if(o.downloadState==='stalled')return 'stalled';
 if(o.downloadState==='downloading')return 'downloading';
 if(o.approval==='pending')return 'approval';
 if(o.indexersHealthy===false)return 'indexer_error';
 if(o.searchComplete===true&&o.indexersHealthy===true&&o.releaseCount===0)return 'not_found';
 if(o.searchComplete===true&&o.releaseCount>0&&o.acceptedCount===0)return 'rejected';
 if(o.searchStarted)return 'searching';
 return 'requested';
}
export const stages=['requested','searching','downloading','preparing','scanning','ready'];
export const labels={requested:'Request received',approval:'Waiting for approval',searching:'Finding a release',downloading:'On its way',preparing:'Adding to your library',scanning:'Almost ready',ready:'Ready to watch',not_found:'No torrent found yet',rejected:'No suitable release',indexer_error:'Search is temporarily unavailable',stalled:'Download has stalled',paused:'Download paused',import_failed:'Download finished. Import needs attention.',unknown:'Status unavailable',failed:'Needs attention'};
export const explanations={requested:'Your request is saved. We’ll pass it to your library manager.',approval:'An owner needs to approve this request before the search can begin.',searching:'Checking your configured indexers for a release that meets your quality preferences.',downloading:'A matching release was found and is downloading to your Pi.',preparing:'The file is downloaded. Your library manager is checking and importing it.',scanning:'The file was imported. Waiting for Jellyfin to make it available.',ready:'Available in your library. Your next watch is ready.',not_found:'The search completed successfully, but your configured indexers returned no releases. Nothing has been sent to the downloader.',rejected:'Releases were found, but none met your quality or language rules. Nothing has been downloaded.',indexer_error:'Your indexers could not be reached. We don’t yet know whether a matching release exists.',stalled:'The download is connected, but no peers are sending data. Your downloaded progress is preserved.',paused:'Your download is paused. Resume it when you’re ready.',import_failed:'The file is on your Pi, but the library manager could not import it. Playback will become available after import and a library scan.',unknown:'We haven’t received a fresh update. The last known progress is preserved.',failed:'We couldn’t complete the last step. Check the request history for context.'};
export const stageIndex={requested:0,approval:0,searching:1,not_found:2,rejected:2,indexer_error:2,downloading:3,stalled:3,paused:3,preparing:4,import_failed:4,scanning:5,ready:5,unknown:-1,failed:-1};
export const issues=['not_found','rejected','indexer_error','stalled','import_failed','unknown','failed'];
export const scenarios=['approval','searching','not_found','rejected','indexer_error','downloading','stalled','paused','preparing','import_failed','scanning','ready','unknown'];
const stamp=()=>new Date().toISOString();
export function makeRequest(stage='requested',percent=0){return {stage,percent,updatedAt:stamp(),events:[{stage,at:stamp()}]};}
export const initialState=()=>({version:2,saved:['quiet','north'],requests:{dune:makeRequest('downloading',64),parallel:makeRequest('not_found')},progress:{},episodes:{},subtitle:'English',audio:'Original',autoplay:true});
export function requestTitle(state,id){if(!titles.some(t=>t.id===id&&!t.available)||state.requests[id])return state;return {...state,requests:{...state.requests,[id]:makeRequest()}};}
export function setRequestStage(state,id,stage){const old=state.requests[id];if(!old||!Object.hasOwn(labels,stage))return state;const at=stamp();const percent=['preparing','import_failed','scanning','ready'].includes(stage)?100:['downloading','stalled','paused'].includes(stage)?Math.min(99,old.percent||42):stage==='unknown'?old.percent:0;return {...state,requests:{...state.requests,[id]:{...old,stage,percent,updatedAt:at,events:[...(old.events||[]),{stage,at}].slice(-30)}}};}
export function advanceRequest(state,id){const r=state.requests[id];if(!r||r.stage==='ready')return state;const retries={not_found:'searching',rejected:'searching',indexer_error:'searching',failed:'searching',unknown:'searching',stalled:'downloading',paused:'downloading',import_failed:'preparing',approval:'searching'};return setRequestStage(state,id,retries[r.stage]||stages[stages.indexOf(r.stage)+1]);}
export function isReady(state,t){return t.available||state.requests[t.id]?.stage==='ready'}
export function toggleSaved(state,id){return {...state,saved:state.saved.includes(id)?state.saved.filter(x=>x!==id):[...state.saved,id]};}
export function loadState(storage){try{const s=JSON.parse(storage.getItem('starfish-demo'));if(!s||!Array.isArray(s.saved)||!s.requests||typeof s.requests!=='object')return initialState();const base=initialState();return {...base,saved:s.saved.filter(id=>titles.some(t=>t.id===id)),requests:Object.fromEntries(Object.entries(s.requests).filter(([id,r])=>titles.some(t=>t.id===id)&&r&&Object.hasOwn(labels,r.stage)).map(([id,r])=>[id,{...makeRequest(r.stage),percent:Math.max(0,Math.min(100,Number(r.percent)||0)),updatedAt:typeof r.updatedAt==='string'&&!isNaN(Date.parse(r.updatedAt))?r.updatedAt:stamp(),events:Array.isArray(r.events)?r.events.filter(e=>e&&Object.hasOwn(labels,e.stage)&&typeof e.at==='string'&&!isNaN(Date.parse(e.at))).slice(-30):[]} ])),progress:Object.fromEntries(titles.map(t=>[t.id,Math.max(0,Math.min(100,Number(s.progress?.[t.id]??t.progress)||0))])),episodes:Object.fromEntries(titles.filter(t=>t.type==='Series').map(t=>[t.id,Math.max(1,Math.min(8,Number(s.episodes?.[t.id])||t.episode||1))])),subtitle:['Off','English','Hindi'].includes(s.subtitle)?s.subtitle:base.subtitle,audio:['Original','Hindi'].includes(s.audio)?s.audio:base.audio,autoplay:typeof s.autoplay==='boolean'?s.autoplay:true};}catch{return initialState()}}
