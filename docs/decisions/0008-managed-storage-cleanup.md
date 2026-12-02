# 0008: Review and remove unused managed copies

Date: 4 November 2026. Implemented in Android 0.8. Companion: [validation](../android-storage-cleanup-validation.md), [roadmap](../roadmap.md).

## Scope and ownership

Restores publish new UUID media directories and soundfonts before committing metadata, retaining older copies for recovery. Soundfont changes also leave unused copies. This P0-B slice adds Library → Review unused copies, with counts/size, cancel and explicit removal confirmation. It does not automatically delete on startup or in the background. Startup/memory profiling, session-coordinator hardening and long-session tests remain separate work.

`ManagedStorage` recognizes only these immutable private leaf-file layouts:

- `restored/<lowercase UUID>/media/<1–5 digits>.bin`
- `soundfonts/<lowercase UUID>.sf2`

External originals/document URIs, databases, cache/staged restores, generated basic-bank files, unknown names, atomic sidecars, extra contents, symbolic links and multiply linked files are retained. There is no recursive deletion. Only empty validated media/UUID directories associated with reviewed files may be pruned; owning roots remain.

## Revalidation and active files

Canonical containment and `lstat` checks admit only regular, singly linked files under real expected directories. A review records device/inode, byte length and modification time. Confirmation rescans and intersects that inventory with the original review. Changed, replaced, referenced, missing or leased files are skipped; newly discovered files are never added silently. UUID paths are immutable publication locations, not a general-purpose deletion API.

`LibraryStore.withLibrarySnapshot` holds the existing SQLite transaction/write boundary during reference reads and cleanup. The ViewModel drains earlier saves and protects both committed and in-memory libraries, including unsaved song/font references. An unreadable/invalid library or incomplete fresh inventory stops deletion before it starts.

`ManagedFileLeases` supplies reference-counted leases for active/paused playback, native preparation, import, backup sources and restore publication. Leases cover a leaf or a whole publication directory. Each final check/unlink is guarded against new lease acquisition. Stop/release closes playback leases; stale preparation retains its worker lease until file access finishes.

Import/font/backup/restore actions are gated during cleanup work/review, and existing archive work/restore review prevents cleanup. Playback and ordinary queue commands continue with protected assets. Cache/staged restores are outside collection regardless of age.

## Failure and compatibility

Deletion is per-file, not an all-or-nothing transaction. A file that cannot be rechecked is kept; interruption can leave some approved copies removed and others retained. A fresh review shows remaining work. Process death loses the review and never resumes deletion automatically.

SQLite schema 4, backup format 2 and the remote protocol are unchanged. Library metadata, grants, favorites, history, queue and settings are not modified. Work runs off UI/audio threads, although holding the write boundary can delay durable saves/search; large-directory contention needs measurement.

Tests cover reference protection, changed/replaced/missing/new files, leases, active export/staged restore, links, newer-database refusal, unknown files and empty-directory pruning. The native UI fixture protects all pre-existing orphans and removes only its own copies while MIDI continues. Actual results and remaining hardware gates are in the validation note.

## Native shutdown regression

Repeated activity teardown during regression exposed a native AudioTrack-thread crash shortly after stopping/closing MIDI. The symbolized stack matched Oboe's detached stop-thread proxy. In pinned Oboe 1.9.3, returning `Stop` from the data callback on Android R and earlier can launch that thread with a raw stream pointer; see the [versioned Oboe source](https://raw.githubusercontent.com/google/oboe/1.9.3/src/aaudio/AudioStreamAAudio.cpp). The stack and stop/close timing support this lifetime-race diagnosis; they do not establish every possible native crash cause.

Our callback now returns `Continue`, emitting silence when paused/ended. Pause and end polling request stop from control paths, and destruction waits for stop before closing on the MIDI worker. The audio callback takes no control lock. A new regression repeatedly creates/starts/pauses/closes native handles and checks natural completion. This is a bounded shutdown fix; physical disconnects, broader coordinator changes and long-session reliability remain separate gates.
