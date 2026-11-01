import { test } from "node:test";
import assert from "node:assert/strict";
import {
  LibraryLookup,
  matchesProviders,
  playableSource,
} from "../library.mjs";

const session = { jellyfinUser: "viewer", jellyfinToken: "fixture-token" };
const memo = (_, __, work) => work();
const request = { type: "movie", media: { tmdbId: 123 } };
const movie = {
  Id: "movie",
  Type: "Movie",
  ProviderIds: { Tmdb: "123" },
  MediaSources: [{ Id: "source" }],
};

test("provider identity is required and conflicting IDs cannot establish a match", () => {
  assert.equal(matchesProviders(movie, { tmdb: 123 }), true);
  assert.equal(
    matchesProviders({ ProviderIds: { TMDB: "123" } }, { tmdb: 123 }),
    true,
  );
  assert.equal(matchesProviders({ Name: "same title" }, { tmdb: 123 }), false);
  assert.equal(
    matchesProviders(
      { ProviderIds: { Tmdb: "123", Tvdb: "other" } },
      { tmdb: 123, tvdb: 456 },
    ),
    false,
  );
  assert.equal(playableSource({ ...movie, LocationType: "Virtual" }), null);
});

test("fallback search is bounded candidate discovery and verifies the fetched item again", async () => {
  const calls = [];
  const library = new LibraryLookup(
    "http://library.invalid",
    memo,
    async (address, options) => {
      const url = new URL(address);
      calls.push(url);
      assert.equal(url.searchParams.get("UserId"), session.jellyfinUser);
      assert.equal(options.headers["X-Emby-Token"], session.jellyfinToken);
      assert.equal(url.searchParams.has("AnyProviderIdEquals"), false);
      if (url.pathname === "/Items") {
        assert.equal(url.searchParams.get("Limit"), "40");
        assert.equal(url.searchParams.get("SearchTerm"), "Same title");
        return {
          data: { Items: [{ ...movie, ProviderIds: { Tmdb: "999" } }, movie] },
        };
      }
      assert.equal(url.pathname, "/Items/movie");
      return { data: { ...movie, ProviderIds: { Tmdb: "999" } } };
    },
  );
  assert.equal(
    await library.title(session, request, { title: "Same title" }),
    null,
  );
  assert.equal(calls.length, 2);
});

test("wrong mapped items, wrong media types and ambiguous candidates never become ready", async () => {
  let data = { ...movie, ProviderIds: { Tmdb: "999" } };
  const library = new LibraryLookup(
    "http://library.invalid",
    memo,
    async () => ({ data }),
  );
  assert.equal(
    await library.title(
      session,
      { ...request, media: { ...request.media, jellyfinMediaId: "movie" } },
      { title: "Same title" },
    ),
    null,
  );
  data = { Items: [movie, { ...movie, Id: "second-copy" }] };
  assert.equal(
    await library.title(session, request, { title: "Same title" }),
    null,
  );
  data = { ...movie, Type: "Episode" };
  assert.equal(
    await library.title(
      session,
      { ...request, media: { ...request.media, jellyfinMediaId: "movie" } },
      { title: "Same title" },
    ),
    null,
  );
});

test("4K readiness keeps the actual source identity rather than choosing the first HD source", () => {
  const item = {
    ...movie,
    MediaSources: [
      { Id: "hd", MediaStreams: [{ Type: "Video", Width: 1920 }] },
      { Id: "uhd", MediaStreams: [{ Type: "Video", Width: 3840 }] },
    ],
  };
  assert.equal(playableSource(item, true).Id, "uhd");
  assert.equal(
    playableSource({ ...item, MediaSources: [item.MediaSources[0]] }, true),
    null,
  );
});
