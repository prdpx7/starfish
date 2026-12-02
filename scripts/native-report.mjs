import { readFile, writeFile, mkdir, stat } from "node:fs/promises";
import { createHash } from "node:crypto";
const folder = "artifacts/native";
await mkdir(folder, { recursive: true });
const shots = [
  "connect-tv",
  "connect-720p-tv",
  "connect-error-tv",
  "home-tv",
  "home-offline-empty-tv",
  "home-offline-saved-tv",
  "request-import-failed-tv",
  "request-processing-tv",
  "settings-720p-tv",
  "settings-1080p-tv",
  "discovery-partial-tv",
  "catalog-requested-tv",
  "request-stale-tv",
  "request-downloading-tv",
  "request-transfer-stale-tv",
  "request-completed-unverified-tv",
  "series-tv",
  "series-error-tv",
  "next-episode-tv",
  "next-unavailable-tv",
  "next-failed-tv",
  "catalog-unconfirmed-tv",
  "catalog-available-tv",
];
const liveCaptures = [];
for (const name of ["subtitles-final-clean", "subtitles-final-picker", "subtitles-final-off-checked", "subtitles-missing-documentary"]) {
  const info = await stat(`artifacts/emulator/${name}.png`).catch(() => null);
  if (info?.size) liveCaptures.push({ name, at: info.mtime.toISOString() });
}
const playerCaptures = [];
for (const size of ["1080p", "720p"]) {
  for (const state of ["paused", "seek", "subtitles", "audio", "loading"]) {
    const name = `player-${state}-${size}-tv`;
    const info = await stat(`${folder}/${name}.png`).catch(() => null);
    if (info?.size) playerCaptures.push({ name, at: info.mtime.toISOString() });
  }
}
const commonPlayerCaptures = [];
for (const size of ["1080p", "720p"]) {
  for (const state of ["compatible-focused", "compatible-playing", "season-playing", "season-confirmation", "season-next"]) {
    const name = `player-common-${state}-${size}-tv`;
    const info = await stat(`${folder}/${name}.png`).catch(() => null);
    if (info?.size) commonPlayerCaptures.push({ name, at: info.mtime.toISOString() });
  }
}
const apk = await readFile("artifacts/downloads/starfish-tv-debug.apk");
const hash = createHash("sha256").update(apk).digest("hex");
const captures = [];
for (const name of shots) {
  const info = await stat(`${folder}/${name}.png`);
  if (!info.size) throw Error("Empty native capture: " + name);
  captures.push({ name, at: info.mtime.toISOString() });
}
const suite = await readFile(
  "apps/tv/build/test-results/testDebugUnitTest/TEST-dev.starfish.tv.TvScreensTest.xml",
  "utf8",
);
const failures = Number(suite.match(/failures="(\d+)"/)?.[1] || 0),
  errors = Number(suite.match(/errors="(\d+)"/)?.[1] || 0);
if (failures || errors) throw Error("Native render tests did not pass");
const report = {
  generatedAt: new Date().toISOString(),
  renderTarget: "Robolectric API 34 Compose fixtures; AVD player/live captures have separate dated provenance, and inclusion here does not establish a match with the linked APK",
  captures,
  playerCaptures,
  commonPlayerCaptures,
  liveCaptures,
  apkSha256: hash,
  physicalTvVerified: false,
};
await writeFile(
  `${folder}/report.json`,
  JSON.stringify(report, null, 2) + "\n",
);
await writeFile(
  `${folder}/review.html`,
  `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Starfish native TV review</title><style>body{background:#161616;color:#f5f5f1;font:16px system-ui;margin:40px}p{color:#bbb;max-width:950px;line-height:1.7}img{max-width:100%;width:960px;border:1px solid #444;border-radius:8px}a{color:#eee}code{overflow-wrap:anywhere}article{margin:35px 0}</style><h1>Starfish · native TV render review</h1><p><strong>Evidence scope:</strong> Dated AVD player and live-service captures retain their original checkpoint provenance. Inclusion here is not proof they were run against the APK linked below; consult the session handoff for matching acceptance.</p><p>These are actual Compose layouts rendered through Robolectric/API 34 using fixtures. They verify layout, not physical TV decoder compatibility or frame pacing. Native render/semantics tests passed, including offline empty/saved-library states, direct Seerr connection/status states, completed requests without confirmed playback, transfer bytes/rates, stale transfer data, partial discovery, season browsing, episode-page failure and next-episode controls. Settings are also captured at 1280×720 and 1920×1080. Captures require visual review; passing tests alone do not establish visual quality.</p><p>Generated ${report.generatedAt}. Capture times are listed below. An earlier checkpoint installed a debug build on the Sony TV with initial startup diagnostics; this update did not touch it. Full physical playback/decoder validation remains outstanding.</p><p><a href="/downloads/starfish-tv-debug.apk">Download Android TV debug APK</a></p><p>APK SHA-256: <code>${hash}</code></p>${playerCaptures.length ? `<h2>TV transport · local Media3 AVD fixtures</h2><p>Actual Compose transport over a real Media3 video surface in the API 31 finesse-tv AVD. Synthetic PC-only MP4/HLS and captions; no Pi calls or viewing-state mutations. Remote/seek/track tests pass; these are not physical-TV/audio/decoder-performance or native mobile results.</p>${playerCaptures.map((x) => `<article><h3>${x.name}</h3><p>Captured ${x.at} · local AVD fixture</p><img src="/artifacts/native/${x.name}.png" alt="${x.name} AVD fixture"></article>`).join("")}` : ""}${commonPlayerCaptures.length ? `<h2>TV player · common KMP state and actual D-pad</h2><p>Actual PlayerScreen with the common LibraryOwner/model, Media3, D-pad retry and cross-season confirmation at both TV sizes. Initial refusal retains resume/source without inventing Start; actual EOS marks completion, and crossing seasons waits for explicit Play even with autoplay enabled. PC-only synthetic media and RAM metadata/session/settings/cache/report fixtures, not live Jellyfin acknowledgement, persisted preferences, physical-TV performance or Apple execution.</p>${commonPlayerCaptures.map((x) => `<article><h3>${x.name}</h3><p>Captured ${x.at} · local AVD/common-model fixture</p><img src="/artifacts/native/${x.name}.png" alt="${x.name} AVD/common-model fixture"></article>`).join("")}` : ""}${liveCaptures.length ? `<h2>Historical Jellyfin delivery · earlier live AVD evidence</h2><p>These captures predate the current transport and Media3 changes; they are not a retest of this APK. Android TV API 31, finesse-tv AVD at 1920×1080. Sahara rendered Jellyfin-delivered English SRT alongside DirectPlay video. Remote Off/re-enable retained the paused position. Steal This Film reports no exposed subtitles without blocking its server-compatible video. These dated captures are emulator integration evidence, not fixture renders or physical-TV/audio/performance verification.</p>${liveCaptures.map((x) => `<article><h3>${x.name}</h3><p>Captured ${x.at} · historical live AVD and existing Jellyfin</p><img src="/artifacts/emulator/${x.name}.png" alt="${x.name} historical live AVD capture"></article>`).join("")}` : ""}<h2>Compose fixture renders</h2>${captures.map((x) => `<article><h2>${x.name}</h2><p>Captured ${x.at} · fixture data</p><img src="/artifacts/native/${x.name}.png" alt="${x.name} native TV render"></article>`).join("")}</html>`,
);
console.log(
  "Native report written; physical-device verification is still required.",
);
