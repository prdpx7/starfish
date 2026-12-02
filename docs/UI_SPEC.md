# Starfish UI specification

Current setup direction (2026-11-10): direct existing-server connections, no Starfish backend proxy. A native mobile companion should enable secure QR TV setup; this pairing UI is still planned, not shipped. Current new sign-in is direct Jellyfin plus optional Seerr. See [connection architecture](CLIENT_ARCHITECTURE.md).

Canonical visual and component requirements. Screen IDs are `Sxx`; component IDs are `Cxx`. Behavior references use `Fxx` in [flows and states](FLOWS_AND_STATES.md). These IDs let any agent describe precisely what it changes.

## 1. Overall composition

Starfish should feel like a polished streaming app. Use a dark cinema canvas, immersive photographic artwork, clear title typography, quiet metadata and confident white primary actions. Vivid cinema yellow is the brand and watch-progress accent, inspired by IMDb's confident use of yellow rather than its logo or layout. Transfer progress is neutral: a full meter is not playback readiness. Green means confirmed readiness/success; amber means an issue or a wait requiring attention, always paired with explicit status text. A normal viewing screen should remain calm even when one request has failed.

The hierarchy on Home is: navigation → featured title and viewing action → Continue watching → compact request update when relevant → discovery rows → saved/ready content. On Requests it is: page purpose → status summary/filter → title card → current status → next action. In a request journey it is: title → plain-language status and recovery → service checkpoints → evidence/history → secondary controls.

Do not introduce decorative charts, glass panels everywhere, excessive gradients, generic dashboard tiles or a different accent palette per screen. Use gradients where they help text remain readable over imagery. Do not stretch photographs. Crop with a deliberate focal point and support artwork fallback.

## 2. Design tokens

These are target values, not a claim that the current CSS is fully tokenized. New/refactored components should reference tokens rather than repeat near-identical literal values.

| Token | Target | Use |
|---|---|---|
| `color.canvas` | `#0B0B0D` | Near-black page background and artwork fade |
| `color.surface` | `#1C1C1F` | Grouped rows, request rows and secondary containers |
| `color.surfaceRaised` | `#2A2A2E` | Avatars, artwork placeholders, selected surfaces |
| `color.glass` | white at 16% (selected 24%) | Unfocused TV controls and panels over artwork |
| `color.text` | `#F5F5F7` | Titles and primary text |
| `color.textSecondary` | `#A1A1A6` | Supporting prose and metadata (7.4:1 on canvas) |
| `color.textMuted` | `#98989D` | Nonessential metadata on opaque dark surfaces (4.6:1 on raised surfaces) |
| `color.brand` | `#FF8A50` (logo gradient `#FFC24B` → `#FF8A50` → `#FF5E62`) | Starfish mark and restrained accents; the wordmark text stays white |
| `color.progress` | `#FF8A50` | Watch progress and custom seek bars, with readable labels |
| `color.transferProgress` | `#F5F5F7` | Neutral transfer meter; status text determines readiness |
| `color.primaryFill` | `#F5F5F7` | Primary buttons |
| `color.primaryText` | `#111113` | Primary button text and text on focused controls |
| `color.success` | `#9BE2B5` | Confirmed checkpoints/ready state |
| `color.warning` | `#E6B67C` | Attention state and recovery explanation |
| `color.error` | `#F2A3A3` | Blocking failure; pair with icon/text |
| `color.border` | white at 10–15% | Quiet dividers; stronger for controls |
| `color.focus` | `#FFFFFF` | TV: focused control fills white with dark text. Browser/phone: keyboard focus outline |
| `space` | 4, 8, 12, 16, 20, 24, 32, 40, 48, 64 | Spacing scale |
| `radius.control` | 4–6px on browser/phone; pill shape for TV browsing actions | TV secondary actions remain unboxed until focused; player icon controls use circles, not rectangular tiles |
| `radius.card` | 12px on TV (6–8px browser/phone) | Posters, rows and request cards |
| `radius.dialog` | 18px TV panels (10–12px browser/phone) | Panel and dialog corners |
| `motion.feedback` | 120–180ms | Hover/pressed/focus feedback |
| `motion.transition` | 180–250ms | Sheet/overlay and simple state transitions |

Maintain at least 4.5:1 contrast for normal text, 3:1 for large text and important control boundaries. Validate final composited contrast over imagery; a hex token alone does not guarantee it. Disabled controls must remain identifiable. Do not communicate status using color alone.

