# Changelog

## 1.8.0 — in development

### Added

- Reorderable staged transfer queue with accessible move controls.
- Transfer preflight summary with size, duration estimate, duplicate, empty-file, oversized-file, and large-batch warnings.
- Ten-minute pairing-code expiry with a live countdown and automatic stale-session cleanup.
- Native pairing-link sharing from the active session.
- CSV activity export with spreadsheet-formula injection protection.
- Privacy-redacted device diagnostics reports for support and real-device testing.
- Activity dashboard totals for completed transfers, transferred data, and issues.

### UI and verification

- Refined queue cards, pairing panels, Activity metrics, diagnostics controls, spacing, hierarchy, and accessibility labels while preserving TAP's dark/lime identity.
- 74 JVM unit tests: 0 failures, 0 errors, 0 skipped.
- Android lint and release vital lint: 0 errors.
- Physical NFC/HCE, BLE radio, Wi-Fi Direct, camera, and cross-carrier TURN behavior still require validation on representative real devices.

## 1.7.1 — 2026-12-11

- Replaced rotating CI debug signing with a persistent release certificate.
- Removed the unsafe release fallback that published APKs which could not receive in-place updates.
- Future APK releases now refuse to publish unless stable signing is configured.

## 1.7.0 — 2026-12-10

### Added

- Share typed text or clipboard content as a named text note.
- Search transfer activity by file, peer, or method and filter failed/cancelled items.
- Open verified received files directly from activity history.
- Paste full TAP links or pairing codes into the receive dialog.
- Installable universal preview APK fallback for tagged GitHub releases when production signing secrets are not configured.

### Fixed and hardened

- Made AES-GCM nonces monotonic across every file in a transfer and reject replayed or unexpected nonces.
- Added receiver acknowledgements so senders only complete after every file is verified and saved.
- Bounded and validated relay messages, manifests, file headers, chunk sizes, indexes, totals, BLE payloads, and session IDs.
- Fixed cross-device Anywhere session-ID adoption and compact BLE session-prefix resolution.
- Fixed BLE advertising payloads that exceeded Android's legacy 31-byte limit.
- Reset receiver state between sessions and stopped duplicate discovery collectors.
- Added timeouts and failure propagation for approval, transfer, and verification waits.
- Preserved empty files and replaced unreliable stream-size detection.

### Verification

- 64 JVM unit tests: 0 failures, 0 errors, 0 skipped.
- Android lint: 0 errors.
- Universal and per-ABI debug APKs built successfully.
- Universal and per-ABI unsigned release APKs built successfully.

Physical NFC/HCE, BLE radio behavior, Wi-Fi Direct, camera scanning, and cross-carrier TURN behavior still require a real-device matrix before claiming production certification.

## 1.6.0

- Added resend, favorites, trusted devices, group sharing, pause/resume/retry, browser QR receiving, previews, visibility controls, verified confirmations, and adaptive themes.
