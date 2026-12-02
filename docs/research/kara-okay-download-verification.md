# Kara-okay 1.8.0 download-link verification

Checked 4 November 2026, 11:04–11:08 UTC (19:04–19:08 Singapore). This follow-up combines the exact supplied APK's saved static evidence with bounded live HTTP requests. It does not install or execute Kara-okay or download complete song archives.

## Result

The catalog address used by Android is:

`https://assets.psanguan.com/api/manifest`

A plain GET returned **401 Unauthorized**. The APK's `AssetDownloads.fetchManifest$app_release` supplies `X-Kara-Key` and `X-Kara-App` headers, plus an optional renumbering header. A request with the APK's key and application version-code header returned **200 OK**, `application/json`, 779,649 bytes. The key is not reproduced in this report.

The returned JSON has version `91e7a76ff8f84b9b`, build timestamp `2026-10-31T03:54:55.977Z`, and these 75 content items:

| Kind | Items | Declared bytes | Approximate decimal size |
|---|---:|---:|---:|
| Song ZIP packs | 57 | 511,040,762 | 511.0 MB |
| Soundfonts | 4 | 1,940,767,228 | 1.94 GB |
| Background videos | 14 | 143,711,031 | 143.7 MB |
| All listed content variants | 75 | 2,595,519,021 | 2.60 GB |

These are declared download sizes. The song figure is for compressed packs, not installed storage or independently counted songs. Soundfonts include selectable/optional variants; the all-items total is not a minimum first-run requirement. The default Classic bank is declared as 98,574,116 bytes.

All item URLs point to the Cloudflare R2 host `e85fdd0dbc547c063b0a04a9fe2ee9d7.r2.cloudflarestorage.com`, under bucket path `kara-okay-assets`. The URLs contain AWS Signature V4 query parameters with `X-Amz-Expires=86400` (24 hours). In this response they were issued at 10:43:37 UTC on 4 November and expire at 10:43:37 UTC on 5 November. A consumer must obtain fresh signed URLs rather than save one permanent download-all URL.

## Actual asset checks

Exactly three representative signed GET URLs were checked, each using `Range: bytes=0-31` and no catalog key forwarded to the object host:

| Asset key | HTTP | Content-Range | First bytes identify |
|---|---:|---|---|
| `packs-1.8/01-opm-1.zip` | 206 | `bytes 0-31/9903988` | ZIP |
| `soundfonts/generaluser-gs.sf2` | 206 | `bytes 0-31/32319396` | RIFF/SoundFont |
| `videos/nature-01-green-mountains.mp4` | 206 | `bytes 0-31/9676727` | MP4 |

Each returned 32 bytes and advertised byte ranges. Reported object lengths matched the catalog for these three examples. This establishes current reachability and range support for the examples. It does not verify all 75 URLs, whole-file hashes, archive contents, installed storage, playback or SingAlong format compatibility. The three content requests read 96 bytes in total.

## Evidence and limits

- The supplied `C:\Users\ramos\Downloads\Kara-okay-1.8.0.apk` was freshly hashed: `4ee5b5b9d42467bda4dc528c235a66641515cc51c80d76f2182c21fd4a5526cf`. It matches the earlier [Android inspection](kara-okay-1.8.0-android-overview.md).
- Matching static evidence was reused from `kara-okay-1.8.0-android-evidence.zip`: `selected-disassembly/download.AssetDownloads.txt`, `download.HttpFetch.txt`, and `metadata.json`. The catalog method's DEX instruction offsets `0x0004`, `0x0029`, `0x002e`–`0x0032` identify the URL and required headers. This is SDK disassembly evidence, not original Kotlin source.
- Live HTTP observations and the complete returned catalog are retained under `artifacts/kara-download-verification/`: `manifest-check.json` (initial plain request), `manifest-app-check.json`, `manifest-app-response.json`, `catalog-summary.json`, and `asset-range-checks.json`. The successful catalog body's SHA-256 is `68cc63b4dce28a5d8af6d102ea49dfe892d8769cbb4dbc5fef312ed3e645b7de`.
- Reproduction scripts are `artifacts/check-kara-downloads.py`, `summarize-kara-catalog.py`, and `check-kara-asset-ranges.py`. They cap catalog reads at 8 MiB and content reads at 32 bytes per example. API keys and full signed query strings are omitted from this report.
- REA CLI diagnostics found no connected Codex registration and no JADX provider. Matching retained evidence was sufficient; no client configuration or analysis engines were installed/changed. New live HTTP facts are shell observations, not new REA Evidence records.
- The publisher's [public README](https://github.com/PrinceSanguan/KARA-OKAY#why-kara-okay) describes in-app content downloads and playback before the complete download finishes. That supports the intended user flow; the live checks above establish only the bounded network results.

## Implication for SingAlong

The reference uses a catalog API followed by multiple resumable asset downloads. A first-run SingAlong screen could follow that architecture: show packs and space requirements, download a chosen soundfont and song packs, verify each whole-file hash, import metadata, and refresh expired links when resuming. This investigation establishes the reference's address and current behavior; catalog integration, access/distribution arrangements, pack-format support and the landing screen remain separate implementation work.

## Follow-up: requested song-pack download

At the user's subsequent request, all 57 song packs were downloaded on 4 November 2026, completing at 11:19 UTC. The bounded three-file checks above remain the original verification results; this follow-up adds full song-archive verification.

The files are in `artifacts/kara-okay-song-packs/`: 511,040,762 bytes, with all 57 SHA-256 hashes and sizes matching the catalog, no failed or partial files. ZIP metadata lists 47,904 MIDI file entries and 2,157,884,856 uncompressed bytes. The downloader used two simultaneous transfers and completed in 21.130 seconds. Archives were not extracted, individually parsed or imported into SingAlong; soundfonts/videos were outside this download.

Evidence: `artifacts/kara-song-pack-download.log`, `artifacts/kara-okay-song-packs/download-receipt.json`, `SHA256SUMS.txt`, and `catalog-snapshot.json`. The script is `artifacts/download-kara-song-packs.py`.