### Typography

Use a readable sans serif and the platform's accessible system font when a bundled brand font is unavailable. Avoid network font dependencies in the mock. Native apps respect dynamic type/font scaling.

| Role | Phone | Desktop/tablet | TV at nominal 1080p |
|---|---|---|---|
| Featured title | 48–76px, artwork-dependent | 72–112px | 80–120px |
| Page title | 28–32px | 36–40px | 40–48px |
| Row heading | 18–20px | 20–24px | 26–30px |
| Body | 14–16px | 14–16px | 22–26px |
| Supporting metadata | 12–13px | 12–13px | 18–20px |
| Button label | 14–16px | 14–16px | 22–24px |

Use medium/semibold weight for hierarchy; do not make every label bold. Artwork wordmarks may have their own style. Keep normal body lines roughly 45–75 characters long. The preview currently has some 9–11px diagnostic text; that is an implementation gap, not a standard to copy into native clients.

### Motion

No autoplaying trailers by default. Poster emphasis may scale artwork approximately 1.03 inside its crop; it must not move adjacent cards or obscure controls. No perpetual shimmer for an unknown-duration task. Use determinate progress only with actual data. Respect reduced motion by removing nonessential transforms, animations and smooth scrolling. Keep state text readable during transitions.

## 3. Device-specific layout rules

### Phone

- Design and check at 320, 390 and 430 logical pixels wide. Use 16–20px outer padding and safe-area insets.
- Bottom navigation holds Home, Discover, My List and Requests. Settings/profile is a separate header action.
- Navigation remains reachable without covering the final item or player controls. Add bottom content padding for the navigation plus safe area.
- Hero uses a portrait-aware crop and lower text scrim. Title and actions fit without horizontal page scrolling. At least the next row heading should be visible or naturally reached with a short scroll.
- Browsing rows reveal part of the next card so horizontal interaction is discoverable. Full-page horizontal overflow is a bug; row scrolling is intentional.
- Touch targets are at least 44×44 logical pixels, preferably 48×48 on Android. Visible icons may be smaller inside that hit area.
- Details/journeys use a full-height screen or spacious sheet with one clear scrolling region. Keep the current status and recovery action near the top.

### Tablet and desktop preview

- Use about 5% page gutters; keep prose/details bounded rather than stretching them across the screen.
- Featured artwork may occupy roughly 65–80% of viewport height, bounded so the first content row remains discoverable. Do not use an enormous fixed hero that hides all browsing on a short display.
- Landscape cards are 16:9; portrait editorial rows are approximately 2:3 to 3:4. A row should usually expose 4–6 landscape cards depending on available width.
- Title/detail and request dialogs max out around 840–960px wide; 90dvh maximum with controlled inner scrolling. Large displays do not justify excessively long text lines.
- Hover can enhance artwork, but every action remains available with keyboard and touch.

### Android TV

- Build a dedicated 10-foot interaction model, not a resized phone screen. Validate at 1280×720 and 1920×1080 with an actual remote when native code exists.
- Maintain approximately 5% safe margins for essential UI, including focus outlines. Allow artwork to bleed behind those margins.
- Use large text, fewer visible cards per row and predictable D-pad navigation. Focus must be visible before the viewer presses any direction.
- Android TV focus follows tvOS: the focused control turns solid white with dark text, lifts (cards 1.08, buttons 1.06, rows 1.02) and casts a soft shadow. No outlines. Unfocused controls are translucent glass so artwork shows through. Rows bleed past the page gutter so a lifted first card is never clipped, and focusing a card also reveals its caption. Browser/phone keep a white 3–4px outline. Do not highlight a whole header, scroll container or navigation slot.
- Left/right moves across a row; up/down moves to the nearest sensible item in adjacent rows. Restore the last focused item in a visited row. Do not jump diagonally to unrelated controls just because their center is slightly closer.
- OK/Enter activates. Back/Escape dismisses the topmost overlay, then goes to the prior screen, then Home. Native system exit behavior follows platform conventions.
- Summary/disclosure controls, language menus and episode selectors must all be focusable. A touch-only bottom sheet is not acceptable on TV.
- Show phone-assisted pairing for setup. Do not require typing service API keys with a TV remote.

## 4. Component contracts

