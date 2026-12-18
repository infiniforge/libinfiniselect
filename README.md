# libinfiniselect

`libinfiniselect` is an Android library for viewer apps that need an open-file
flow without depending on InfiniFolder's UI or storage implementation.

## Embedded browser

Version 0.2.5 embeds the complete existing InfiniFolder browser through an Android surface and restores the hosted session when a foreground refresh finds it disconnected. Folder owns all file views, breadcrumbs, directory navigation, menus, gestures and artwork; InfiniSelect only hosts the surface and forwards commands/results. In-app embedding requires Android 11+ and updated Folder. Other configurations use ordinary file selection, with no second browser implementation. Named complete browser locations can be saved/restored through `rememberLocation` and `openRememberedLocation`, retaining Folder’s opaque breadcrumb state. The JSON directory/collection APIs remain available independently. Clients can reuse completed directory listings during a single item load. See [the browser gateway](docs/embedded-browser.md) and [relay API](docs/relay-storage.md).

## Use

```kotlin
InfiniSelect.open(
    activity,
    OpenRequest(
        clientId = "infiniscribe",
        displayName = "InfiniScribe",
        mimeTypes = listOf("*/*"),
        allowMultiple = false,
    ),
    REQUEST_OPEN
)
```

Handle the Activity result as a normal Android document result. The returned
intent carries a readable `content://` URI, a display name, and MIME type. Grants
received from the provider belong to the consuming application's UID; the internal
selector returns the result without granting them again. Only access links with
an actual grant enter `ClipData`; remembered directories and authoritative
references remain metadata. InfiniFolder's URI is a short-lived read-only relay, so
remote, archive, and provider-backed files can be opened without exposing
storage credentials or private VFS schemes to the viewer.

When InfiniFolder is installed, the library launches its floating selector at
Virtual root. Otherwise it shows the requesting app's icon/name, installed
source buttons, Android's Storage Access Framework picker, and a per-client
default starting folder. Optional `FileSourceBackend` implementations can be
registered at runtime or exposed with `ServiceLoader` through
`META-INF/services/io.github.gretchycat.infiniselect.FileSourceBackend`.

Set `newFileType` on `OpenRequest` to let the caller create a new document in a
selected directory:

```kotlin
InfiniSelect.open(activity, OpenRequest(
    clientId = "infiniscribe",
    displayName = "InfiniScribe",
    mimeTypes = listOf("text/markdown"),
    supportedExtensions = listOf("md"),
    newFileType = NewFileType("text/markdown", "md"),
), REQUEST_OPEN)
```

Read the result with `InfiniSelect.readResult(...)`. Each `SelectionItem` also carries
`authoritativeIconAuthority`, `authoritativeIconReference`, and
`authoritativeIconRevision`. The authority and source are the storage owner's
selection; consumers should render that source rather than choosing another icon.
Authority values are available as `FileSelectionContract.IconAuthority` constants.

When `isNewFile` is true,
`items` is empty and the directory fields identify where the caller can save its
new document. The caller owns the empty document model and its editor state.

The basic `select-android` module uses Android/Kotlin APIs only; it contains no native code and can
be built with Android's supported target architectures. It does not depend on
InfiniFolder. The optional InfiniFolder integration is a documented intent
contract in `FileSelectionContract`. Its picker starts at Virtual root as
requested. Multiple selection is supported by the InfiniFolder selector and
the Android SAF fallback.

Every selected item has two values with different jobs:

- `SelectionItem.authoritativeUri` is its durable resource identity. It can be
  a local file URI, a SAF document URI, an SFTP address, or an opaque
  archive/filesystem-image URI. Keep it for playlists and later requests.
- `SelectionItem.contentUri` is the Android URI that currently grants access
  to the bytes. InfiniFolder commonly returns a temporary stream relay. Read
  through it while its grant is valid; never save it as the resource identity.

`FileSelectionContract.EXTRA_RESULT_AUTHORITATIVE_URI` and
`EXTRA_RESULT_AUTHORITATIVE_URIS` carry identities separately from
`EXTRA_RESULT_CONTENT_URI` / `EXTRA_RESULT_CONTENT_URIS`. The older `uri` and
`sourceReference` properties remain for source compatibility; new code should
use the explicit properties. SAF document URIs can be both identity and access
URI because the document URI is the provider's canonical resource address.
This does not make an InfiniFolder relay URI durable.

## Creating a new document

An editor can opt in to creating a new document of a known type by setting
`OpenRequest.newFileType`. In InfiniFolder's floating selector, long-press a
directory and choose **New**. The result contains no selected file: use
`InfiniSelect.readResult(...)` and check `SelectionResult.isNewFile`, then create
a blank document in the caller's own editing model. The result supplies the
selected directory as both a current content URI and an authoritative location,
plus the requested MIME type and optional extension. InfiniSelect does not write
an empty placeholder file before the editor has content to save.

