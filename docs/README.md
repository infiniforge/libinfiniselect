# libinfiniselect documentation index

Reusable Android file open/save selection and resource-resolution client APIs.

## Start here

- [Project overview and standalone build](../README.md).
- [Repository-specific agent guidance](../AGENTS.md).
- [InfiniForge ecosystem map](ECOSYSTEM.md) — generated from the organization manifest; do not edit this copy.

## API, architecture, and implementation documentation

- [README.md](../README.md) — public API overview, build instructions, and supported boundary.

- [Embedded browser and .iflink API](embedded-browser.md).

- [Planned playlist ownership migration](TODO.md).

- [Relayed directory listings, per-load caching and shortcut collections](relay-storage.md).

## Storage ownership and build enforcement

See [the storage gateway](../README.md#storage-gateway-in-026) for the basic
selector, optional guarded storage module, API floors, directory/write grants,
and the app-facing SAF boundary check. Build the optional adapter with
`./gradlew :select-storage:assembleDebug` after fetching the pinned dependency
closure. Applications and codecs keep their private data and processing; only
the selector owns user-facing fallback selection.

Container listing/reads and 0.2.7 safety fields use the existing [relay storage contract](relay-storage.md).

Writable destination results use [the directory-result API](../README.md#writable-requests-and-directory-results).

Literal CD/playlist companion filenames use [the filename resolver](../README.md#literal-companion-filenames).
