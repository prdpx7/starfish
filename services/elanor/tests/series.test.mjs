import { test } from "node:test";
import assert from "node:assert/strict";
import { SeriesAcquisition } from "../series.mjs";
import { episodeSearchEvidence } from "../acquisition.mjs";

const request = {
  id: 8,
  type: "tv",
  status: 2,
  media: { externalServiceId: 55, tvdbId: 1234, tmdbId: 5678 },
  seasons: [{ seasonNumber: 1 }],
};
const series = {
  id: 55,
  tvdbId: 1234,
  tmdbId: 5678,
  title: "Fixture series",
  seasons: [{ seasonNumber: 1, statistics: { totalEpisodeCount: 2 } }],
};
const episodes = [
  {
    id: 101,
    seriesId: 55,
    tvdbId: 11,
    seasonNumber: 1,
    episodeNumber: 1,
    hasFile: true,
    monitored: true,
  },
  {
    id: 102,
    seriesId: 55,
    tvdbId: 12,
    seasonNumber: 1,
    episodeNumber: 2,
    hasFile: false,
    monitored: true,
  },
];
const session = { userId: 7 };

function fixture() {
  const state = {
    series: structuredClone(series),
    episodes: structuredClone(episodes),
    queue: [],
    writes: 0,
  };
  const api = async (path, options = {}) => {
    if (path === "/series/55") return state.series;
    if (path.startsWith("/episode?")) return state.episodes;
    if (path.startsWith("/episode/"))
      return state.episodes.find((e) => e.id === Number(path.split("/")[2]));
    if (path.startsWith("/queue?"))
      return { records: state.queue, totalRecords: state.queue.length };
    if (path === "/command") {
      if (options.method === "POST") {
        state.writes++;
        return { id: 88, status: "queued" };
      }
      return [];
    }
    throw Error("Unexpected manager request " + path);
  };
  const library = {
    title: async () => ({ Id: "jf-series" }),
    season: async () => ({
      complete: true,
      items: [
        {
          Id: "jf-e1",
          Type: "Episode",
          SeriesId: "jf-series",
          ProviderIds: { Tvdb: "11" },
          MediaSourceCount: 1,
        },
      ],
    }),
  };
  const adapter = new SeriesAcquisition(
    api,
    library,
    (_, __, work) => work(),
    async () => ({
      stage: "not_found",
      evidence: ["All mapped sources returned zero hits for this episode."],
    }),
  );
  return { state, adapter };
}

test("a playable episode does not make a partly unavailable request ready", async () => {
  const { adapter } = fixture();
  const summary = await adapter.summary(session, request);
  assert.equal(summary.stage, "partial");
  assert.equal(summary.episodeSummary.ready, 1);
  assert.equal(summary.episodeSummary.total, 2);
  const page = await adapter.page(session, request, 1, 0);
  assert.deepEqual(
    page.items.map((e) => e.stage),
    ["ready", "not_found"],
  );
  assert.equal(page.items[0].jellyfinItemId, "jf-e1");
  assert.deepEqual(page.items[1].allowedActions, ["search"]);
});

test("a completed episode transfer waits for import and cannot enable Play", async () => {
  const { state, adapter } = fixture();
  state.queue = [
    {
      seriesId: 55,
      episodeId: 102,
      downloadId: "pack",
      status: "completed",
      size: 100,
      sizeleft: 0,
    },
  ];
  const page = await adapter.page(session, request, 1, 0);
  assert.equal(page.items[1].stage, "importing");
  assert.equal(page.items[1].percent, 100);
  assert.equal(page.items[1].jellyfinItemId, null);
});

test("episode searches reject provider mismatch, foreign scope and existing files", async () => {
  const { state, adapter } = fixture();
  await assert.rejects(adapter.page(session, request, 2, 0), { status: 403 });
  await assert.rejects(adapter.search(session, request, 101), { status: 409 });
  state.episodes[1].seriesId = 999;
  await assert.rejects(adapter.search(session, request, 102), { status: 403 });
  state.series.tvdbId = 999;
  await assert.rejects(adapter.search(session, request, 102), { status: 409 });
  assert.equal(state.writes, 0);
});

test("episode no-results requires provider, season and episode query coverage", () => {
  const now = Date.now();
  const input = {
    series,
    episode: episodes[1],
    now,
    requestCreatedAt: new Date(now - 60_000).toISOString(),
    commands: [
      {
        id: 1,
        name: "EpisodeSearch",
        body: { episodeIds: [102] },
        status: "completed",
        queued: new Date(now - 30_000).toISOString(),
        started: new Date(now - 25_000).toISOString(),
        ended: new Date(now - 10_000).toISOString(),
      },
    ],
    sources: { ids: [1], unmapped: 0 },
    historyComplete: true,
    history: [
      {
        eventType: "indexerQuery",
        successful: true,
        indexerId: 1,
        date: new Date(now - 20_000).toISOString(),
        data: { tvdbId: "1234", season: "1", episode: "2", queryResults: "0" },
      },
    ],
  };
  assert.equal(episodeSearchEvidence(input).stage, "not_found");
  input.history[0].data.episode = "3";
  assert.equal(episodeSearchEvidence(input).stage, "unknown");
  input.history[0].data.episode = "";
  assert.equal(episodeSearchEvidence(input).stage, "unknown");
  input.history[0].data.episode = "2";
  input.history[0].successful = false;
  assert.equal(episodeSearchEvidence(input).stage, "indexer_error");
});
