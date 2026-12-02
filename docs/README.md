# Starfish specification index

Start at [AGENTS.md](../AGENTS.md). These instructions are shared across every agent/model and every client platform. This is the canonical documentation set for the product.

## Read in this order

1. [Product principles](PRODUCT_GUIDE.md) — product promise, personas, boundaries, terminology and implementation truth.
2. [UI specification](UI_SPEC.md) — visual tokens, phone/tablet/TV layouts, 46 component contracts and 11 screen specifications.
3. [Navigation, workflows and states](FLOWS_AND_STATES.md) — proposed route inventory, 13 end-to-end workflows, Back/focus behavior and acquisition state rules.
4. [Build plan and execution guide](BUILD_PLAN.md) — current file/function map, proposed architecture, ordered phases, acceptance gates and render-review procedure.

These four documents specify what to build. Current screenshots demonstrate an iteration; current code documents what exists. Neither should be mistaken for complete implementation of the target specification.

## Find an answer quickly

| Question | Read |
|---|---|
| What is Starfish and what does the user expect? | Product principles, sections 1–2 |
| How should a button, card, row or request panel look and behave? | UI specification, sections 2–4; component IDs C01–C46 |
| What belongs on a particular screen? | UI specification, section 5; screen IDs S01–S11 |
| Where does an action go, and how does Back work? | Navigation/workflows, sections 1–2 |
| What exactly does “no torrent found” mean? | Acquisition state matrix and F06/F07 |
| How are series, audio, subtitles and offline behavior handled? | F08–F10 |
| Which file/function should I edit? | Build plan, section 1 |
| What order do we implement the real app in? | Build plan, section 3 |
| How do I know the UI actually renders correctly? | Build plan, section 5 and AGENTS.md |
| What is mocked and what is live? | Product principles, section 6; build plan coverage matrix |
| Which service API fields back the request status? | Request tracking evidence and API audit |

## Delivery decisions

- [Starfish identity and installation boundaries](BRANDING.md): app IDs, source/module rename, separate-install behavior and preserved archival identifiers.

- [Direct clients and phone-assisted setup](CLIENT_ARCHITECTURE.md): latest user decision; no Starfish backend proxy, per-device SQLite/secure storage, shared server authority and secure QR pairing design (not shipped).
- [Android TV first and Kotlin Multiplatform](TV_FIRST.md)
- [Performance policy](PERFORMANCE.md)
- [Secret protection and Git setup](GIT_SECURITY.md)

## Current implementation

[Session handoff and exact next steps](HANDOFF.md).

[Android TV alpha status and build instructions](IMPLEMENTATION_STATUS.md).

[Feature ledger and subsystem acceptance](FEATURE_LEDGER.md): built/tested/missing inventory, including the full player interaction contract and mobile/pairing boundaries.

[Implicit state-machine inventory](STATE_MACHINES.md): 36 native/shared regions, seven browser-reference regions, transitions, ownership and open risks.

[Offline, timeout, close/resume and crash validation](FAILURE_VALIDATION.md): tested outcomes, reproducible native fault fixtures and remaining recovery gaps.

## Supporting references

- [Heavy 4K playback source review](TV_4K_REVIEW.md) — released Jellyfin decoder/buffering/capability/output handling versus Starfish; evidence limits and proposed measurement sequence.
- [Jellyfin Android TV comparison](JELLYFIN_TV_COMPARISON.md) — released-source UI/UX/engineering gap audit, proposed priorities and explicit evidence limits; not a replacement product specification or shipped-feature claim.
- [API inventory and gaps](API_AUDIT.md)
- [Request tracking source evidence](REQUEST_TRACKING.md)
- [Pinned upstream download results](upstream-lock.json)
- [Preview artwork sources](ASSETS.md)
- [Client plan entry point](CLIENT_PLAN.md) — retained for older links; points to the canonical set above.

## Keeping the specification coherent

Use screen/component/flow IDs in task notes and change descriptions. Update all affected behavior and design references when a deliberate decision changes. Do not add a second conflicting source of truth. Distinguish current implementation, target requirement, researched API evidence and unverified assumption. Record observed limitations rather than quietly weakening acceptance criteria.

A new phase is complete only when its exit criteria are met. An agent may make routine implementation choices within the user's authorized scope; this specification does not require approval for every design fix.