When InfiniFolder is unavailable, the source chooser offers **New file in
folder**. That uses Android's SAF directory picker and returns the same new-file
result shape with the tree URI and the grants SAF actually issued. Writable existing documents also use Folder. Android files are offered only
when Folder is absent. An installed Folder failure is reported rather than
bypassing it with SAF.

Send the generated output back through `InfiniSelect.save`. A caller-owned file
can be shared as a temporary readable URI without copying it:

```kotlin
val source = InfiniSelect.createFileDocument(
    context, draftFile, name = "notes.md", mimeType = "text/markdown"
)
InfiniSelect.save(activity, SaveRequest(
    clientId = "infiniscribe",
    displayName = "InfiniScribe",
    fileName = "notes.md",
    mimeType = "text/markdown",
    sourceUri = source,
    sourceSizeBytes = draftFile.length(),
    initialDirectory = selection.directoryAuthoritativeUri,
), REQUEST_SAVE)
```

The temporary file link remains readable for up to 24 hours, so keep the source
file until the save result returns. With InfiniFolder installed, the save picker
writes through its storage provider. Without it, InfiniSelect uses Android's
`ACTION_CREATE_DOCUMENT` flow and copies the generated bytes into the SAF
location selected by the user.

Resolve a saved location only when its bytes are needed:

```kotlin
val opened = InfiniSelect.requireSource(context, savedAuthoritativeUri.toString())
// Open opened.contentUri; persist opened.authoritativeUri.
```

When a selection still includes its current access URI, pass both values to
`requireSelectedSource(context, contentUri, authoritativeUri, ...)`. The library
keeps that readable grant for the current read and asks InfiniFolder for a fresh
link only when the current link is no longer readable. This matters for SAF
identities whose provider URI is canonical but whose permission was granted to
the current temporary relay instead.

The `requireSource` and `requireSelectedSource` methods throw
`SourceResolutionException` when access cannot be established and retain the
underlying provider error. Run them on a worker thread. A resolution failure
does not prove that the file is invalid; players should retain the queue and
report the error. Nullable `resolveSource` and `resolveSelectedSource` methods
remain available for callers that explicitly handle unavailable sources.
Remote saved locations require an installed InfiniFolder build that implements
`STORAGE_METHOD_RESOLVE_SOURCE`; upgrading only a client does not update that
optional storage service.

This library call delegates remote, archive, and filesystem-image resolution
to the optional InfiniFolder IPC provider. Callers do not parse backend URI
syntax. `ResolvedSource` always keeps the access URI and authoritative
location separate. An expired relay cannot recover a source identity unless
the relay is still valid; retain the authoritative URI from the selection.

For a readable `file://` source when InfiniFolder is unavailable,
libinfiniselect returns a short-lived `content://` link backed directly by the
file descriptor. It does not copy the file. The file URI remains authoritative
and can be resolved again later while the caller still has filesystem access.

Use `InfiniSelect.resolveRelativeLocation(context, playlistUri, entry)` for a
relative playlist entry. `resolveRelativeLocationText` provides the same
normalization for string-based URI wrappers. The library resolves ordinary
hierarchical and SAF locations itself and delegates archive traversal to InfiniFolder. Playlist
writers should store the resulting authoritative URI as each track's
`location`, then call `resolveSource` only when a track is opened. InfiniSelect's
JSPF serializer follows this rule and omits temporary content relays from
directory and cover identity fields.

`InfiniSelect.defaultDirectory(context, clientId)` and
`InfiniSelect.setDefaultDirectory(context, clientId, uri)` store starting
folders in the consuming app's private preferences, partitioned by viewer ID.
The fallback screen also lets a user choose that viewer's default folder. A
successful selection updates the viewer's starting folder to the directory it
came from; dismissing the InfiniFolder picker after navigating saves the last
directory reached. Saving uses the same per-viewer folder and updates it after
choosing a destination, so load and save resume in the most recently used
location across launches.

## Saving documents

Use `InfiniSelect.save(activity, SaveRequest(...), requestCode)` to let the user
choose a destination for a document the viewer has generated. Publish in-memory
bytes with `InfiniSelect.createDocument(...)`, or expose a caller-owned local
file with `InfiniSelect.createFileDocument(...)`; pass the resulting source URI
and size in the request. When a new-file selection supplied a directory, use
`SelectionResult.directoryAuthoritativeUri` as `SaveRequest.initialDirectory`.

When InfiniFolder is installed, it opens its floating browser and writes into
the selected storage location. Existing files are kept; a numbered filename is
selected if the requested name already exists. If InfiniFolder is unavailable or
cannot open its picker, the library falls back to Android's
`ACTION_CREATE_DOCUMENT` flow, starting at the selected SAF directory when the
provider supports it. A successful result includes
`FileSelectionContract.EXTRA_SAVE_SUCCESS` and the actual saved name.

