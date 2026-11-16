const time = (value) => Date.parse(value);
const imdb = (value) =>
  String(value || "")
    .toLowerCase()
    .replace(/^tt/, "");

export function mappedIndexers(indexers, prowlarrUrl) {
  const base = new URL(prowlarrUrl);
  const ids = new Set();
  let unmapped = 0;
  for (const indexer of indexers) {
    if (!indexer.enableAutomaticSearch || !indexer.supportsSearch) continue;
    const fields = Object.fromEntries(
      (indexer.fields || []).map((f) => [f.name, f.value]),
    );
    try {
      const url = new URL(fields.baseUrl);
      const prefix = base.pathname.replace(/\/$/, "");
      if (!url.pathname.startsWith(prefix + "/")) {
        unmapped++;
        continue;
      }
      const relative = url.pathname.slice(prefix.length);
      const match = relative.match(/^\/(\d+)\/?$/);
      if (
        indexer.implementation !== "Torznab" ||
        url.origin !== base.origin ||
        !match ||
        Number(match[1]) < 1
      ) {
        unmapped++;
      } else ids.add(Number(match[1]));
    } catch {
      unmapped++;
    }
  }
  return { ids: [...ids], unmapped };
}

function deriveSearch({
  commands,
  history,
  sources,
  matchesCommand,
  matchesQuery,
  requestCreatedAt,
  historyComplete = false,
  now = Date.now(),
}) {
  const created = time(requestCreatedAt);
  const candidates = commands.filter(
    (c) =>
      matchesCommand(c) &&
      Number.isFinite(created) &&
      time(c.queued || c.started) >= created - 2000,
  );
  candidates.sort(
    (a, b) => time(b.queued || b.started) - time(a.queued || a.started),
  );
  const command = candidates[0];
  if (!command)
    return {
      stage: "requested",
      evidence: [
        "No correlated search command has been observed for this request.",
      ],
      complete: false,
    };
  if (["queued", "started"].includes(command.status))
    return {
      stage: command.status === "queued" ? "search_queued" : "searching",
      commandId: command.id,
      evidence: [
        command.status === "queued"
          ? "The library manager accepted the search and is waiting to run it."
          : "The library manager is searching for this title.",
      ],
      complete: false,
    };
  const start = time(command.started),
    end = time(command.ended);
  if (command.status !== "completed" || command.result === "unsuccessful")
    return {
      stage: "search_error",
      evidence: [
        "The library manager did not complete this search successfully.",
      ],
      complete: false,
    };
  if (
    !Number.isFinite(start) ||
    !Number.isFinite(end) ||
    end < start ||
    now - end > 5 * 60_000 ||
    end > now + 2000
  )
    return {
      stage: "unknown",
      evidence: [
        "The last search observation is stale or its timing could not be verified.",
      ],
      complete: false,
    };
  if (
    candidates
      .slice(1)
      .some(
        (c) => time(c.started) <= end + 2000 && time(c.ended) >= start - 2000,
      )
  )
    return {
      stage: "unknown",
      evidence: [
        "Overlapping searches prevent reliable attribution of source results.",
      ],
      complete: false,
    };
  const rows = history.filter((row) => {
    const at = time(row.date),
      data = row.data || {};
    return (
      (row.eventType === 2 || row.eventType === "indexerQuery") &&
      at >= start - 2000 &&
      at <= end + 2000 &&
      matchesQuery(data) &&
      sources.ids.includes(row.indexerId)
    );
  });
  const failed = rows.filter((r) => r.successful !== true);
  if (failed.length)
    return {
      stage: "indexer_error",
      evidence: [
        `${new Set(failed.map((r) => r.indexerId)).size} source(s) reported a failed query during this search. Release availability is not confirmed.`,
      ],
      complete: false,
    };
  const covered = new Set(rows.map((r) => r.indexerId));
  const knownCounts = rows.every((r) =>
    /^\d+$/.test(String(r.data?.queryResults ?? "")),
  );
  const complete =
    historyComplete &&
    sources.ids.length > 0 &&
    sources.unmapped === 0 &&
    covered.size === sources.ids.length &&
    knownCounts;
  if (!complete)
    return {
      stage: "unknown",
      evidence: [
        `Search completed. Successful query evidence covers ${covered.size} of ${sources.ids.length} mapped source(s)${sources.unmapped ? `; ${sources.unmapped} additional source(s) cannot be correlated` : ""}. Missing evidence is not a no-results result.`,
      ],
      complete: false,
      needsHistory: true,
      windowStart: command.started,
    };
  const hits = rows.reduce((n, r) => n + Number(r.data.queryResults), 0);
  return {
    stage: hits === 0 ? "not_found" : "selecting",
    complete: true,
    observedAt: command.ended,
    evidence: [
      hits === 0
        ? `The search completed and all ${covered.size} configured source(s) successfully returned zero hits.`
        : `The search completed with reported hits from your sources. Download selection is handled by the library manager.`,
    ],
  };
}

