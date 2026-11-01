import { ApiError } from "./http.mjs";
import { queueObservation } from "./acquisition.mjs";

const attention = new Set([
  "failed",
  "import_failed",
  "indexer_error",
  "search_error",
  "not_found",
  "stalled",
]);

export class SeriesAcquisition {
  constructor(api, library, memo, searchEvidence) {
    this.api = api;
    this.library = library;
    this.memo = memo;
    this.searchEvidence = searchEvidence;
  }

  scope(request) {
    if (request.type !== "tv" || request.status !== 2 || request.is4k)
      throw new ApiError(
        409,
        "Episode acquisition requires an approved standard-quality series request.",
      );
    const seasons = [
      ...new Set((request.seasons || []).map((s) => s.seasonNumber)),
    ];
    if (
      !seasons.length ||
      !seasons.every((s) => Number.isSafeInteger(s) && s >= 0 && s <= 100)
    )
      throw new ApiError(
        409,
        "The request’s season scope could not be verified.",
      );
    return seasons;
  }

  async managed(request, fresh = false) {
    this.scope(request);
    const id = request.media?.externalServiceId;
    const tvdb = request.media?.tvdbId;
    if (
      !Number.isSafeInteger(id) ||
      id < 1 ||
      !Number.isSafeInteger(tvdb) ||
      tvdb < 1
    )
      throw new ApiError(
        409,
        "The request is not linked to a verified series-manager identity yet.",
      );
    const series = fresh
      ? await this.api(`/series/${id}`)
      : await this.memo(`sonarr:series:${id}`, 10_000, () =>
          this.api(`/series/${id}`),
        );
    if (
      series.id !== id ||
      series.tvdbId !== tvdb ||
      (series.tmdbId > 0 && series.tmdbId !== request.media.tmdbId)
    )
      throw new ApiError(
        409,
        "The series-manager provider identity does not match this request.",
      );
    return series;
  }

  async episodes(series, season, fresh = false) {
    const read = () =>
      this.api(
        `/episode?seriesId=${series.id}&seasonNumber=${season}&includeEpisodeFile=false`,
      );
    const rows = fresh
      ? await read()
      : await this.memo(`sonarr:episodes:${series.id}:${season}`, 15_000, read);
    if (
      !Array.isArray(rows) ||
      rows.some((e) => e.seriesId !== series.id || e.seasonNumber !== season)
    )
      throw new ApiError(
        502,
        "The series manager returned episodes outside the selected season.",
      );
    return rows
      .slice()
      .sort((a, b) => a.episodeNumber - b.episodeNumber || a.id - b.id);
  }

  async queue(series, fresh = false) {
    const read = async () => {
      const entries = [];
      let complete = false;
      for (let page = 1; page <= 10; page++) {
        const result = await this.api(
          `/queue?page=${page}&pageSize=200&seriesIds=${series.id}`,
        );
        const rows = result.records || [];
        if (rows.some((e) => e.seriesId !== series.id))
          throw new ApiError(
            502,
            "The series-manager queue returned an unrelated series.",
          );
        entries.push(...rows);
        if (
          Number.isSafeInteger(result.totalRecords) &&
          entries.length >= result.totalRecords
        ) {
          complete = true;
          break;
        }
        if (!rows.length) break;
      }
      return { entries, complete };
    };
    return fresh ? read() : this.memo(`sonarr:queue:${series.id}`, 3_000, read);
  }