`FileSourceBackend` is the extension point for additional loading systems. It
provides an availability check, a visible label/order, and an Intent factory.
Backends can be registered with `FileSourceRegistry` or through Java
`ServiceLoader`; unavailable backends are omitted. Viewer apps keep the result
contract (`Activity` result with `data`, MIME type, display name, and URI read
grant) and choose their own rendering path.

Viewers can pass `supportedExtensions` alongside `mimeTypes` and set
`hideUnsupported = true` to hide unsupported files in listing-capable sources.
The InfiniFolder floating picker keeps directories and browsable archive or
filesystem-image containers visible, so users can navigate into them, while
only allowing matching files to be selected. MIME and extension matches are
combined, which lets a viewer accept files whose storage backend reports a
generic MIME type. The Android SAF fallback receives the MIME filters; Android
document providers do not expose a portable extension-filter API.

InfiniFolder streams selected items through a grantable, read-only content URI.
This supports files in VFS backends and archive entries without asking the
receiving app to reuse a remote credential. Seekable backends expose positional
access through an Android proxy descriptor; stream-only backends expose a pipe.
Clients inspect descriptor capabilities and need not copy a resource merely
because it crosses the application boundary. Relay references expire after 24 hours.

## Multiple items and playlists

Multiple selection keeps a grantable content URI and a separate authoritative
location for every item. A client can request selections of two or more items
as JSPF; each track's `location` is authoritative, while selection extras and
`ClipData` contain the current access URIs:

```kotlin
InfiniSelect.open(activity, OpenRequest(
    clientId = "infinimedia",
    displayName = "InfiniMedia",
    mimeTypes = listOf("audio/*", "video/*", "image/*", "application/xspf+xml", "application/jspf+json"),
    allowMultiple = true,
    multipleSelectionDelivery = MultipleSelectionDelivery.JSPF,
    metadataFormat = SelectionMetadataFormat.XML,
    allowRecursiveAudioDirectories = true,
), REQUEST_OPEN)
```

For one selected item, result `Intent.data` is its current content URI and
`EXTRA_RESULT_AUTHORITATIVE_URI` is its identity. For several items,
`Intent.data` and `EXTRA_RESULT_PLAYLIST_URI` identify the generated JSPF
document; parallel content and authoritative arrays retain each item. The
optional metadata XML has separate content and authoritative attributes.
Parse results with `InfiniSelect.readResult(context, data)`. Generated JSPF
and XML documents are served from the consuming app's cache through a
read-only provider and expire after 24 hours.

`allowRecursiveAudioDirectories` retains its legacy field name. When enabled, a
long press on a directory in InfiniFolder recursively enumerates files matching
the request's MIME and extension filters through its storage provider. InfiniMedia
requests audio, video and image formats, so this flow queues all supported media
through the same JSPF result. Symlink directories are not followed; unreadable
folders and scan limits are reported. An optional `OpenRequest.progressReceiver`
receives `RESULT_LOADING_STARTED`, `RESULT_LOADING_PROGRESS`, and
`RESULT_LOADING_FAILED` while the selector closes and enumeration continues. Each
result includes a human-readable progress label and folder/item counts. Selected items also include their

## Storage gateway in 0.2.6

All application-facing SAF selection and document/grant mechanics are owned by
this library. `StorageAccess.openIntent`, `createDocumentIntent` and
`directoryIntent` supply Activity-result intents. They select through Folder
when installed; writable requests follow the same rule. Folder failures offer
retry/cancel. The Android SAF chooser is an absent-companion fallback, and a
Folder-required request remains unavailable without it.

Directory selection uses Folder's existing browser and **Use this folder**
control. Folder returns its provider-backed access URI with actual grants and
a separate authoritative URI. Editable documents likewise receive real provider
references rather than read-only selection relays. Consumers must retain those
identities separately. `DocumentAccess` owns opaque Android document mechanics;
`StorageAccess` owns stream access and grant retention/forwarding. Folder's own
external-provider authorization also lives here, to obtain the platform grant
before that source can be shown in Folder.

Basic picker APIs support API24+. Local shortcut collection writes require
API26+, and embedded Folder surfaces require API30+. Optional `select-storage`
(API26+) exposes guarded existing-document writes and the default granted-source
provider adapter, reusing libinfinicore's revision checks and replacement/recovery
implementation. It is not a dependency of simple picker clients. To use its
existing-document save extension:

```kotlin
// implementation("io.github.gretchycat.libinfiniselect:select-storage:0.2.6")
import io.github.gretchycat.infiniselect.save
InfiniSelect.save(context, targetUri, bytes, expectedRevision, provider)
```

