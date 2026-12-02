# Android Wi-Fi reservations and queue management

Date: 4 November 2026. Status: implemented in Android 0.6; physical LAN validation remains open.

The Android host owns playback, persistent state and queue order. A bundled browser page lets guests pair, search song metadata, reserve for a singer, and watch the authoritative queue and now-playing state. It needs no internet, account or cloud service. Hosts edit singer names, move reservations up/down, remove them, or confirm clearing the entire queue without stopping playback. Starting a queued song carries its singer onto the stage.

## Server and lifecycle

NanoHTTPD 2.3.1 handles HTTP framing and socket output. The app supplies a bounded worker pool (16), eight concurrent event streams, JSON POST limits (2 KB/depth 8), and a fixed asset/API allowlist. ZXing core 3.5.4 renders a QR containing the room address; pairing codes are shown separately. Both dependencies have bundled notices in Open source licenses. The earlier Ktor proposal is superseded for this small embedded server; no coroutine server runtime or external web assets are needed.

The host explicitly starts the room from Queue → Wi-Fi room. It binds port 8787 only to the active private IPv4 address on Wi-Fi or Ethernet. It rejects public/cellular-only bindings and does not advertise through a cloud directory. Router client isolation, VPNs, firewalls and IPv6-only networks may prevent connection. The room keeps the screen awake. Backgrounding the app, losing/changing the bound network, restore commit or ViewModel destruction revokes sessions and closes sockets. Rotation retains the room. There is no background room service or automatic restart.

LAN HTTP provides no transport encryption. The host and guest screens explain this and recommend trusted Wi-Fi. Pairing protects application access, not against someone observing traffic on the network. A six-digit SecureRandom code lasts ten minutes. Successful pairing creates a memory-only random 256-bit token, sent only as an HttpOnly/SameSite=Strict cookie, expiring after four hours. There are at most eight sessions; leaving or stopping revokes access. Refreshing the pairing code retains existing guests. Per-peer/global pairing attempt limits and per-session API limits bound casual misuse. This is a private-room protocol, not an internet-facing service.

Exact Host and Origin checks, no CORS, restrictive CSP, no-store responses and text-only DOM insertion constrain browser access. Only same-origin JSON POSTs can pair/reserve/logout. The QR, info endpoint, files and URLs never include a guest token. Responses expose bounded title/artist/format/IDs, singer names, queue and source position; media URIs, lyrics, history, SF2 paths and filesystem contents stay private. Guests have no playback, import, deletion or ordering API.

## Durable reservations

The browser creates a 128-bit random request ID and saves its complete pending payload in localStorage before sending. A lost response, retry or reload sends the same ID and payload. It blocks a second request while one is unresolved. Pending requests from an earlier room are shown for review and never retried automatically into a new room. Browser storage must be available.

All host changes and guest requests enter the ViewModel on Main. Each accepted guest request immediately adds its unique queue entry to the current snapshot, then queues a serialized database operation. Its response waits for a SQLite transaction containing both the queue and a request receipt. Concurrent retries await the same result. Reusing an ID with another payload returns 409. Host edits and later guest requests capture the updated state, preserving both changes.

Failed commits remove the optimistic entry and receipt from memory and return 503. Previously queued snapshots filter failed entry IDs until a persistence barrier passes, so later writes cannot accidentally resurrect them. The client retains the pending request for retry. Receipts are loaded after process startup and retained for 24 hours, capped at 5,000 without evicting newer entries to admit requests. New reservations stop at 200 queued songs. Existing oversized imported queues remain readable and can be reduced by the host.

SQLite schema 3 adds queue singer, current singer and a separate receipt table. Receipts have no foreign key to queue entries: consuming/clearing a queue entry must not invalidate its retry identity. An acknowledged retry after removal returns its original receipt without re-adding the song. This guarantee applies within the retention horizon on the same host installation, not after clearing app data. Receipts are operational state and are excluded from portable backups. Backup format 2 adds singer fields and accepts original format 1 with empty defaults; old app versions reject format 2 explicitly.

## Live views and reconnect

Server-sent events send a complete revisioned state on connection and on change, with periodic keepalives. Reconnecting does not replay individual mutations: it starts with the latest full state, avoiding missed reorder/clear operations. Playback position publishes at most once per source second; library and transport changes publish immediately. Metadata JSON is cached per revision and encoded by HTTP workers. Search returns at most 50 results from the current in-memory library; database paging and larger-catalog benchmarks are a later phase.

The browser is bundled HTML/CSS/JavaScript with no CDN, external fonts or build pipeline. Android owns the service lifecycle; the page reports lost connections and retries event streams while the host remains available. A stopped room requires fresh pairing after restart.

## Validation boundary

Shared tests cover singer validation, request identity and stable queue movement. Android tests cover genuine schema-1/2 migrations, backup compatibility, atomic receipts/rollback, TTL/rate limits, HTTP boundaries, two concurrent guests, durable retries after clear, singer editing, rotation, background stop and continued playback. Two real Chromium contexts connect to the emulator through an explicitly enabled loopback instrumentation fixture and ADB forwarding; production startup never selects that binding. See the [validation report](../android-wifi-validation.md) for measured results and outstanding hardware checks.

References: [NanoHTTPD 2.3.1 source](https://github.com/NanoHttpd/nanohttpd/tree/nanohttpd-project-2.3.1), [ZXing 3.5.4](https://github.com/zxing/zxing/tree/zxing-3.5.4), [Android connectivity monitoring](https://developer.android.com/develop/connectivity/network-ops/reading-network-state).