  async observations(session, request, series, season, queue, episodes = null) {
    episodes ||= await this.episodes(series, season);
    let library = { items: [], complete: false },
      libraryId = null,
      libraryUnavailable = false;
    try {
      const title = await this.library.title(session, request, {
        name: series.title,
        originalName: series.originalTitle,
      });
      libraryId = title?.Id || null;
      if (libraryId)
        library = await this.library.season(session, libraryId, season);
      else library.complete = true;
    } catch {
      libraryUnavailable = true;
    }
    const byProvider = new Map();
    for (const item of library.items) {
      if (
        item.Type !== "Episode" ||
        item.SeriesId !== libraryId ||
        ["Virtual", "Offline"].includes(item.LocationType) ||
        !(item.MediaSourceCount > 0)
      )
        continue;
      const id =
        item.ProviderIds?.Tvdb ||
        item.ProviderIds?.tvdb ||
        item.ProviderIds?.TVDB;
      if (!id) continue;
      const previous = byProvider.get(String(id));
      byProvider.set(
        String(id),
        previous && previous.Id !== item.Id
          ? false
          : previous === false
            ? false
            : item,
      );
    }
    const transfers = new Map();
    for (const entry of queue.entries)
      if (entry.downloadId)
        transfers.set(
          entry.downloadId,
          (transfers.get(entry.downloadId) || 0) + 1,
        );
    const items = [];
    for (const episode of episodes) {
      const available = byProvider.get(String(episode.tvdbId));
      const entry = queue.entries.find((q) => q.episodeId === episode.id);
      const result = {
        id: episode.id,
        season: episode.seasonNumber,
        number: episode.episodeNumber,
        title: episode.title || `Episode ${episode.episodeNumber}`,
        stage: "requested",
        percent: null,
        jellyfinItemId: null,
        allowedActions: [],
        sharedTransfer: false,
        evidence: [],
      };
      if (available) {
        result.stage = "ready";
        result.jellyfinItemId = available.Id;
        result.evidence.push(
          "Jellyfin exposes this episode to your profile with the matching episode provider identity and a declared media source. Playback is negotiated on Play.",
        );
      } else if (entry) {
        Object.assign(result, queueObservation(entry));
        result.sharedTransfer = (transfers.get(entry.downloadId) || 0) > 1;
        if (result.sharedTransfer)
          result.evidence.unshift(
            "This episode shares a season-pack transfer. Its percentage describes that shared transfer.",
          );
      } else if (episode.hasFile) {
        result.stage = "scanning";
        result.evidence.push(
          "Sonarr confirms an imported episode file. A matching authorized Jellyfin episode is not yet confirmed.",
        );
      } else if (Date.parse(episode.airDateUtc) > Date.now()) {
        result.stage = "not_released";
        result.evidence.push(
          "The series manager lists a future air date. No download has been confirmed.",
        );
      } else if (!episode.monitored) {
        result.stage = "not_monitored";
        result.evidence.push(
          "This episode is not monitored under the library’s current policy.",
        );
      } else if (
        !queue.complete ||
        queue.entries.some((q) => q.episodeId == null)
      ) {
        result.stage = "unknown";
        result.evidence.push(
          "The transfer queue could not be fully attributed to individual episodes.",
        );
      } else {
        const search = await this.searchEvidence(request, series, episode);
        result.stage = search.stage;
        result.evidence.push(...search.evidence);
        if (!["searching", "search_queued"].includes(result.stage))
          result.allowedActions = ["search"];
      }
      if (libraryUnavailable || (!library.complete && !available))
        result.evidence.push(
          "Jellyfin episode observations are unavailable or incomplete. Missing observations do not establish that the episode is absent.",
        );
      items.push(result);
    }
    return { items, libraryComplete: library.complete && !libraryUnavailable };
  }

  async summary(session, request) {
    const scope = this.scope(request);
    const series = await this.managed(request);
    const queue = await this.queue(series);
    const items = [];
    let complete = true;
    for (const season of scope) {
      const observed = await this.observations(
        session,
        request,
        series,
        season,
        queue,
      );
      items.push(...observed.items);
      const declared = series.seasons?.find((s) => s.seasonNumber === season)
        ?.statistics?.totalEpisodeCount;
      complete &&=
        observed.libraryComplete &&
        observed.items.length > 0 &&
        (declared == null || declared === observed.items.length);
    }
    const ready = items.filter((e) => e.stage === "ready").length;
    const issues = items.filter((e) => attention.has(e.stage)).length;
    let stage = "unknown";
    if (complete && items.length && ready === items.length) stage = "ready";
    else if (ready) stage = "partial";
    else if (issues) stage = "episode_attention";
    else if (items.some((e) => e.stage === "downloading"))
      stage = "downloading";
    else if (items.length && items.every((e) => e.stage === "not_released"))
      stage = "not_released";
    else if (items.some((e) => ["scanning", "importing"].includes(e.stage)))
      stage = "scanning";
    else if (
      items.some((e) => e.stage === "searching" || e.stage === "search_queued")
    )
      stage = "searching";
    return {
      stage,
      allowedActions: ["episodes"],
      episodeSummary: {
        total: items.length,
        ready,
        needsAttention: issues,
        observationsComplete: complete,
      },
      evidence: [
        `${ready} of ${items.length} known requested episodes are confirmed available to your profile.${complete ? "" : " Episode observations are incomplete; the whole request is not marked ready."}`,
      ],
    };
  }