`saveAs` and the shared unsaved/failure dialogs remain in `select-android`.
The compatibility `createDocumentIntent` lets legacy exporters choose a name
and destination through the library, then emit bytes into the returned writable
URI. New exporters should publish the finished bytes and use `saveAs` so the
library can complete the copy directly.

Applications run `scripts/check-client-storage.py <app-root>` after fetching
the pinned dependency. Shared viewer builds run it on their own source too.
It rejects SAF picker/grant/document-client bypasses while allowing app-owned
DocumentsProvider servers to publish standard Android contracts. Unit policy
coverage ensures an installed-but-failed Folder never selects SAF.

Directory grants include a scoped tree reference so clients can enumerate and
open children with opaque document IDs. App-owned directory browsing shares only
the selected provider subtree; directory publishers implement descendant checks.
The library never constructs an external provider's document ID from a filesystem
path. Android instrumentation coverage includes opaque tree identities and nested
directory preservation; compile these tests separately from executing them on a
handset.

## Container traversal

Use the existing `FolderStorage.list` API for directories and archives, then
`InfiniSelect.requireSource` and `StorageAccess` for entries. Consumer apps must
not unpack archives themselves. See [relayed storage](docs/relay-storage.md) for
opaque identities, loading/safety metadata and Folder 0.1.15 compatibility.

### Writable requests and directory results

The gateway preserves `OpenRequest.writable` when decoding and forwarding both
file and directory requests. A writable selection requests a provider-backed
read/write document; it never substitutes the read-only selection relay.

Use `StorageAccess.readDirectoryResult(context, result, writable = true)` after a
successful directory result. It verifies actual held access (or provider ownership),
checks directory creation support, and retains offered persistable access. The
returned `contentUri` is the stable provider document reference to use with
`DocumentAccess.createDocument` and `StorageAccess.openWrite`. Store it only when
`retained` is true; otherwise use it for the current session. Same-UID providers
need no extra URI grant. Directory capability checks use `FLAG_DIR_SUPPORTS_CREATE`,
not the file-only write flag. Intent flags by themselves do not authorize access.
A storage/provider failure remains visible; installed Folder is never bypassed.

Android instrumentation includes a writable-request round trip through the actual
gateway decoder, a test provider with directory-create flags, export/read-back,
grant retention/revocation, and rejection of fabricated access flags and read relays. Build with
`:select-android:assembleDebugAndroidTest`; execution requires a connected device.

Validation (2026-12-03): all 30 selector JVM tests passed; debug AAR and Android
instrumentation APK assembled. No device was connected, so grant/export
instrumentation execution and handset acceptance remain pending.

### Literal companion filenames

Use `InfiniSelect.resolveRelativeFile(context, authoritativeBase, filename)` for
CUE/playlist companion filenames. Its string form is `resolveRelativeFileText`.
Literal `%`, `#`, `?`, Unicode and bracket characters are preserved as filename
characters; existing base escapes and IPv6 authority syntax are retained. Relative
filenames cannot contain parent traversal, absolute paths or URI schemes. Ordinary
URL playlist references can continue using `resolveRelativeLocation`.

Validation (2026-12-03): 35 selector JVM tests passed, including literal filenames
and unchanged URL query semantics. The Android browser visibility/reconnect
regression test compiled; execution still requires a connected device with Folder.

Random access is exposed through `StorageAccess.openRandomAccess(context, selectionItem, writable)` (or a granted content URI). The owned `RandomAccessSource` provides `readAt`, full-range `writeAt`, nullable `size`, `sync` and `close`, using cursor-independent Android positional I/O. Seekability is probed without consuming bytes; pipes are rejected and no temporary copy is made. Request `OpenRequest(writable=true)` to obtain editable document grants. Existing read-only Folder relays cannot be upgraded to write access; unsupported/denied writes stay visible. In-place writes are not atomic transactions and may partially complete before an error.

EmbeddedFileBrowser.selectArchivesAsFiles selects complete archive files and archive links; default false. ShortcutCollections.updateExisting refreshes system metadata without recreating deleted links. migrateProfile moves a profile within a collection, preserving conflicts; profile segments permit ASCII letters including `3DO`.

`StorageAccess.openReadWindow(context, uri, offset, length)` returns an owned read-only positional descriptor over the granted source range without copying it. Windows use a library-owned proxy and open backing sources on demand. A shared LRU keeps at most four backing handles active, even for a 99-track disc; closing releases ownership and source handles. ResolvedSource windows refresh expiring grants through the gateway when reopening. Archive decompression/range caching remains the storage owner’s responsibility.

EmbeddedFileBrowser.mediaQueueEnabled controls Folder media-queue long-press
actions. It defaults to true. A client may disable it for a specialized browser.
The optional protocol field requires an updated Folder host to take effect.
