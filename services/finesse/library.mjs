import { upstream } from "./http.mjs";

export function matchesProviders(item, expected) {
  const ids = Object.fromEntries(
    Object.entries(item.ProviderIds || {}).map(([key, value]) => [
      key.toLowerCase(),
      String(value),
    ]),
  );
  const known = Object.entries(expected).filter(
    ([, value]) => value != null && String(value) !== "0",
  );
  const present = known.filter(([key]) => ids[key.toLowerCase()] != null);
  return (
    present.length > 0 &&
    present.every(([key, value]) => ids[key.toLowerCase()] === String(value))
  );
}

export function playableSource(item, is4k = false) {
  if (
    !item ||
    !["Movie", "Episode"].includes(item.Type) ||
    ["Virtual", "Offline"].includes(item.LocationType)
  )
    return null;
  return (
    item.MediaSources?.find(
      (source) =>
        source.Id &&
        (!is4k ||
          source.MediaStreams?.some(
            (stream) => stream.Type === "Video" && stream.Width >= 3840,
          )),
    ) || null
  );
}

export class LibraryLookup {
  constructor(base, memo, request = upstream) {
    this.base = base;
    this.memo = memo;
    this.request = request;
  }

  async get(session, path, params = {}) {
    const query = new URLSearchParams({
      ...params,
      UserId: session.jellyfinUser,
    });
    return (
      await this.request(this.base + path + "?" + query, {
        headers: { "X-Emby-Token": session.jellyfinToken },
      })
    ).data;
  }

  async item(session, id, fields = "ProviderIds,MediaSources") {
    try {
      return await this.get(session, "/Items/" + encodeURIComponent(id), {
        Fields: fields,
      });
    } catch (error) {
      if (error.upstreamStatus === 404) return null;
      throw error;
    }
  }

  async title(session, request, catalog) {
    const media = request.media || {};
    const type = request.type === "tv" ? "Series" : "Movie";
    const expected = {
      tmdb: media.tmdbId,
      ...(type === "Series" ? { tvdb: media.tvdbId } : {}),
    };
    const mappedId = request.is4k
      ? media.jellyfinMediaId4k
      : media.jellyfinMediaId;
    if (mappedId) {
      const item = await this.item(session, mappedId);
      if (item)
        return item.Type === type && matchesProviders(item, expected)
          ? item
          : null;
    }
    const names = [
      ...new Set(
        [
          catalog.title || catalog.name,
          catalog.originalTitle || catalog.originalName,
        ].filter(Boolean),
      ),
    ];
    const candidates = new Map();
    for (const name of names) {
      const page = await this.memo(
        `library:find:${session.jellyfinUser}:${type}:${name}`,
        30_000,
        () =>
          this.get(session, "/Items", {
            Recursive: "true",
            IncludeItemTypes: type,
            SearchTerm: name,
            Limit: "40",
            Fields: "ProviderIds",
            EnableImages: "false",
            EnableUserData: "false",
          }),
      );
      for (const item of page.Items || [])
        if (item.Type === type && matchesProviders(item, expected))
          candidates.set(item.Id, item);
      if (candidates.size) break;
    }
    if (candidates.size !== 1) return null;
    const full = await this.item(session, candidates.keys().next().value);
    return full?.Type === type && matchesProviders(full, expected)
      ? full
      : null;
  }

  async season(session, seriesId, season, fresh = false) {
    const read = async () => {
      const items = new Map();
      let start = 0,
        complete = false;
      for (let page = 0; page < 20; page++) {
        const data = await this.get(
          session,
          `/Shows/${encodeURIComponent(seriesId)}/Episodes`,
          {
            Season: String(season),
            StartIndex: String(start),
            Limit: "100",
            IsMissing: "false",
            Fields: "MediaSourceCount,ProviderIds",
            EnableImages: "false",
            EnableUserData: "false",
          },
        );
        const rows = data.Items || [];
        let added = 0;
        for (const item of rows)
          if (!items.has(item.Id)) {
            items.set(item.Id, item);
            added++;
          }
        start += rows.length;
        if (
          Number.isSafeInteger(data.TotalRecordCount)
            ? start >= data.TotalRecordCount
            : rows.length < 100
        ) {
          complete = true;
          break;
        }
        if (!added) break;
      }
      return { items: [...items.values()], complete };
    };
    return fresh
      ? read()
      : this.memo(
          `library:season:${session.jellyfinUser}:${seriesId}:${season}`,
          30_000,
          read,
        );
  }
}
