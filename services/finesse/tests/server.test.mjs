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
  const directory = await mkdtemp(join(tmpdir(), "finesse-service-test-"));
  let currentRequests = 0,
    requestWrites = 0;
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
    else if (req.url === "/api/v1/request/11")
      result = { id: 11, requestedBy: { id: 8 } };
    else if (req.url.startsWith("/Items?")) result = { Items: [] };
    else if (req.url.startsWith("/api/v3/queue")) {
      currentRequests++;
      result = { records: [] };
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
    child = spawn(process.execPath, ["services/finesse/server.mjs"], {
      cwd: resolve("."),
      env: {
        ...process.env,
        FINESSE_PORT: "0",
        FINESSE_DATA_DIR: directory,
        JELLYFIN_URL: origin,
        SEERR_URL: origin,
        RADARR_URL: origin,
        RADARR_API_KEY: "fixture-key",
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