export function searchEvidence({ movie, ...input }) {
  return deriveSearch({
    ...input,
    matchesCommand: (c) =>
      c.name === "MoviesSearch" && c.body?.movieIds?.includes(movie.id),
    matchesQuery: (data) =>
      (data.tmdbId != null && String(data.tmdbId) === String(movie.tmdbId)) ||
      Boolean(
        movie.imdbId && data.imdbId && imdb(data.imdbId) === imdb(movie.imdbId),
      ),
  });
}

export function episodeSearchEvidence({ series, episode, ...input }) {
  return deriveSearch({
    ...input,
    matchesCommand: (c) =>
      (c.name === "EpisodeSearch" &&
        c.body?.episodeIds?.includes(episode.id)) ||
      (c.name === "SeasonSearch" &&
        c.body?.seriesId === series.id &&
        c.body?.seasonNumber === episode.seasonNumber) ||
      (c.name === "SeriesSearch" && c.body?.seriesId === series.id),
    matchesQuery: (data) =>
      ((data.tvdbId != null && String(data.tvdbId) === String(series.tvdbId)) ||
        Boolean(
          series.imdbId &&
            data.imdbId &&
            imdb(data.imdbId) === imdb(series.imdbId),
        )) &&
      /^\d+$/.test(String(data.season ?? "")) &&
      Number(data.season) === episode.seasonNumber &&
      /^\d+$/.test(String(data.episode ?? "")) &&
      Number(data.episode) === episode.episodeNumber,
  });
}

export function safeEvidence(value) {
  return String(value)
    .replace(/(?:https?:\/\/|\/)[^\s]+/g, "[path redacted]")
    .replace(
      /\b(api[_-]?key|token|password|secret)\s*[:=]\s*\S+/gi,
      "$1=[redacted]",
    )
    .slice(0, 500);
}

export function queueObservation(entry) {
  const state = String(entry.trackedDownloadState || "").toLowerCase();
  const status = String(entry.status || "").toLowerCase();
  const left = entry.sizeleft ?? entry.sizeLeft;
  const remaining = left == null ? NaN : Number(left);
  const total = Number(entry.size);
  const percent =
    total > 0 && Number.isFinite(remaining)
      ? Math.max(0, Math.min(100, 100 * (1 - remaining / total)))
      : null;
  let stage;
  if (["importblocked", "importfailed"].includes(state))
    stage = "import_failed";
  else if (
    entry.errorMessage ||
    ["failed", "failedpending"].includes(state) ||
    status === "failed" ||
    String(entry.trackedDownloadStatus).toLowerCase() === "error"
  )
    stage = "failed";
  else if (state === "imported") stage = "scanning";
  else if (["importpending", "importing"].includes(state)) stage = "importing";
  else if (status === "paused") stage = "paused";
  else if (status === "completed") stage = "importing";
  else if (state === "ignored") stage = "unknown";
  else stage = "downloading";
  const evidence = (entry.statusMessages || [])
    .flatMap((m) => m.messages || [])
    .map(safeEvidence);
  if (entry.errorMessage) evidence.unshift(safeEvidence(entry.errorMessage));
  if (!evidence.length) {
    const explanation = {
      importing:
        "The transfer is complete; library import is not yet confirmed.",
      scanning:
        "The library manager reports an imported file. Jellyfin availability is not yet confirmed.",
      paused: "The library manager reports a paused transfer.",
      failed:
        "The library manager reports a download issue without a specific cause.",
      unknown:
        "The library manager is no longer tracking this transfer's progress.",
    };
    evidence.push(
      explanation[stage] ||
        "The library manager is tracking a download for this title.",
    );
  }
  return { stage, percent, evidence };
}