| ID / component | Appearance and information | Interaction and states |
|---|---|---|
| C01 App shell | Cinema canvas; shared navigation; content safe areas | Holds current profile, screen context and Back stack; never resets unrelated state on an update |
| C02 Wordmark | Red Starfish wordmark; no Netflix logo | Returns to Home; accessible name “Starfish home” |
| C03 Primary navigation | Home, Discover, My List, Requests; active item visually distinct | Touch/keyboard/remote operable; active state exposed semantically; no unread badge without evidence |
| C04 Profile/settings action | Small avatar with clear focus/hit area | Opens S08; production identifies current authorized profile |
| C05 Search action | Standard magnifying-glass icon | Opens/focuses S02 search; does not discard a previous query unnecessarily |
| C06 Preview indicator | Small, readable “Preview” or “Sample library” label | Required whenever fixtures/simulated controls are active; production does not show developer controls |
| C07 Featured hero | Full-bleed crop, dark scrim, title, concise synopsis, truthful metadata | Primary Play/Resume if ready, Request if missing, View journey if requested; secondary More info; no fabricated ranking |
| C08 Primary button | White fill/dark label; one dominant action in a local decision area | Default, hover, focus, pressed, busy, disabled; prevent duplicate submission; busy label describes action |
| C09 Secondary/text/icon button | Quiet gray fill or text; icon has accessible name | Same input support as primary; preserve hit area; show reason if disabled matters |
| C10 Artwork card | Role-specific aspect ratio: portrait library posters, landscape episode/continue thumbnails; clear title, optional availability chip | Opens S04; image load/failure fallback; focus not hover-dependent; badges do not cover title |
| C11 Continue card | Landscape artwork, episode identity, actual watch progress, remaining duration | Resume specific item; no fake progress; completed items leave this row according to documented completion policy |
| C12 Content row | Section heading, consistent card sizing, optional previous/next controls | Swipe/wheel/buttons/remote; preserve offset and focus; no empty unlabeled row |
| C13 Metadata strip | Year, runtime, content rating, real quality/track indicators | Omit unknown facts; never infer 4K/HDR/CC from request quality alone |
| C14 Availability chip | Small label: In your library, Request, On its way, Needs attention | Readable at target distance; status accompanied by text; card semantics reflect same status |
| C15 Search field | Full-width, concise prompt, clear action | Query, loading, results, empty, error; preserve typing focus; cancellation/debounce prevents stale results replacing newer ones |
| C16 Filter chips | All, Movies, Series, Ready to watch on discovery; appropriate request filters | One active filter per group, labeled state, clear selected fill; filtering never mutates requests |
| C17 Results grid | Stable artwork grid with title/metadata | Adapts column count; retains query/filter on detail return; pagination or incremental loading does not duplicate items |
| C18 Empty state | Brief explanation and one relevant action | Distinguish no search matches, empty bookmarks and empty requests; no fake suggested results presented as actual matches |
| C19 Loading/skeleton | Geometry matching eventual content; restrained motion | Used only while loading; announce busy state once; timeout/error replaces indefinite loading |
| C20 Error/offline banner | Compact, contextual message, stale timestamp if applicable | Retry reconnects relevant data; keep usable cached content; never cover player controls |
| C21 Detail sheet/screen | Backdrop, title, synopsis, metadata, primary action, My List, episodes/tracks where applicable | Modal focus management on web; return to exact origin; supports available/missing/requested/partial/unavailable states |
| C22 My List toggle | Add / In My List with check state | Idempotent per user; optimistic update with rollback on failure; never triggers acquisition |
| C23 Season selector | Clearly named season, availability counts | Changing season changes episode list; does not request anything by itself |
| C24 Episode row | Episode number/name, duration, synopsis/thumbnail, availability, progress | Play/Resume available episodes; request missing scope with confirmation of selection; preserve per-episode resume |
| C25 Request chooser | Movie or explicit selected season/episodes; quality policy summary if relevant | Confirm request once; show approval requirements; cancel closes without side effects |
| C26 Home request strip | Compact count/status and “View requests” | Appears only for relevant active/issues; opens S05; does not replace Continue watching |
| C27 Request summary | Counts of In progress, Needs attention, Ready | Counts reflect same dataset/filter scope; zero state is calm; do not double-count a request |
| C28 Request card | Poster, title/scope, current status, explanation, actual progress, actions | View journey; Play only when ready; recovery chosen by cause; retain progress through pauses/errors |
| C29 Progress meter | Thin red bar plus textual bytes/percent; optional speed and ETA | Determinate only when total known; 100% means transfer complete, not playable; unknown ETA is omitted |
| C30 Journey status block | Prominent status, short explanation and next useful action | Must be above the fold/near top; not buried after six diagnostic steps |
| C31 Service timeline | Seerr → library manager → search/selection → qBittorrent → import → Jellyfin | Show confirmed/current/blocked/waiting/unknown with labels and icons; movies use Radarr, series Sonarr; see F06 |
| C32 Evidence disclosure | “What happened”; sanitized facts, source, observed time | Open/close by every input method; no API keys, auth cookies, tracker credentials or unrestricted raw logs |
| C33 History disclosure | Chronological meaningful events with timestamps | Preserve prior failures/retries; avoid noisy polling events; include timezone context when ambiguous |
| C34 Recovery action | Cause-specific label: Search again, Resume, Retry import, Check again | Authorization, busy/acknowledged/error states; submit command then wait for observation; never auto-declare recovery |
| C35 Preview scenario controls | Disclosed “Try a different outcome”, visibly sample-only | Deterministic fixture transitions; never call real services; absent/disabled in production mode |
| C36 Player surface | Media fills viewport with restrained overlay controls | Loading, playing, paused, seeking, buffering, track change, ended, error; simulation clearly labeled until real playback exists |
| C37 Transport/seek controls | Thin bottom strip only: title, seek rail, Play/Pause, elapsed · remaining, and capsules for Audio (current language), Subtitles (current choice) and More | Reveal press never activates a control. Initial focus on the seek rail: Left/Right seek 10 seconds, OK pauses or resumes. Media keys also work. Audio, Subtitles, Chapters and Playback info open a small corner panel over live video: no scrim, no dimming, no pause, no OK/Cancel. A choice applies at once and closes the panel; Back closes it and returns focus to its opener. Disabled seeking explains why. |
| C38 Track picker | Available audio/subtitle tracks, language, forced/SDH labels where known | Distinguish preference from actual track; include subtitle Off; unavailable language explains fallback. Native external text comes from Jellyfin's selected source and delivery URL, not a separate subtitle service; advanced forced-track presentation/global preference editing remain outstanding. |
| C39 Next-episode prompt | Next episode title/countdown with Play/Cancel | Only for authorized available next episode; honor autoplay; missing next episode opens request path |
| C40 Settings row | Label, brief consequence, current value/control | Persist per user; accessible switch/select; report save failure without losing the previous value |
| C41 Toast/status announcement | Short nonblocking outcome near safe edge | Auto-dismiss, accessible live region, no focus theft; critical failures remain on screen; do not use toast as sole error explanation |
| C42 Modal/disclosure foundation | Clear close/back, bounded scroll, correct labels | Focus enters, remains inside modal, returns to opener; background inert; summary controls included in TV navigation |
| C43 Owner connection/status card | Service name, connected/unavailable/version/freshness, test action | Mask credentials; scoped diagnostics; per-service failure does not imply all library playback is unavailable |
| C44 Pairing screen | Short code/QR, expiration and readable phone instructions | Pending, confirmed, expired, rejected, retry; tokens revoked after use; no admin credentials shown on TV |
| C45 Notification/inbox item | Title, meaningful event, clear timestamp | Opens specific detail/request; respects profile access; deduplicate events; in-app alternative when push denied |
| C46 Artwork fallback | Stable dark tonal block with title and optional monogram | Same dimensions as image; no layout jump, broken-image icon or invented poster |

