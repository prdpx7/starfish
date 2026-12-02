# Starfish client plan

This entry point is retained for existing links. The detailed plan is now organized into a canonical specification shared by all agents:

1. [Product principles](PRODUCT_GUIDE.md): one app for Android, iOS/iPadOS and Android TV, backed by the existing Pi and NVMe.
2. [UI specification](UI_SPEC.md): complete visual system, component contracts, platform layouts and screen requirements.
3. [Flows and states](FLOWS_AND_STATES.md): navigation, request-to-ready behavior, recovery, playback, series, subtitles and lifecycle paths.
4. [Build plan](BUILD_PLAN.md): repository map, proposed architecture, ordered implementation and acceptance gates.

Read [AGENTS.md](../AGENTS.md) before changing the product. Use [the documentation index](README.md) to locate individual requirements.

The browser preview remains a mock. It is not a native client or a production integration. Proposed Kotlin/Compose, Swift/SwiftUI, TypeScript/SQLite and player choices are detailed in the build plan and must pass the stated integration/device gates. API evidence remains in [the API audit](API_AUDIT.md) and [request tracking reference](REQUEST_TRACKING.md).
