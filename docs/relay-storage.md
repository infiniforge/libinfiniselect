# Relayed directory listings and shortcut collections

Version 0.1.2 adds worker-thread requests through InfiniFolder's existing public `com.infinifolder.selection` provider. Client applications need no shared-storage/all-files permission or Folder tree grant for these requests. InfiniFolder performs backend operations with its own access. Selected files still receive ordinary readable content relays through `InfiniSelect.requireSource`; listing a URI does not itself grant file access. InfiniFolder remains optional: Android's file picker and already granted SAF sources are supported without it.

```kotlin
val listing = FolderStorage.list(context, directory = null) // Virtual root
for (entry in listing.entries) {
    // entry.uri is authoritative; resolve it only when selecting/reading the file.
}
val collections = ShortcutCollections(context, "infiniplay")
val recents = collections.directory("recents", "nes")
collections.put("recents", "nes", FileShortcut(sourceIdentity, "game.nes", system="NES"), touch=true)
```

`FolderStorage.list` combines paged JSON responses into typed entries. The View refreshes loading directories; callers of the lower-level API can use `loading` and `notice`. At most 20,000 unique entries are accepted by this initial client. Existing local/remote/archive backends remain Folder-owned; no credentials or native backend classes enter the client.

## Reusing listings during one load

Create a `FolderStorage.ListingCache` for a single selected item. Share it between
the worker steps that inspect, traverse and prepare the item, then close it
after completion or cancellation. It holds completed pages as a single listing
per directory and keeps up to 4,096 directories and 200,000 entries in memory.
Partial listings, notices and failed requests can be retried immediately.
Each new load sees fresh listings. Entry URIs still require normal source
resolution and read grants.

## Listing request

`ContentResolver.call` method `io.github.gretchycat.infiniselect.LIST_DIRECTORY` accepts `directory` (authoritative URI string, absent for Virtual root) and `offset` (nonnegative integer). Response Bundle fields are `version=1`, `entries` (JSON array), `next` (next offset, or -1), `loading` and optional `notice`. Each record has:

```json
{"uri":"file:///storage/emulated/0/Games/game.gen","name":"game.gen","label":"game.gen","mime":"application/octet-stream","directory":false,"size":524288,"modified":123456789,"symbolicLink":false}
```

`size=-1` means unknown. `modified` is milliseconds since epoch, or 0. Directory records use the directory MIME type. Browsable archives are exposed as directories. The listing call also accepts a selected archive file itself: Folder 0.1.15+ enters that container using its existing storage provider. Clients pass the selected authoritative URI unchanged and list returned directory URIs recursively; they never construct archive URIs, parse catalogs, decompress entries, or open outer archive bytes themselves. Pages have at most 256 records and fit within a 384 KiB UTF-8 envelope; malformed, oversized or non-advancing pages fail explicitly. Stable URI ordering supports paging; listings are not immutable snapshots across external file changes. Access relays are requested lazily for the selected file, avoiding a read grant for every listed entry.

## Collection request

Method `io.github.gretchycat.infiniselect.SHORTCUT_COLLECTION` accepts `client`, safe `segments`, `operation` (`directory`, `put`, `remove`), optional version-1 `shortcut` JSON and `touch`. It returns the authoritative `uri` of the directory/link. InfiniFolder derives the scope using the verified Android caller package, not a claimed package extra. For `com.infiniplay` / `infiniplay`, the shared root is `Internal storage/infini/play`. Other callers receive their own package/client namespace; they cannot claim Play's namespace. Traversal and symlink directory escapes are rejected. Only same-target .iflink documents are removed; targets are never modified/deleted.

When Folder is absent, `ShortcutCollections` uses app-private link directories through the same API. It does not request broad storage access or pretend those links are in shared storage. Installing Folder switches to the shared relay namespace; hosts may seed existing identities there. Old installed Folder builds must be updated to support these requests; unsupported methods do not fall back to privileged client-side access.

JSON round-trip, page bounds, caller namespaces, traversal/symlink rejection and target-preserving removal have JVM checks. Cross-app Binder grants, backend loading, storage denial in Folder and UI acceptance require device testing.