Native implementations may split these into smaller code units, but must preserve the visible contracts. Components are not considered done just because they render in their default state.

## 5. Screen specifications

### S01 Home

Use C01–C14, C26 and C41. Header overlays hero artwork on large screens; mobile has bottom navigation. Default order: featured title; Continue watching if nonempty; request strip if relevant; curated/discovery rows; My List if nonempty; Ready to play. Rows can vary with real library data but user continuity must remain easy to find.

Artwork selection is role-specific: backdrops prefer genuine own/inherited landscape assets; episode thumbnails prefer the episode scene before parent/series thumbs; posters preserve portrait composition; title logos are optional and fall back to readable typography. Fit a mismatched portrait fallback instead of enlarging it into a panorama. Keep failed artwork calm and never invent a remote image URL without metadata.

Hero has one short description, enough metadata to make a choice and at most two prominent actions. Do not place setup cards or technical service status in the hero. If recommendations fail, show available library rows rather than an entirely broken home. If the library is confirmed empty, show discovery and a clear explanation, not fake playable media. An empty failed fetch is **unavailable**, not proof of an empty library. Preserve saved rows with their original checked time and a contextual Retry when refresh fails.

### S02 Discover/search

Use C15–C20 with C10/C14. One search spans authorized local items and requestable catalog metadata. Deduplicate by provider/media identity, not title text. Show availability at card level. Filters are predictable and do not clear the query. Minimum states: initial discovery, typing, loading, results, no matches, source-partial failure, offline cached results. A catalog outage must not hide local library search.

