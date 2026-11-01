import { readFile, writeFile, mkdir, stat } from "node:fs/promises";
import { createHash } from "node:crypto";
const folder = "artifacts/native";
await mkdir(folder, { recursive: true });
const shots = [
  "connect-tv",
  "home-tv",
  "request-import-failed-tv",
  "request-processing-tv",
  "settings-720p-tv",
  "settings-1080p-tv",
  "discovery-partial-tv",
  "catalog-requested-tv",
  "request-stale-tv",
  "series-tv",
  "series-error-tv",
  "next-episode-tv",
  "next-unavailable-tv",
  "next-failed-tv",
  "catalog-unconfirmed-tv",
  "catalog-available-tv",
];
const apk = await readFile("artifacts/downloads/finesse-tv-debug.apk");
const hash = createHash("sha256").update(apk).digest("hex");
const captures = [];
for (const name of shots) {
  const info = await stat(`${folder}/${name}.png`);
  if (!info.size) throw Error("Empty native capture: " + name);
  captures.push({ name, at: info.mtime.toISOString() });
}
const suite = await readFile(
  "apps/tv/build/test-results/testDebugUnitTest/TEST-dev.finesse.tv.TvScreensTest.xml",
  "utf8",
);
const failures = Number(suite.match(/failures="(\d+)"/)?.[1] || 0),
  errors = Number(suite.match(/errors="(\d+)"/)?.[1] || 0);
if (failures || errors) throw Error("Native render tests did not pass");
const report = {
  generatedAt: new Date().toISOString(),
  renderTarget: "Robolectric Android API 34, 960×540 plus 1280×720 and 1920×1080 settings; fixture data",
  captures,
  apkSha256: hash,
  physicalTvVerified: false,
};
await writeFile(
  `${folder}/report.json`,
  JSON.stringify(report, null, 2) + "\n",
);
await writeFile(
  `${folder}/review.html`,
  `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Finesse native TV review</title><style>body{background:#141414;color:#f5f5f1;font:16px system-ui;margin:40px}p{color:#bbb;max-width:950px;line-height:1.7}img{max-width:100%;width:960px;border:1px solid #444;border-radius:8px}a{color:#eee}code{overflow-wrap:anywhere}article{margin:35px 0}</style><h1>Finesse · native TV render review</h1><p>These are actual Compose layouts rendered through Robolectric/API 34 using fixtures. They verify layout, not physical TV decoder compatibility or frame pacing. Native render/semantics tests passed, including direct Seerr connection/status states, partial discovery, season browsing, episode-page failure and next-episode controls. Settings are also captured at 1280×720 and 1920×1080. Captures require visual review; passing tests alone do not establish visual quality.</p><p>Generated ${report.generatedAt}. Capture times are listed below. Physical TV installation, D-pad and playback/performance testing remain outstanding.</p><p><a href="/downloads/finesse-tv-debug.apk">Download Android TV debug APK</a></p><p>APK SHA-256: <code>${hash}</code></p>${captures.map((x) => `<article><h2>${x.name}</h2><p>Captured ${x.at} · fixture data</p><img src="/artifacts/native/${x.name}.png" alt="${x.name} native TV render"></article>`).join("")}</html>`,
);
console.log(
  "Native report written; physical-device verification is still required.",
);