[Deferred playlist ownership migration](TODO.md): playlist generation will move to InfiniMedia using this listing API later.

## Separation from embedded browsing

The JSON listing API remains available for non-UI clients and the deferred
playlist migration. Embedded browsing does not consume this API or render its
records: it hosts Folder's complete browser through the [embedding gateway](embedded-browser.md).
The experimental 0.1.3 appearance/artwork calls and copied presentation API were
removed in 0.2.0; Folder owns and renders its appearance and artwork directly.

## Container reads through the existing gateway (0.2.7)

`FolderStorage.list(context, selected.authoritativeUri)` browses a selected archive
with Folder 0.1.15+. Returned entry URIs are opaque. Open a leaf with
`InfiniSelect.requireSource(context, entry.uri.toString(), entry.name, entry.mime, entry.size)`
then `StorageAccess.openDescriptor`/`openRead`; close each handle when finished.
Do not open/decompress the outer archive in a consumer. Folder's existing Vault
backend owns cataloging, decompression, caches and positional capability. Clients
may implement their own media-selection policy over these records, never a second
browser UI. `loading` listings are incomplete and must be refreshed before making
a deterministic first-entry choice.

Optional `symbolicLink` (default false) and `readError` (default null) preserve
provider safety metadata. Older records remain readable; older clients ignore
new fields. Clients that reject links/unreadable media should check these fields.
No wire-version change or second archive engine is introduced.

The advanced container listing backend is Folder-owned. Without Folder, ordinary
local/granted-provider reads and library-owned SAF selection remain available;
select an actual ROM/CD entry offered by that provider or extracted media.
InfiniSelect does not bundle a duplicate archive fallback. Old Folder builds may
reject listing an ordinary archive file URI; update Folder rather than unpacking
inside an application.

Browsable container rows also include optional `fileUri`, the original file's
authoritative address, while `uri` stays its browsing address and `directory`
remains true. This matters for CUE/playlists and disc/filesystem images: a media
consumer can open `fileUri` as a file rather than entering it as a virtual
directory. Both addresses are opaque and require normal source resolution.
A real directory has no `fileUri`. Older clients can ignore it; older records
retain their original behavior.

Strict resolution of an already granted Android content URI queries its provider for missing display name/size and MIME metadata. This keeps source classification based on the provider’s filename when callers reopen durable links without filename hints. Reads and relative companion resolution remain gateway-owned.

`ShortcutCollections.publishMedia(segments, relative, preparedFile)` publishes a caller-owned complete file into its namespace under `infini/<client>/media/…`. Folder checks the Android caller, accepts only its InfiniSelect document-provider source URI and never overwrites existing media. The client temporarily grants read access and Folder performs a bounded atomic copy with exact-size checking and confined non-symlink paths. Publication errors remain visible; there is no installed-Folder bypass. Without Folder, the gateway uses its private collection root.

Random access is exposed through `StorageAccess.openRandomAccess(context, selectionItem, writable)` (or a granted content URI). The owned `RandomAccessSource` provides `readAt`, full-range `writeAt`, nullable `size`, `sync` and `close`, using cursor-independent Android positional I/O. Seekability is probed without consuming bytes; pipes are rejected and no temporary copy is made. Request `OpenRequest(writable=true)` to obtain editable document grants. Existing read-only Folder relays cannot be upgraded to write access; unsupported/denied writes stay visible. In-place writes are not atomic transactions and may partially complete before an error.

`ShortcutCollections.discardMedia(segments)` removes only the verified caller’s UUID-named media session under `media/…/<uuid>`; the relay operation is `discard-media`. It waits for active publication into that session before recursively deleting its outputs and partial files, without following nested symlinks. It never deletes source media, another caller’s namespace, or collection links. Updated Folder is required for relay cleanup; unsupported installed versions fail visibly. Callers retain the session identity until their final metadata commit and invoke cleanup after canceled/failed work.

Shortcut documents use InfiniSelect positional reads on seekable providers. Providers returning a pipe can still stream these bounded text documents. `StorageAccess.openRandomAccessOrNull` lets callers distinguish a nonseekable handle from an access error.