### S03 My List

Use the same card language as Discover. Show available and missing saved titles together with their real status. Adding/removing does not alter the acquisition queue. Empty state points to Discover. Changing users changes the list. Return from a title restores scroll. Sort policy must be defined and stable; default is recently saved first unless product requirements change.

### S04 Title detail

Use C21–C25. Top area: artwork, title and true metadata, with primary Play/Resume and My List visible before a long synopsis. On TV, compose actions with the title rather than below a fixed-height standalone image; episode identity is a separate readable line. Wrap secondary actions at large text sizes instead of clipping. For a series, season selector and episode list follow. For a requested title, embed a short current request status and View journey. For a partially available series, ready episodes remain playable while missing episodes have their own state.

Action priority: authorized playable/resumable item → Play/Resume; otherwise existing request → View journey; otherwise request allowed → Request movie/Select seasons; otherwise clear policy/availability explanation. A missing preferred subtitle does not automatically make video unplayable; explain the preference and offer allowed alternatives.

### S05 Requests

Use C27–C29 with filters All, In progress, Needs attention, Ready. Each card names the movie or selected series scope. Status copy is specific. Progress belongs to transfer; separate importing/scanning text follows. One visible action opens the journey, plus a contextual recovery if useful. Completed requests offer Play. No-results, source outages and import errors must look distinct in text even if they share amber styling.

Requests cannot be a permanently expanding log of every background poll. Group logical acquisition work; show per-episode drilldown for series. Production history/retention policy is a backend decision to document before shipping.

### S06 Request journey

Use C30–C35. Header identifies title, movie/season scope and live/sample context. Put current status and recovery immediately under the header. Then show the six logical checkpoints, followed by evidence and event history. Ordinary users can read this without knowing service names; services are secondary labels for those investigating.

Never mark a step complete without evidence. When evidence is stale, preserve last-known facts with their age rather than drawing a confident green pipeline. Error text must distinguish symptoms from confirmed causes. “No connected seeds observed” is evidence; “this torrent is dead forever” is an unsupported inference.

### S07 Player

Use C36–C39. The picture is never covered or dimmed by Starfish's own controls (user decision, 2026-12-02): menus are small corner panels and the only shading is a light gradient behind the bottom strip. Content dominates; controls are readable and disappear only during active playback when appropriate. Pause/buffering/error keeps relevant controls visible. Back first dismisses a track/settings overlay, then exits playback and saves final position. Respect OS interruptions, orientation, screen lock, audio focus and TV media buttons. Show a recoverable playback error with Retry/Back when negotiation or decoding fails; do not loop restarts indefinitely.

Player and completion headings identify the actual episode, not only its series: include known series name, season/episode (including combined episode range) and episode name without inventing missing metadata or repeating names. Native clients consume common `MediaItem.playbackTitle`; ordinary browse `title` stays series-level. TV player/Finished headings allow two lines rather than hiding the episode name behind a forced single-line ellipsis. Compact-height TV layouts reduce vertical padding/row gaps, not type size, so identity and next-episode controls remain inside the safe area. TV controls show playback state and current audio/subtitle summaries; real playback method and full notices are available in Playback details. Android TV Details offers a separate Measurements action, never a persistent dashboard: a bounded current-session snapshot with explicit unknowns and metric limitations, scrollable using D-pad inside the corner panel, closed with Back. Opening/closing measurements preserves paused intent and position; closing restores the opener. No performance or hardware/HDR certification may be inferred from a decoder name. Keep the decoded paused frame visible behind restrained edge scrims; do not substitute title artwork. TV transport uses small capsule controls that fill white on focus; the current audio and subtitle choice is the capsule label. Time readouts occupy opposite ends of the timeline, while track summaries stay with the heading. Focused seeking thickens the rail and enlarges/highlights its thumb rather than drawing a rectangular box around it. TV primary browse/detail actions are pills; secondary actions are unboxed until focused, with matching label metrics. Panel row text aligns with its panel heading. Unpositioned captions move above visible controls and return to the video edge when controls hide, preserving OS caption styling where enabled. Chapters appear under More only when valid server metadata and a seekable known duration exist; chapter seeks preserve paused intent and dismiss back to the opener. Missing chapters leave Details directly available, not an empty menu. Active playback may hide controls after five seconds without input; paused, buffering, focused seeking and open panels keep them available. Up reaches the seek bar; Down returns to transport. Panel Back restores its opener, then Back hides transport, then exits playback. Native Media3 owns local seeking/play/pause; Jellyfin negotiation and Start/Progress/Stop APIs carry the resulting actual state. Do not confuse remote-control APIs for other Jellyfin sessions with seeking this local player.

