import http from "node:http";
import {
  mappedIndexers,
  searchEvidence,
  queueObservation,
} from "./acquisition.mjs";
import {
  randomBytes,
  createHash,
  createCipheriv,
  createDecipheriv,
} from "node:crypto";
import {
  mkdirSync,
  readFileSync,
  writeFileSync,
  existsSync,
  chmodSync,
} from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";

const base = (value) => {
  const u = new URL(value);
  if (
    !["http:", "https:"].includes(u.protocol) ||
    u.username ||
    u.password ||
    u.search ||
    u.hash
  )
    throw Error("Invalid upstream URL");
  return u.href.replace(/\/$/, "");
};
const config = {
  jellyfin: base(process.env.JELLYFIN_URL || "http://127.0.0.1:8096"),
  seerr: base(process.env.SEERR_URL || "http://127.0.0.1:5055"),
  radarr: process.env.RADARR_URL ? base(process.env.RADARR_URL) : null,
  radarrKey: process.env.RADARR_API_KEY || "",
  prowlarr: process.env.PROWLARR_URL ? base(process.env.PROWLARR_URL) : null,
  prowlarrKey: process.env.PROWLARR_API_KEY || "",
  prowlarrIndexerUrl: process.env.PROWLARR_INDEXER_URL
    ? base(process.env.PROWLARR_INDEXER_URL)
    : null,
  qb: process.env.QBITTORRENT_URL ? base(process.env.QBITTORRENT_URL) : null,
};
const directory =
  process.env.FINESSE_DATA_DIR ||
  join(homedir(), ".local/share/finesse-service");
mkdirSync(directory, { recursive: true, mode: 0o700 });
const keyPath = join(directory, "session.key");
if (!existsSync(keyPath))
  writeFileSync(keyPath, randomBytes(32), { mode: 0o600, flag: "wx" });
const secret = readFileSync(keyPath);
const database = new DatabaseSync(join(directory, "state.sqlite"));
database.exec(
  "PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS sessions (id TEXT PRIMARY KEY, value TEXT NOT NULL, created INTEGER NOT NULL); CREATE TABLE IF NOT EXISTS events (user_id INTEGER NOT NULL, request_id INTEGER NOT NULL, stage TEXT NOT NULL, observed_at TEXT NOT NULL); CREATE INDEX IF NOT EXISTS events_request ON events(user_id, request_id);",
);
chmodSync(join(directory, "state.sqlite"), 0o600);
database.exec(
  "CREATE TABLE IF NOT EXISTS transfers (user_id INTEGER NOT NULL, request_id INTEGER NOT NULL, download_id TEXT NOT NULL, percent INTEGER NOT NULL, observed_at TEXT NOT NULL, PRIMARY KEY(user_id,request_id));",
);
const seal = (value) => {
  const iv = randomBytes(12),
    cipher = createCipheriv("aes-256-gcm", secret, iv);
  const data = Buffer.concat([
    cipher.update(JSON.stringify(value)),
    cipher.final(),
  ]);
  return Buffer.concat([iv, cipher.getAuthTag(), data]).toString("base64");
};
const unseal = (value) => {
  const bytes = Buffer.from(value, "base64"),
    decipher = createDecipheriv("aes-256-gcm", secret, bytes.subarray(0, 12));
  decipher.setAuthTag(bytes.subarray(12, 28));
  return JSON.parse(
    Buffer.concat([
      decipher.update(bytes.subarray(28)),
      decipher.final(),
    ]).toString(),
  );
};
const sessions = {
  get(id) {
    const row = database
      .prepare("SELECT value FROM sessions WHERE id=?")
      .get(id);
    return row ? unseal(row.value) : null;
  },
  set(id, value) {
    database
      .prepare("INSERT OR REPLACE INTO sessions VALUES (?,?,?)")
      .run(id, seal(value), value.created);
  },
  delete(id) {
    database.prepare("DELETE FROM sessions WHERE id=?").run(id);
  },
};
const rates = new Map(),
  inflight = new Map(),
  cache = new Map();