  async page(session, request, season, start) {
    const scope = this.scope(request);
    if (!scope.includes(season))
      throw new ApiError(403, "That season is outside this request.");
    if (!Number.isSafeInteger(start) || start < 0)
      throw new ApiError(400, "Choose a valid episode page.");
    const series = await this.managed(request);
    const queue = await this.queue(series);
    const episodes = await this.episodes(series, season);
    const observed = await this.observations(
      session,
      request,
      series,
      season,
      queue,
      episodes.slice(start, start + 40),
    );
    return {
      requestId: request.id,
      season,
      start,
      total: episodes.length,
      items: observed.items,
      stale: false,
      updatedAt: new Date().toISOString(),
    };
  }

  async search(session, request, episodeId) {
    const scope = this.scope(request);
    const series = await this.managed(request, true);
    const episode = await this.api(`/episode/${episodeId}`);
    if (
      episode.id !== episodeId ||
      episode.seriesId !== series.id ||
      !scope.includes(episode.seasonNumber)
    )
      throw new ApiError(403, "That episode is outside this request.");
    if (
      episode.hasFile ||
      !episode.monitored ||
      Date.parse(episode.airDateUtc) > Date.now()
    )
      throw new ApiError(
        409,
        "This episode is imported, unmonitored or not yet released. A new search is not appropriate.",
      );
    const title = await this.library.title(session, request, {
      name: series.title,
    });
    if (title) {
      const library = await this.library.season(
        session,
        title.Id,
        episode.seasonNumber,
        true,
      );
      if (
        library.items.some(
          (item) =>
            item.Type === "Episode" &&
            item.SeriesId === title.Id &&
            String(
              item.ProviderIds?.Tvdb ||
                item.ProviderIds?.tvdb ||
                item.ProviderIds?.TVDB,
            ) === String(episode.tvdbId) &&
            item.MediaSourceCount > 0 &&
            !["Virtual", "Offline"].includes(item.LocationType),
        )
      )
        throw new ApiError(
          409,
          "This episode is already available in your library. Play the existing copy instead.",
        );
    }
    const queue = await this.queue(series, true);
    if (
      !queue.complete ||
      queue.entries.some(
        (q) => q.episodeId === episodeId || q.episodeId == null,
      )
    )
      throw new ApiError(
        409,
        "A transfer is already tracked or the queue could not be verified. Wait for its next observation.",
      );
    return this.memo(
      `episode-search:${session.userId}:${request.id}:${episodeId}`,
      30_000,
      async () => {
        const active = (await this.api("/command")).find(
          (c) =>
            ["queued", "started"].includes(c.status) &&
            ((c.name === "EpisodeSearch" &&
              c.body?.episodeIds?.includes(episodeId)) ||
              (c.name === "SeasonSearch" &&
                c.body?.seriesId === series.id &&
                c.body?.seasonNumber === episode.seasonNumber) ||
              (c.name === "SeriesSearch" && c.body?.seriesId === series.id)),
        );
        const command =
          active ||
          (await this.api("/command", {
            method: "POST",
            body: { name: "EpisodeSearch", episodeIds: [episodeId] },
          }));
        return { commandId: command.id, status: command.status };
      },
    );
  }
}
