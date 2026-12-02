import http from "node:http";
import { readFile } from "node:fs/promises";
import { resolve, extname } from "node:path";
const root = resolve(import.meta.dirname, "..");
const mime = {
  ".html": "text/html",
  ".js": "text/javascript",
  ".css": "text/css",
  ".svg": "image/svg+xml",
  ".jpg": "image/jpeg",
  ".png": "image/png",
  ".apk": "application/vnd.android.package-archive",
};
http
  .createServer(async (req, res) => {
    try {
      let path = decodeURIComponent(
        new URL(req.url, "http://localhost").pathname,
      );
      if (path.split("/").some(segment => segment === "." || segment === "..")) throw Error();
      if (path === "/native-review") {
        res.writeHead(302, { Location: "/artifacts/native/review.html" });
        res.end();
        return;
      }
      if (path === "/review") {
        res.writeHead(302, { Location: "/artifacts/review.html" });
        res.end();
        return;
      }
      const review =
        /^\/artifacts\/(review\.html|(?:previous\/)?(?:home-desktop|home-mobile|home-tv|requests-desktop|journey-not-found|journey-mobile|requests-mobile)\.png)$/.test(
          path,
        );
      const native =
        /^\/artifacts\/native\/(review\.html|(?:connect-tv|connect-720p-tv|connect-error-tv|home-tv|home-offline-empty-tv|home-offline-saved-tv|request-import-failed-tv|request-processing-tv|request-stale-tv|request-downloading-tv|request-transfer-stale-tv|request-completed-unverified-tv|settings-720p-tv|settings-1080p-tv|discovery-partial-tv|catalog-requested-tv|series-tv|series-error-tv|next-episode-tv|next-unavailable-tv|next-failed-tv|catalog-unconfirmed-tv|catalog-available-tv|player-(?:paused|seek|subtitles|audio|loading)-(?:720p|1080p)-tv|player-common-(?:compatible-focused|compatible-playing|season-playing|season-confirmation|season-next)-(?:720p|1080p)-tv)\.png)$/.test(
          path,
        );
      const live = /^\/artifacts\/emulator\/(subtitles-final-clean|subtitles-final-picker|subtitles-final-off-checked|subtitles-missing-documentary)\.png$/.test(path);
      const apk = path === "/downloads/starfish-tv-debug.apk";
      if (apk) path = "/artifacts/downloads/starfish-tv-debug.apk";
      if (
        !review &&
        !native &&
        !live &&
        !apk &&
        path !== "/" &&
        !/^\/(src|public)\/[a-zA-Z0-9_./-]+$/.test(path)
      )
        throw Error();
      const file = resolve(root, "." + (path === "/" ? "/index.html" : path));
      if (!file.startsWith(root + "/")) throw Error();
      const data = await readFile(file);
      res.writeHead(200, {
        "Content-Type": mime[extname(file)] || "application/octet-stream",
        "Cache-Control": "no-store",
      });
      res.end(data);
    } catch {
      res.writeHead(404);
      res.end("Not found");
    }
  })
  .listen(
    Number(process.env.PORT || 4173),
    process.env.HOST || "127.0.0.1",
    () =>
      console.log(
        "Starfish mock: http://localhost:" + (process.env.PORT || 4173),
      ),
  );
