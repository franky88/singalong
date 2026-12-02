# Android signed alpha

17 November 2026. This release packages the current Android recording milestone as **0.19.0-alpha.1 (version code 20)**, application ID `com.singalong.app`, minimum API 24, target API 35, ARM64 and x86_64. It uses R8 minification and a dedicated alpha signing identity.

## Signing identity

The RSA-3072 certificate subject is `CN=SingAlong Alpha, OU=Development, O=SingAlong`. Its SHA-256 fingerprint is:

```text
7bf2f5b9b3525d08e770210869499d23d49bc30f41704b2534838b61e0ee8a2a
```

The private PKCS12 keystore is in ignored `work/signing/singalong-alpha.p12`. Its random password is stored in `work/signing/password.dpapi`, encrypted with Windows DPAPI for the current Windows user on this machine. The directory ACL grants only that user access. These files must never be committed, shared with testers, or included in distribution archives. The APK contains the public certificate, not the private key.

Reuse this identity for future alpha upgrades. Do not run `-InitializeKey` again. The signing script refuses to replace existing key material or an existing output APK.

### Portable key backup

The local DPAPI password file alone is not a portable recovery mechanism. From an interactive PowerShell session, export a separate passphrase-protected copy onto secure backup storage:

```powershell
.\tools\backup-android-signing.ps1 -Destination 'E:\SecureBackups\singalong-alpha.p12'
```

Choose a real backup destination and save its passphrase separately in a password manager. The helper reads the passphrase securely and verifies the resulting keystore. A separate-storage backup remains the owner's action; a second file on this computer is not an off-machine backup.

## Rebuild and sign

Use the pinned JDK 17, Android build tools 35.0.0, SDK 35, NDK and CMake described in the README. From the project root:

```powershell
.\gradlew.bat --offline --no-daemon :core:jvmTest :app:lintRelease :app:assembleRelease `
  '-Psingalong.versionCode=20' '-Psingalong.versionName=0.19.0-alpha.1'
.\tools\sign-android-alpha.ps1
python tools/verify-android-package.py artifacts/SingAlong-0.19.0-alpha.1.apk `
  --output artifacts/alpha-0.19.0-package.json
```

The current default debug version is 0.21.0 (22), with Settings, lyric transitions and saved vocal effects. Release properties identify this alpha without rewriting historical builds. Allocate version code **22 or higher** for the next distributed update. Use a fresh output filename when signing a subsequent build.

The signer aligns native libraries to 16 KiB, rejects debuggable APKs, enables APK signature schemes v2/v3 for API 24+, verifies the signature and final ZIP alignment, and writes a SHA-256 sidecar. The package inspector compares every bundled asset with its source and checks all ten native libraries' architecture and ELF load-segment alignment. Build outputs and the R8 mapping remain under ignored `app/build/` and `artifacts/`.

## Installation and upgrade boundary

Install the APK on an empty device/profile or upgrade an app already signed with this certificate. Android will reject an in-place upgrade over the earlier **debug-signed** builds because they use another certificate. Do not uninstall a phone's existing app until its data migration has been reviewed.

For libraries within the portable-backup limits, export and verify a song backup first and separately share any recordings that must be retained. Recordings are excluded from song backups. The full 47,904-song compressed collection exceeds the existing backup limits, and a large SF2 may also exceed the 64 MiB per-bank backup limit. Those installations need a separate migration plan; this release does not claim a tested full-catalog debug-to-alpha phone migration.

The signed 0.11 baseline used for validation is a local qualification fixture re-signed with the new identity. It does not mean an earlier debug installation can accept this release.

## Acceptance evidence

The [signed APK](../artifacts/SingAlong-0.19.0-alpha.1.apk) is **37,249,724 bytes**, SHA-256 `046b49da4b7c191f0f694c5901dce48b1e129bfd2c6d9ef4ecddde09b2209413`. The [checksum sidecar](../artifacts/SingAlong-0.19.0-alpha.1.apk.sha256) can accompany distribution.

All **52 core tests** passed; release lint reports **zero errors and eight existing warnings**. Signature schemes v2/v3, final ZIP alignment, all ten native ELF libraries and all 26 source assets pass verification. [Build log](../artifacts/alpha-0.19.0-build.txt) · [Signature](../artifacts/alpha-0.19.0-signature.txt) · [Package inspection](../artifacts/alpha-0.19.0-package.json)

On the isolated Android 10/API 29 x86_64 emulator, clean installation created schema 9 with both demos. The actual minified release recorded decoded and MIDI backing into stereo 48 kHz WAVs lasting 5.699 and 4.639 seconds, with sample peaks 5,864 and 865. Microphone capture ran with the emulator's silent input; these results demonstrate backing capture and saving, not physical voice quality or latency. The final Android crash buffer is clear. [Qualification report](../artifacts/alpha-0.19.0-qualification/report.json)

A signed 0.11.0 (11) baseline with the same certificate accepted an in-place upgrade to the alpha (20). The copied schema-4 library reached schema 9 with all **47,907 song rows, 172 lyric lines, 671 spans and four history entries** unchanged. All other old columns remain identical except the existing startup promotion of the bundled Basic bank to GeneralUser GS, its one revision increment, and deletion of nine expired retry receipts under their 24-hour retention policy. SQLite integrity and foreign-key checks pass. The source queue was empty, so this fixture does not demonstrate nonempty-queue retention. Original managed catalog files were not copied, so this is database migration evidence rather than full-catalog playback evidence.

The UI runner initially missed the MIDI row while scrolling; corrected scroll steps passed both recording paths without changing the APK. The upgrade comparison then needed its expected bank/receipt maintenance rules made explicit; corrected assertions were rerun on the captured database snapshots and WAVs, and the installed final version and crash buffer were checked through ADB. [Final verification](../artifacts/alpha-0.19.0-final-verification.txt)

The disposable emulator received copies of the library; the original full-library emulator and checkpoints were not changed. It was shut down after qualification. The key-export helper also passed a temporary passphrase-protected export and certificate verification; the temporary test copy was removed. This checks the helper, not an actual off-machine backup.

Physical-phone signed installation/upgrade, physical recording latency/route/storage qualification, and a portable off-machine signing-key backup remain separate gates. The previously deferred two-hour mixed-session soak stays deferred.
