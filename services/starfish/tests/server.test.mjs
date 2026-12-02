import { test } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import { spawn } from "node:child_process";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";

const start = (server) =>
  new Promise((r) =>
    server.listen(0, "127.0.0.1", () => r(server.address().port)),
  );
test("service enforces identity, request ownership and truthful progress, and persists encrypted sessions", async () => {
  const directory = await mkdtemp(join(tmpdir(), "starfish-service-test-"));
  let currentRequests = 0,
    requestWrites = 0,
    searchWrites = 0;
  let libraryItems = [];
  let queueUnavailable = false;
  let commands = [],
    history = [],
    queue = [],
    hasFile = false,
    wrongMovie = false;
  const now = Date.now();
  const own = {
    id: 10,
    status: 2,
    type: "movie",
    createdAt: new Date(now - 60_000).toISOString(),
    requestedBy: { id: 7 },
    media: { tmdbId: 123, externalServiceId: 55 },
  };
  const upstream = http.createServer(async (req, res) => {
    res.setHeader("Content-Type", "application/json");
    let result;
    if (req.url === "/Users/Me") result = { Id: "library-user" };
    else if (req.url === "/api/v1/auth/jellyfin") {
      res.setHeader("Set-Cookie", "connect.sid=fixture-cookie; HttpOnly");
      result = { id: 7, jellyfinUserId: "library-user" };
    } else if (req.url.startsWith("/api/v1/movie/"))
      result = {
        id: 123,
        title: "Fixture movie",
        overview: "A test.",
        seasons: [],
      };
    else if (req.url.startsWith("/api/v1/user/7/requests"))
      result = {
        results: [
          {
            id: 10,
            status: 2,
            type: "movie",
            requestedBy: { id: 7 },
            media: { tmdbId: 123, externalServiceId: 55 },
          },
          {
            id: 11,
            status: 2,
            type: "movie",
            requestedBy: { id: 8 },
            media: { tmdbId: 124 },
          },
        ],
      };
    else if (req.url === "/api/v1/request/10") result = own;
    else if (req.url === "/api/v1/request/12")
      result = { ...own, id: 12, status: 1 };
    else if (req.url === "/api/v3/movie/55")
      result = {
        id: 55,
        tmdbId: wrongMovie ? 999 : 123,
        imdbId: "tt123",
        hasFile,
      };
    else if (req.url === "/api/v3/indexer")
      result = [1, 2, 2].map((id) => ({
        id,
        enableAutomaticSearch: true,
        supportsSearch: true,
        implementation: "Torznab",
        fields: [{ name: "baseUrl", value: `http://prowlarr.invalid/${id}/` }],
      }));
    else if (req.url.startsWith("/api/v1/history?"))
      result = { records: history, totalRecords: history.length };
    else if (req.url === "/api/v3/command") {
      if (req.method === "POST") {
        searchWrites++;
        commands = [
          {
            id: 99,
            name: "MoviesSearch",
            body: { movieIds: [55] },
            status: "queued",
            queued: new Date().toISOString(),
          },
        ];
        result = commands[0];
      } else result = commands;
    } else if (req.url === "/api/v1/request/11")
      result = { id: 11, requestedBy: { id: 8 } };
    else if (req.url.startsWith("/Items?")) {
      const url = new URL(req.url, origin);
      assert.equal(url.searchParams.has("AnyProviderIdEquals"), false);
      assert.equal(url.searchParams.get("UserId"), "library-user");
      result = { Items: libraryItems };
    } else if (req.url.startsWith("/Items/")) {
      const url = new URL(req.url, origin);
      assert.equal(url.searchParams.get("UserId"), "library-user");
      assert.equal(req.headers["x-emby-token"], "fixture-jellyfin-token");
      result = libraryItems.find(
        (item) => item.Id === decodeURIComponent(url.pathname.split("/")[2]),
      );
      if (!result) {
        res.statusCode = 404;
        result = { error: "not found" };
      }
    } else if (req.url.startsWith("/api/v3/queue")) {
      currentRequests++;
      if (queueUnavailable) {
        res.statusCode = 503;
        result = { error: "unavailable" };
      } else result = { records: queue, totalRecords: queue.length };
    } else if (req.method === "POST" && req.url === "/api/v1/request") {
      requestWrites++;
      result = { id: 12, status: 1 };
    } else if (req.url === "/api/v1/auth/logout") result = { ok: true };
    else {
      res.statusCode = 404;
      result = { error: "not found" };
    }
    res.end(JSON.stringify(result));
  });
  const port = await start(upstream),
    origin = `http://127.0.0.1:${port}`;
  let child;
  async function boot() {
    child = spawn(process.execPath, ["services/starfish/server.mjs"], {
      cwd: resolve("."),
      env: {
        ...process.env,
        STARFISH_PORT: "0",
        STARFISH_DATA_DIR: directory,
        JELLYFIN_URL: origin,
        SEERR_URL: origin,
        RADARR_URL: origin,
        RADARR_API_KEY: "fixture-key",
        QBITTORRENT_URL: "",
        PROWLARR_URL: origin,
        PROWLARR_INDEXER_URL: "http://prowlarr.invalid",
        PROWLARR_API_KEY: "fixture-key",
      },
      stdio: ["ignore", "pipe", "pipe"],
    });
    return new Promise((resolve, reject) => {
      let output = "";
      child.stdout.on("data", (b) => {
        output += b;
        const match = output.match(/port (\d+)/);
        if (match) resolve(`http://127.0.0.1:${match[1]}`);
      });
      child.once("exit", (code) => reject(Error("Service exited " + code)));
      setTimeout(() => reject(Error("Service startup timeout")), 5000).unref();
    });
  }
  async function stop() {
    if (!child) return;
    await new Promise((r) => {
      child.once("exit", r);
      child.kill();
    });
    child = null;
  }
  try {
    let service = await boot();
    const anonymous = await fetch(service + "/v1/requests");
    assert.equal(anonymous.status, 401);
    const auth = await fetch(service + "/v1/sessions", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        username: "viewer",
        password: "fixture-password",
        jellyfinToken: "fixture-jellyfin-token",
      }),
    });
    assert.equal(auth.status, 200);
    const { token } = await auth.json(),
      headers = {
        Authorization: "Bearer " + token,
        "Content-Type": "application/json",
      };
    const requests = await (
      await fetch(service + "/v1/requests", { headers })
    ).json();
    assert.equal(requests.items.length, 1);
    assert.equal(requests.items[0].stage, "requested");
    assert.notEqual(requests.items[0].stage, "not_found");
    assert.equal(requests.items[0].history.length, 1);
    assert.equal(currentRequests, 1);
    assert.equal(
      (await fetch(service + "/v1/requests/11", { headers })).status,
      403,
    );
    const payload = JSON.stringify({ mediaType: "movie", mediaId: 123 });
    await Promise.all([
      fetch(service + "/v1/requests", {
        method: "POST",
        headers,
        body: payload,
      }),
      fetch(service + "/v1/requests", {
        method: "POST",
        headers,
        body: payload,
      }),
    ]);
    assert.equal(requestWrites, 1);
    for (const id of [11, 12])
      assert.notEqual(
        (
          await fetch(service + `/v1/requests/${id}/search`, {
            method: "POST",
            headers,
          })
        ).status,
        200,
      );
    wrongMovie = true;
    assert.equal(
      (
        await fetch(service + "/v1/requests/10/search", {
          method: "POST",
          headers,
        })
      ).status,
      409,
    );
    wrongMovie = false;
    hasFile = true;
    assert.equal(
      (
        await fetch(service + "/v1/requests/10/search", {
          method: "POST",
          headers,
        })
      ).status,
      409,
    );
    hasFile = false;
    queue = [{ movieId: 55 }];
    assert.equal(
      (
        await fetch(service + "/v1/requests/10/search", {
          method: "POST",
          headers,
        })
      ).status,
      409,
    );
    queue = [];
    const ack = await Promise.all([
      fetch(service + "/v1/requests/10/search", { method: "POST", headers }),
      fetch(service + "/v1/requests/10/search", { method: "POST", headers }),
    ]);
    assert.ok(ack.every((r) => r.status === 200));
    assert.equal(searchWrites, 1);
    const activeSearch = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.equal(activeSearch.stage, "search_queued");
    assert.deepEqual(activeSearch.allowedActions, []);
    await stop();
    service = await boot();
    commands = [
      {
        id: 98,
        name: "MoviesSearch",
        body: { movieIds: [55] },
        status: "completed",
        queued: new Date(now - 30_000).toISOString(),
        started: new Date(now - 25_000).toISOString(),
        ended: new Date(now - 10_000).toISOString(),
      },
    ];
    history = [1, 2].map((id) => ({
      indexerId: id,
      eventType: "indexerQuery",
      successful: true,
      date: new Date(now - 20_000).toISOString(),
      data: { imdbId: "tt123", queryResults: "0" },
    }));
    const observed = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    // The detail request has a creation time; the list fixture intentionally does not.
    assert.equal(observed.stage, "not_found");
    assert.deepEqual(observed.allowedActions, ["search"]);
    history[1].successful = false;
    await stop();
    service = await boot();
    assert.equal(
      (await (await fetch(service + "/v1/requests/10", { headers })).json())
        .stage,
      "indexer_error",
    );
    own.is4k = true;
    libraryItems = [
      {
        Id: "edition",
        Type: "Movie",
        ProviderIds: { Tmdb: "123" },
        LocationType: "FileSystem",
        MediaSources: [
          { Id: "hd-source", MediaStreams: [{ Type: "Video", Width: 1920 }] },
        ],
      },
    ];
    own.media.jellyfinMediaId4k = "edition";
    let edition = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.equal(edition.stage, "unknown");
    assert.deepEqual(edition.allowedActions, []);
    assert.equal(edition.is4k, true);
    assert.equal(
      (
        await fetch(service + "/v1/requests/10/search", {
          method: "POST",
          headers,
        })
      ).status,
      409,
    );
    libraryItems[0].MediaSources.push({
      Id: "uhd-source",
      MediaStreams: [{ Type: "Video", Width: 3840 }],
    });
    edition = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.equal(edition.stage, "ready");
    assert.equal(edition.jellyfinItemId, "edition");
    assert.equal(edition.jellyfinSourceId, "uhd-source");
    libraryItems[0].ProviderIds.Tmdb = "999";
    edition = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.notEqual(edition.stage, "ready");
    assert.equal(edition.jellyfinItemId, null);
    libraryItems[0].ProviderIds.Tmdb = "123";
    libraryItems[0].Type = "Episode";
    edition = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.notEqual(edition.stage, "ready");
    delete own.media.jellyfinMediaId4k;
    own.is4k = false;
    libraryItems = [];
    queue = [
      {
        movieId: 55,
        movie: { tmdbId: 123 },
        status: "downloading",
        size: 100,
        sizeleft: 36,
        downloadId: "fixture-hash",
      },
    ];
    await stop();
    service = await boot();
    let transfer = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.equal(transfer.percent, 64);
    assert.equal(transfer.progressStale, false);
    queueUnavailable = true;
    await stop();
    service = await boot();
    transfer = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.equal(transfer.stage, "unknown");
    assert.equal(transfer.percent, 64);
    assert.equal(transfer.progressStale, true);
    queueUnavailable = false;
    queue = [];
    await stop();
    service = await boot();
    transfer = await (
      await fetch(service + "/v1/requests/10", { headers })
    ).json();
    assert.equal(transfer.percent, null);
    const invalid = await fetch(service + "/v1/requests", {
      method: "POST",
      headers,
      body: JSON.stringify({ mediaType: "tv", mediaId: 123 }),
    });
    assert.equal(invalid.status, 400);
    await stop();
    const disk = await readFile(join(directory, "state.sqlite"));
    assert.equal(disk.includes(Buffer.from("fixture-jellyfin-token")), false);
    assert.equal(disk.includes(Buffer.from("fixture-cookie")), false);
    service = await boot();
    assert.equal(
      (await fetch(service + "/v1/requests", { headers })).status,
      200,
    );
    assert.equal(
      (
        await fetch(service + "/v1/sessions/current", {
          method: "DELETE",
          headers,
        })
      ).status,
      200,
    );
    assert.equal(
      (await fetch(service + "/v1/requests", { headers })).status,
      401,
    );
  } finally {
    await stop();
    await new Promise((r) => upstream.close(r));
    await rm(directory, { recursive: true, force: true });
  }
});