Mock player must say “Playback preview · no video connected.” Real player must not show fake animation as actual video or report progress while paused/buffering. Plan native controls and codec support before implementing styling around a real player.

### S08 Profile and preferences

Use C40/C04. Personal options: subtitle preference, audio preference, autoplay, notification preference and authorized profile selection. Explain fallback behavior. Owner-only connection tools lead to S09. TV preview and Reset demo belong only to the mock. Reset demo affects fixture state; it never resets the actual Pi or deletes media.

### S09 Owner setup and diagnostics — planned

Use C43. One guided connection sequence, then health checks inside Starfish. Validate server reachability, authentication, version support, user mapping, request permissions and storage/path compatibility. Show which service failed and its consequence. No blanket “connected” label when only one endpoint responded. User-supplied service credentials stay encrypted and profile-scoped in platform secure storage, never plaintext SQLite or diagnostics; no credentials are embedded in the APK. Read-only diagnostics precede service mutations. Current alpha connection forms do not satisfy the planned phone-assisted pairing requirement.

#### Protected-connection recovery — F01 / C08, C20, C42

A protected-storage failure replaces the credential form with a bounded explanation, a primary **Retry saved connection** and secondary **Remove saved connection**. Do not imply a missing session or let the user replace unreadable credentials silently. Removal opens a native confirmation explaining local-only scope and the need to re-enter service credentials. Back/Keep cancels; TV initially focuses Keep and returns focus to the opener when dismissed. Busy removal disables duplicate actions. Unverified deletion keeps sign-in closed and offers **Retry removal**, never a retry that reopens the old viewer. A verified outcome is persistent screen content, not a toast: phone shows it above the new sign-in form; TV focuses **Sign in again** before mounting editable fields so the platform keyboard cannot cover the result. Use the existing cinema tokens, focus outline and bounded/scrollable modal rules.

### S10 TV pairing — planned

Use C44. Large code/QR with expiration, clear phone instructions and Cancel. Successful pairing enters the correct authorized profile and returns to the original viewing intent. Expiration offers a new code. Use the authenticated local device-to-device design in [connection architecture](CLIENT_ARCHITECTURE.md); do not require a hosted Starfish pairing URL or put service secrets in a QR. Never bake in the current Pi LAN address as a universal pairing address.

### S11 Notifications/inbox — planned

Use C45. “Ready to watch” opens the playable title/episode; “Needs attention” opens that request journey. If push permission is denied, keep in-app access. Notifications must respect current authorization when opened, including after a profile switch or revoked permission.

## 6. Content, accessibility and quality rules

Write concrete sentences: “Downloaded. Waiting for Jellyfin to scan.” or “No releases returned from your configured indexers.” Avoid “Something went wrong” when the cause is known. Do not promise “we’ll retry shortly” unless a retry job is scheduled. Do not promise a notification when no delivery mechanism exists.

Use semantic headings, buttons, navigation and labeled dialogs. State and error messages need accessible text. Live regions should announce meaningful changes, not every percentage tick. Inputs keep their accessible labels even when placeholders disappear. Native UI must support large text and screen readers without hiding primary actions.

Capture and inspect: Home; search results and empty search; title detail; empty/nonempty My List; Requests active/attention/empty; journey no-results/outage/stalled/import-failed/ready; player paused/error/tracks; settings; TV focus and Back. The current harness captures a subset; expand it when implementing these additional states. Do not call this whole matrix implemented because seven screenshots passed.