const sessionAge = 30 * 24 * 60 * 60 * 1000;
const hash = (s) => createHash("sha256").update(s).digest("hex");
class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}
async function upstream(url, { headers = {}, body, method = "GET" } = {}) {
  const r = await fetch(url, {
    method,
    headers: {
      Accept: "application/json",
      ...headers,
      ...(body ? { "Content-Type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(12_000),
    redirect: "error",
  });
  if (!r.ok)
    throw new ApiError(
      r.status === 401 || r.status === 403 ? r.status : 502,
      r.status === 401
        ? "Your service session expired. Sign in again."
        : r.status === 403
          ? "Your account cannot perform this action."
          : "An upstream service could not complete this action.",
    );
  return {
    data: r.status === 204 ? null : await r.json(),
    cookies: r.headers.getSetCookie?.() || [],
  };
}
async function readJson(req) {
  let bytes = 0,
    parts = [];
  for await (const part of req) {
    bytes += part.length;
    if (bytes > 16_384) throw new ApiError(413, "Request too large.");
    parts.push(part);
  }
  try {
    return JSON.parse(Buffer.concat(parts).toString());
  } catch {
    throw new ApiError(400, "Invalid JSON.");
  }
}
function cookieSession(cookies) {
  return cookies.map((c) => c.split(";")[0]).join("; ");
}
async function seerr(s, path, options = {}) {
  return (
    await upstream(config.seerr + "/api/v1" + path, {
      ...options,
      headers: { Cookie: s.cookie },
    })
  ).data;
}
async function memo(key, ttl, work) {
  const previous = cache.get(key);
  if (previous && Date.now() - previous.at < ttl) return previous.value;
  if (inflight.has(key)) return inflight.get(key);
  const task = work()
    .then((value) => {
      if (cache.size > 300) cache.delete(cache.keys().next().value);
      cache.set(key, { at: Date.now(), value });
      return value;
    })
    .finally(() => inflight.delete(key));
  inflight.set(key, task);
  return task;
}
function authorize(req) {
  const token = req.headers.authorization?.replace(/^Bearer /, "");
  const s = token && sessions.get(hash(token));
  if (!s || Date.now() - s.created > sessionAge)
    throw new ApiError(401, "Sign in to the Finesse service again.");
  return s;
}
const catalog = (t) => ({
  id: t.id,
  name: t.title || t.name || "Untitled",
  type: t.mediaType || t.type,
  overview: t.overview || "",
  year: (t.releaseDate || t.firstAirDate || "").slice(0, 4),
  posterPath: t.posterPath || null,
  backdropPath: t.backdropPath || null,
  status: t.mediaInfo?.status || null,
  jellyfinItemId: t.mediaInfo?.jellyfinMediaId || null,
  seasons: (t.seasons || [])
    .filter((x) => x.seasonNumber > 0)
    .map((x) => x.seasonNumber),
});
async function ownedRequest(s, id) {
  const r = await seerr(s, "/request/" + id);
  if (r.requestedBy?.id !== s.userId)
    throw new ApiError(403, "This request belongs to another profile.");
  return r;
}
async function radarr(path, options = {}) {
  if (!config.radarr || !config.radarrKey)
    throw new ApiError(503, "The movie library manager is not connected.");
  return (
    await upstream(config.radarr + "/api/v3" + path, {
      ...options,
      headers: { "X-Api-Key": config.radarrKey },
    })
  ).data;
}
async function managedMovie(r, fresh = false) {
  const id = r.media?.externalServiceId;
  if (!Number.isSafeInteger(id) || id < 1) return null;
  const movie = fresh
    ? await radarr(`/movie/${id}`)
    : await memo(`radarr:movie:${id}`, 10_000, () => radarr(`/movie/${id}`));
  if (movie.tmdbId !== r.media.tmdbId)
    throw new ApiError(
      409,
      "The library-manager identity does not match this request.",
    );
  return movie;
}
async function movieQueue(movieId, fresh = false) {
  const path = `/queue?page=1&pageSize=200&includeMovie=true&movieIds=${movieId}`;
  if (fresh) return radarr(path);
  const page = await memo("radarr:queue", 3_000, () =>
    radarr("/queue?page=1&pageSize=200&includeMovie=true"),
  );
  if (
    page.totalRecords > page.records?.length &&
    !page.records.some((q) => q.movieId === movieId)
  )
    return memo(`radarr:queue:${movieId}`, 3_000, () => radarr(path));
  return page;
}
async function observedMovieSearch(r, movie) {
  const commands = await memo("radarr:commands", 5_000, () =>
    radarr("/command"),
  );
  const basic = {
    commands,
    movie,
    requestCreatedAt: r.createdAt,
    history: [],
    sources: { ids: [], unmapped: 0 },
  };
  const initial = searchEvidence(basic);
  if (!initial.needsHistory) return initial;
  if (!config.prowlarr || !config.prowlarrKey)
    return {
      stage: "unknown",
      complete: false,
      evidence: [
        "Search command observed, but source-query telemetry is not connected.",
      ],
    };
  const settings = await memo("radarr:indexers", 30_000, () =>
    radarr("/indexer"),
  );
  const sources = mappedIndexers(
    settings,
    config.prowlarrIndexerUrl || config.prowlarr,
  );
  const windowStart = Date.parse(initial.windowStart) - 2000;
  const history = [];
  let historyComplete = false;
  for (let page = 1; page <= 3; page++) {
    const data = await memo(
      `prowlarr:history:${page}`,
      5_000,
      async () =>
        (
          await upstream(
            config.prowlarr +
              `/api/v1/history?page=${page}&pageSize=200&eventType=2&sortKey=date&sortDirection=descending`,
            { headers: { "X-Api-Key": config.prowlarrKey } },
          )
        ).data,
    );
    history.push(...(data.records || []));
    const oldest = Date.parse(history.at(-1)?.date);
    if (
      history.length >= data.totalRecords ||
      (Number.isFinite(oldest) && oldest < windowStart)
    ) {
      historyComplete = true;
      break;
    }
    if (!data.records?.length) break;
  }
  return searchEvidence({ ...basic, sources, history, historyComplete });
}
async function searchRequest(s, r) {
  if (r.status !== 2 || r.type !== "movie" || r.is4k === true)
    throw new ApiError(
      409,
      "Only approved standard-quality movie requests can be searched with this library manager.",
    );
  const movie = await managedMovie(r, true);
  if (!movie)
    throw new ApiError(
      409,
      "The request has not been linked to the movie library manager yet.",
    );
  if (movie.hasFile)
    throw new ApiError(
      409,
      "The movie is already imported. Wait for library scanning instead of downloading it again.",
    );
  const queue = await movieQueue(movie.id, true);
  if (
    queue.records?.some(
      (q) => q.movieId === movie.id || q.movie?.tmdbId === movie.tmdbId,
    )
  )
    throw new ApiError(
      409,
      "A download or import is already in progress. Open its journey instead.",
    );
  return memo(`search-action:${s.userId}:${r.id}`, 30_000, async () => {
    const active = (await radarr("/command")).find(
      (c) =>
        c.name === "MoviesSearch" &&
        c.body?.movieIds?.includes(movie.id) &&
        ["queued", "started"].includes(c.status),
    );
    const command =
      active ||
      (await radarr("/command", {
        method: "POST",
        body: { name: "MoviesSearch", movieIds: [movie.id] },
      }));
    cache.delete("radarr:commands");
    return { commandId: command.id, status: command.status };
  });
}
async function observe(s, r) {
  const media = r.media || {},
    tmdb = media.tmdbId,
    type = r.type || media.mediaType;
  const title = await memo(`title:${s.userId}:${type}:${tmdb}`, 60_000, () =>
    seerr(s, `/${type === "tv" ? "tv" : "movie"}/${tmdb}`),
  );
  let stage =
    r.status === 1
      ? "approval"
      : r.status === 3
        ? "denied"
        : r.status === 4
          ? "failed"
          : "requested";
  let percent = null;
  let queueConfirmed = false;
  let downloadId = "",
    progressUnavailable = false,
    progressStale = false,
    progressUpdatedAt = null;
  let jellyfinItemId = null;
  let evidence = [];
  let fresh = true;
  let allowedActions = r.status === 4 ? ["retry"] : [];
  if (stage === "approval")
    evidence.push(
      "Seerr is waiting for approval. No download has been confirmed.",
    );
  if (stage === "denied") evidence.push("The owner declined this request.");
  if (r.status === 2) {
    try {
      const query = new URLSearchParams({
        UserId: s.jellyfinUser,
        Recursive: "true",
        AnyProviderIdEquals: `tmdb.${tmdb}`,
        IncludeItemTypes: type === "tv" ? "Episode" : "Movie",
        Limit: "1",
        Fields: "MediaSources",
      });
      const result = (
        await upstream(`${config.jellyfin}/Items?${query}`, {
          headers: { "X-Emby-Token": s.jellyfinToken },
        })
      ).data;
      const playable = result.Items?.find((x) =>
        x.MediaSources?.some(
          (source) =>
            !r.is4k ||
            source.MediaStreams?.some(
              (stream) => stream.Type === "Video" && stream.Width >= 3840,
            ),
        ),
      );
      if (playable && type !== "tv") {
        stage = "ready";
        jellyfinItemId = playable.Id;
        evidence.push(
          "Jellyfin exposes an authorized library item. Playback negotiation is still performed on Play.",
        );
      }
    } catch {
      fresh = false;
      evidence.push("Jellyfin availability could not be refreshed.");
    }
    if (
      stage !== "ready" &&
      type !== "tv" &&
      r.is4k !== true &&
      config.radarr &&
      config.radarrKey
    ) {
      try {
        const movie = await managedMovie(r);
        const queue = movie ? await movieQueue(movie.id) : { records: [] };
        queueConfirmed = movie != null;
        const entry = queue.records?.find((q) =>
          q.movie?.tmdbId != null
            ? q.movie.tmdbId === tmdb
            : movie && q.movieId === movie.id,
        );
        if (entry) {
          downloadId = entry.downloadId || "";
          const observation = queueObservation(entry);
          stage = observation.stage;
          percent = observation.percent;
          evidence.push(...observation.evidence);
          if (entry.downloadId && config.qb) {
            try {
              const torrents = (
                await upstream(
                  config.qb +
                    "/api/v2/torrents/info?hashes=" +
                    encodeURIComponent(entry.downloadId),
                )
              ).data;
              const torrent = torrents[0];
              if (torrent) {
                percent = Math.round(torrent.progress * 100);
                if (["pausedDL", "stoppedDL"].includes(torrent.state))
                  stage = "paused";
                else if (torrent.state === "stalledDL") stage = "stalled";
                else if (torrent.progress >= 1 && stage === "downloading")
                  stage = "importing";
              }
            } catch {
              if (percent == null) progressUnavailable = true;
              evidence.push(
                "Downloader details are unavailable; library-manager status is retained.",
              );
            }
          }
        } else if (movie) {
          if (movie.hasFile) {
            stage = "scanning";
            evidence.push(
              "The library manager confirms an imported file. Waiting for Jellyfin availability.",
            );
          } else {
            allowedActions = ["search"];
            try {
              const search = await observedMovieSearch(r, movie);
              stage = search.stage;
              if (["search_queued", "searching"].includes(stage))
                allowedActions = [];
              evidence.push(...search.evidence);
            } catch {
              stage = "unknown";
              evidence.push(
                "Search-source telemetry could not be refreshed. An empty queue does not establish a completed search.",
              );
            }
          }
        } else
          evidence.push(
            "The request has not been linked to this library manager yet.",
          );
      } catch {
        fresh = false;
        progressUnavailable = !queueConfirmed;
        evidence.push(
          "Library-manager observations are temporarily unavailable.",
        );
      }
    }
    if (r.is4k && stage !== "ready") {
      stage = "unknown";
      evidence.push(
        "A matching playable 4K source has not been confirmed. The standard movie manager will not be used to change a 4K request.",
      );
    }
    if (type === "tv" && stage !== "ready")
      evidence.push(
        "Episode-level Sonarr correlation is not configured yet. Season readiness is not inferred from one episode.",
      );
  }
  if (!fresh && stage !== "ready") stage = "unknown";
  const transfer = database
    .prepare(
      "SELECT download_id AS downloadId,percent,observed_at AS observedAt FROM transfers WHERE user_id=? AND request_id=?",
    )
    .get(s.userId, r.id);
  if (Number.isFinite(percent)) {
    progressUpdatedAt = new Date().toISOString();
    const whole = Math.floor(Math.max(0, Math.min(100, percent)));
    database
      .prepare("INSERT OR REPLACE INTO transfers VALUES (?,?,?,?,?)")
      .run(s.userId, r.id, downloadId, whole, progressUpdatedAt);
  } else if (
    progressUnavailable &&
    transfer &&
    (!downloadId || transfer.downloadId === downloadId)
  ) {
    percent = transfer.percent;
    progressStale = true;
    progressUpdatedAt = transfer.observedAt;
    evidence.push(
      "Transfer status could not be refreshed. The displayed percentage is the last confirmed value.",
    );
  } else if (transfer)
    database
      .prepare("DELETE FROM transfers WHERE user_id=? AND request_id=?")
      .run(s.userId, r.id);

  const previous = database
    .prepare(
      "SELECT stage FROM events WHERE user_id=? AND request_id=? ORDER BY rowid DESC LIMIT 1",
    )
    .get(s.userId, r.id);
  if (previous?.stage !== stage)
    database
      .prepare("INSERT INTO events VALUES (?,?,?,?)")
      .run(s.userId, r.id, stage, new Date().toISOString());
  const history = database
    .prepare(
      "SELECT stage,observed_at AS observedAt FROM events WHERE user_id=? AND request_id=? ORDER BY rowid DESC LIMIT 30",
    )
    .all(s.userId, r.id)
    .reverse();
  return {
    history,
    allowedActions,
    is4k: r.is4k === true,
    jellyfinItemId,
    id: r.id,
    mediaId: tmdb,
    mediaType: type,
    title: title.title || title.name,
    overview: title.overview || "",
    stage,
    percent,
    progressStale,
    progressUpdatedAt,
    evidence,
    updatedAt: new Date().toISOString(),
    requestedAt: r.createdAt,
    posterPath: title.posterPath || null,
    seasons: r.seasons?.map((x) => x.seasonNumber) || [],
  };
}
const server = http.createServer(async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  try {
    const url = new URL(req.url, "http://localhost");
    if (req.method === "GET" && url.pathname === "/health") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ name: "Finesse", version: "0.1.0" }));
      return;
    }
    const ip = req.socket.remoteAddress;
    const rate = rates.get(ip) || {
      start: Date.now(),
      count: 0,
      loginCount: 0,
    };
    if (Date.now() - rate.start > 60_000) {
      rate.start = Date.now();
      rate.count = 0;
      rate.loginCount = 0;
    }
    if (++rate.count > 180)
      throw new ApiError(429, "Too many requests. Try again shortly.");
    rates.set(ip, rate);
    let result;
    if (req.method === "POST" && url.pathname === "/v1/sessions") {
      if (++rate.loginCount > 10)
        throw new ApiError(
          429,
          "Too many sign-in attempts. Try again shortly.",
        );
      const body = await readJson(req);
      if (
        typeof body.jellyfinToken !== "string" ||
        typeof body.username !== "string" ||
        typeof body.password !== "string"
      )
        throw new ApiError(400, "Sign-in details are required.");
      const jf = (
        await upstream(config.jellyfin + "/Users/Me", {
          headers: { "X-Emby-Token": body.jellyfinToken },
        })
      ).data;
      const login = await upstream(config.seerr + "/api/v1/auth/jellyfin", {
        method: "POST",
        body: { username: body.username, password: body.password },
      });
      if (login.data.jellyfinUserId !== jf.Id)
        throw new ApiError(
          403,
          "The request account does not match your library profile.",
        );
      const cookie = cookieSession(login.cookies);
      if (!cookie)
        throw new ApiError(502, "Seerr did not establish a session.");
      const token = randomBytes(32).toString("base64url");
      sessions.set(hash(token), {
        userId: login.data.id,
        jellyfinUser: jf.Id,
        jellyfinToken: body.jellyfinToken,
        cookie,
        created: Date.now(),
      });
      result = { token, userId: login.data.id };
    } else {
      const s = authorize(req);
      if (req.method === "GET" && url.pathname === "/v1/search") {
        const q = url.searchParams.get("q")?.slice(0, 200).trim();
        if (!q) throw new ApiError(400, "Enter a title.");
        const data = await seerr(
          s,
          "/search?query=" + encodeURIComponent(q) + "&page=1",
        );
        result = {
          items: (data.results || [])
            .filter((x) => x.mediaType === "movie" || x.mediaType === "tv")
            .map(catalog),
        };
      } else if (req.method === "GET" && url.pathname === "/v1/discover") {
        const data = await seerr(s, "/discover/movies?page=1");
        result = {
          items: (data.results || []).map((t) =>
            catalog({ ...t, mediaType: "movie" }),
          ),
        };
      } else if (
        req.method === "GET" &&
        /^\/v1\/catalog\/(movie|tv)\/\d+$/.test(url.pathname)
      ) {
        const [, , , type, id] = url.pathname.split("/");
        const data = await seerr(s, `/${type}/${id}`);
        result = catalog({ ...data, mediaType: type });
      } else if (
        req.method === "POST" &&
        /^\/v1\/requests\/\d+\/search$/.test(url.pathname)
      ) {
        const request = await ownedRequest(
          s,
          Number(url.pathname.split("/")[3]),
        );
        result = await searchRequest(s, request);
      } else if (
        req.method === "POST" &&
        /^\/v1\/requests\/\d+\/retry$/.test(url.pathname)
      ) {
        const request = await ownedRequest(
          s,
          Number(url.pathname.split("/")[3]),
        );
        if (request.status !== 4)
          throw new ApiError(
            409,
            "Retry is only available for a failed Seerr request. Other issues need a targeted owner repair.",
          );
        result = await seerr(s, `/request/${request.id}/retry`, {
          method: "POST",
        });
      } else if (req.method === "POST" && url.pathname === "/v1/requests") {
        const body = await readJson(req);
        if (
          !["movie", "tv"].includes(body.mediaType) ||
          !Number.isSafeInteger(body.mediaId) ||
          body.mediaId <= 0
        )
          throw new ApiError(400, "Choose a valid movie or series.");
        if (
          body.mediaType === "tv" &&
          (!Array.isArray(body.seasons) ||
            !body.seasons.length ||
            !body.seasons.every(
              (n) => Number.isSafeInteger(n) && n >= 0 && n <= 100,
            ))
        )
          throw new ApiError(400, "Select seasons explicitly.");
        const key = `request:${s.userId}:${body.mediaType}:${body.mediaId}:${JSON.stringify(body.seasons || [])}`;
        result = await memo(key, 30_000, () =>
          seerr(s, "/request", {
            method: "POST",
            body: {
              mediaType: body.mediaType,
              mediaId: body.mediaId,
              ...(body.mediaType === "tv" ? { seasons: body.seasons } : {}),
            },
          }),
        );
        result = { id: result.id, status: result.status };
      } else if (req.method === "GET" && url.pathname === "/v1/requests") {
        const data = await seerr(
          s,
          `/user/${s.userId}/requests?take=20&skip=0`,
        );
        const requests = (data.results || []).filter(
          (r) => r.requestedBy?.id === s.userId,
        );
        const items = [];
        for (let i = 0; i < requests.length; i += 3)
          items.push(
            ...(await Promise.all(
              requests.slice(i, i + 3).map((r) => observe(s, r)),
            )),
          );
        result = { items };
      } else if (
        req.method === "GET" &&
        /^\/v1\/requests\/\d+$/.test(url.pathname)
      ) {
        result = await observe(
          s,
          await ownedRequest(s, Number(url.pathname.split("/").at(-1))),
        );
      } else if (
        req.method === "DELETE" &&
        url.pathname === "/v1/sessions/current"
      ) {
        sessions.delete(
          hash(req.headers.authorization.replace(/^Bearer /, "")),
        );
        await seerr(s, "/auth/logout", { method: "POST" }).catch(() => {});
        result = { ok: true };
      } else throw new ApiError(404, "Not found.");
    }
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify(result));
  } catch (e) {
    res.writeHead(e.status || 502, { "Content-Type": "application/json" });
    res.end(
      JSON.stringify({
        error: e.status
          ? e.message
          : "The service is temporarily unavailable. Try again.",
      }),
    );
  }
});
setInterval(() => {
  const now = Date.now();
  database
    .prepare("DELETE FROM sessions WHERE created<?")
    .run(now - sessionAge);
  for (const [k, v] of rates) if (now - v.start > 60_000) rates.delete(k);
}, 60_000).unref();
server.requestTimeout = 15_000;
server.headersTimeout = 10_000;
server.listen(
  Number(process.env.FINESSE_PORT || 4180),
  process.env.FINESSE_HOST || "127.0.0.1",
  () =>
    console.log("Finesse service listening on port " + server.address().port),
);
