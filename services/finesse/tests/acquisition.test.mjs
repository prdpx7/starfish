import { test } from "node:test";
import assert from "node:assert/strict";
import {
  mappedIndexers,
  searchEvidence,
  safeEvidence,
  queueObservation,
} from "../acquisition.mjs";
const end = "2026-11-01T12:01:00Z",
  start = "2026-11-01T12:00:00Z";
const command = {
  id: 9,
  name: "MoviesSearch",
  body: { movieIds: [55] },
  status: "completed",
  queued: start,
  started: start,
  ended: end,
};
const row = (id, count = 0, successful = true) => ({
  indexerId: id,
  eventType: "indexerQuery",
  successful,
  date: "2026-11-01T12:00:30Z",
  data: { imdbId: "tt123", queryResults: String(count) },
});
const input = (history) => ({
  commands: [command],
  history,
  sources: { ids: [1, 2], unmapped: 0 },
  movie: { id: 55, tmdbId: 123, imdbId: "tt123" },
  requestCreatedAt: "2026-11-01T11:59:00Z",
  historyComplete: true,
  now: Date.parse(end),
});
test("duplicate manager entries count as one actual source and unknown mappings remain unknown", () => {
  const make = (url) => ({
    enableAutomaticSearch: true,
    supportsSearch: true,
    implementation: "Torznab",
    fields: [{ name: "baseUrl", value: url }],
  });
  assert.deepEqual(
    mappedIndexers(
      [
        make("http://sources:9696/1/"),
        make("http://sources:9696/1/"),
        make("http://other/2/"),
      ],
      "http://sources:9696",
    ),
    { ids: [1], unmapped: 1 },
  );
});
test("no results requires a completed command and positive coverage from every mapped source", () => {
  assert.equal(searchEvidence(input([row(1), row(2)])).stage, "not_found");
  assert.equal(searchEvidence(input([row(1)])).stage, "unknown");
  assert.equal(
    searchEvidence({ ...input([]), commands: [] }).stage,
    "requested",
  );
  assert.equal(
    searchEvidence({
      ...input([]),
      commands: [{ ...command, status: "started" }],
    }).stage,
    "searching",
  );
  assert.equal(
    searchEvidence({
      ...input([row(1), row(2)]),
      sources: { ids: [1, 2], unmapped: 1 },
    }).stage,
    "unknown",
  );
});
test("failed, stale, unrelated and uncounted queries cannot prove absence", () => {
  assert.equal(
    searchEvidence(input([row(1), row(2, 0, false)])).stage,
    "indexer_error",
  );
  assert.equal(
    searchEvidence({
      ...input([row(1), row(2)]),
      now: Date.parse(end) + 360_000,
    }).stage,
    "unknown",
  );
  const unrelated = {
    ...row(2),
    data: { imdbId: "tt999", queryResults: "0", query: "same title" },
  };
  assert.equal(searchEvidence(input([row(1), unrelated])).stage, "unknown");
  assert.equal(
    searchEvidence(input([row(1), { ...row(2), date: "2026-11-01T11:50:00Z" }]))
      .stage,
    "unknown",
  );
  assert.equal(
    searchEvidence(input([row(1), { ...row(2), data: { imdbId: "tt123" } }]))
      .stage,
    "unknown",
  );
});
test("returned hits are separate from quality rejection or actual download", () => {
  assert.equal(
    searchEvidence(input([row(1, 4), row(2, 0)])).stage,
    "selecting",
  );
  assert.equal(
    searchEvidence({
      ...input([row(1), row(2)]),
      commands: [{ ...command, status: "failed" }],
    }).stage,
    "search_error",
  );
});
test("transfer completion is import pending and diagnostics redact secrets", () => {
  assert.equal(
    queueObservation({ status: "completed", size: 100, sizeleft: 0 }).stage,
    "importing",
  );
  assert.equal(
    queueObservation({
      trackedDownloadState: "importFailed",
      size: 100,
      sizeleft: 0,
    }).stage,
    "import_failed",
  );
  assert.equal(
    queueObservation({ status: "downloading", size: 100 }).percent,
    null,
  );
  assert.equal(
    safeEvidence("request https://host/path?apiKey=example token=example"),
    "request [path redacted] token=[redacted]",
  );
});

test("truncated history and overlapping commands do not establish a complete search", () => {
  assert.equal(
    searchEvidence({ ...input([row(1), row(2)]), historyComplete: false })
      .stage,
    "unknown",
  );
  assert.equal(
    searchEvidence({
      ...input([row(1), row(2)]),
      commands: [command, { ...command, id: 8 }],
    }).stage,
    "unknown",
  );
});

test("unknown remaining bytes cannot manufacture a completed transfer", () => {
  assert.equal(queueObservation({ size: 100, sizeLeft: null }).percent, null);
  assert.equal(queueObservation({ size: 100, sizeleft: 0 }).percent, 100);
});

test("manager transfer status preserves pause, import and failure facts without downloader access", () => {
  assert.equal(
    queueObservation({ trackedDownloadState: "downloading", status: "paused" })
      .stage,
    "paused",
  );
  assert.equal(
    queueObservation({
      trackedDownloadState: "downloading",
      status: "completed",
    }).stage,
    "importing",
  );
  assert.equal(
    queueObservation({ trackedDownloadState: "imported", status: "completed" })
      .stage,
    "scanning",
  );
  const failed = queueObservation({
    trackedDownloadState: "failedPending",
    errorMessage: "Cannot reach https://private/path?apikey=example",
  });
  assert.equal(failed.stage, "failed");
  assert.equal(failed.evidence[0], "Cannot reach [path redacted]");
});
