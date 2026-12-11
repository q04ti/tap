# TAP UNIVERSAL (v1.8.0) — Secure Multi-File Sharing, Safer Pairing & Transfer Tools

TAP is a minimal, fast, privacy-focused proximity and remote file sharing platform built for Android (optimized for modern Samsung Galaxy devices and compatible down to Android 7.0 / API 24).

**Zero accounts. Zero cloud file storage. Zero tracking. Universal compatibility.**

TAP-to-TAP WebRTC transfers can cross networks. The zero-install browser fallback is a local-network feature and requires the receiver to reach the sender's temporary HTTP server.

---

## 1. Application Details & Deliverables

- **Application Name**: TAP
- **Application ID**: `dev.tap.app`
- **Version**: `1.8.0` (VersionCode: `11`)
- **Min SDK**: API 24 (Android 7.0 Nougat)
- **Compile SDK**: API 36 (Android 16)
- **Target SDK**: API 36
- **Universal Debug APK Location**: `app/build/outputs/apk/debug/app-universal-debug.apk`
- **Release APK Location**: `app/build/outputs/apk/release/` (signed only when release signing variables are supplied)
- **COTURN Deployment Guide**: [`COTURN_DEPLOYMENT.md`](COTURN_DEPLOYMENT.md)
- **GitHub Repository**: [https://github.com/q04ti/tap](https://github.com/q04ti/tap)
- **Latest installable APKs**: [GitHub Releases](https://github.com/q04ti/tap/releases/latest)

---

## 2. NEW in v1.8.0: Safer Pairing, Transfer Planning & Support Tools

- **Reorderable queue**: move staged files up or down to control the transfer sequence.
- **Transfer preflight**: review total size, estimated duration, and warnings for duplicates, empty files, oversized items, or unusually large batches before sending.
- **Expiring pairing sessions**: pairing codes automatically expire after ten minutes and display a live countdown.
- **Native link sharing**: send an active pairing link through Android's system sharesheet.
- **Portable activity records**: export transfer history as a safely escaped CSV file.
- **Privacy-safe diagnostics**: share hardware and feature capability reports with Wi-Fi names and local IP addresses redacted.
- **Improved UI**: clearer queue cards, status hierarchy, Activity totals, diagnostics guidance, spacing, button states, and accessibility labels.

### Previous v1.7.0 reliability and security upgrade

- **Text and clipboard sharing**: create a named `.txt` note or paste clipboard content directly into a transfer without another app.
- **Searchable activity**: search by file, person, or connection method; filter failed/cancelled transfers; and open received files from history.
- **Strict verified delivery**: senders only report success after the receiver verifies and saves every file, with per-file acknowledgements and timeouts.
- **Safe multi-file encryption**: AES-GCM nonces are monotonic across the complete transfer and receivers reject replayed or out-of-order nonces.
- **Hardened network inputs**: signaling, BLE advertisements, manifests, chunk sizes, indexes, totals, file headers, and session IDs are bounded and validated before allocation or storage.
- **Reliable cross-device pairing**: remote and compact BLE session IDs are adopted consistently, while unrelated relay payloads and stale receiver state are rejected.
- **Accurate received history**: Anywhere transfers now record each saved file and its URI, enabling direct open actions after verified receipt.
- **Compact BLE discovery**: nearby advertisements fit Android's legacy 31-byte packet limit for wider device compatibility.

### Previous v1.6.0 workflow upgrade

TAP v1.6.0 completes the everyday sharing workflow while preserving the synchronized NFC connection animation introduced in v1.5.

- **Transfer history and resend**: sent files retain reusable content permissions where Android providers allow it and can be staged again directly from Activity.
- **Favorite and trusted devices**: favorite peers sort first; verified devices can be remembered locally without bypassing the rotating security-code check.
- **Group sharing**: select multiple nearby recipients and send sequentially with per-recipient progress and failure accounting.
- **Pause, resume, retry, and background controls**: the transfer screen and foreground notification expose controls, and failed Anywhere transfers can retry without selecting files again.
- **Browser QR receiving**: staged files can start a token-protected local browser session directly from the picker.
- **Photo and video previews**: inspect staged images and play staged videos before sending.
- **Visibility controls**: choose Everyone, Trusted only, or Hidden; explicit QR/pairing remains available without public nearby advertising.
- **Verified confirmations**: first-time receivers must explicitly confirm that the SAS security codes match before accepting and may pin the peer identity.
- **Adaptive appearance**: System, Light, and Dark themes now drive the full TAP palette, with refined screen transitions.

### 1. True Anywhere File Transfer (Across Any Network)
- **WebRTC DataChannels**: Peer-to-peer encrypted binary data streaming across different networks:
  - Sender on Wi-Fi, receiver on mobile data (4G/5G).
  - Sender on mobile data, receiver on Wi-Fi.
  - Both devices on separate Wi-Fi networks.
  - Both devices on separate cellular networks.
- **STUN / TURN NAT Traversal**: Direct peer-to-peer connection whenever possible. Automatic fallback to COTURN relay servers for symmetric NATs and mobile carriers.
- **Zero Cloud File Storage**: Signaling server and TURN relays only coordinate connection metadata and encrypted packets. Zero file bytes are ever stored on any server.
- **Ephemeral Pairing Codes**: 8-character, 40-bit codes (for example `TAP-7K9M2Q4R`) and share links for remote pairing.
- **Explicit Receiver Consent**: Incoming transfer requests show sender device name, file manifest, total size, and matching 6-digit SAS code. Transfers require explicit user approval.
- **Resumable 64 KB Chunk Streaming**: Backpressure-managed chunk transport with monotonic nonces, pause/resume capability, and streaming SHA-256 verification.
- **Offline Nearby Fallback**: Autonomous Wi-Fi Direct group creation (`WifiP2pManager`) enables transfers even when no cellular or internet connection is available.

### 2. Complete UI/UX Redesign (MetroList Aesthetic)
- **Obsidian Slate & Muted Sage Palette**: High-contrast dark background (`#090A0E`), rich panel tiles (`#13151B`), and crisp lime/sage accents (`#A3E635`).
- **Typography-Led Hierarchy**: Generous whitespace, clean headers, and concise status chips.
- **MetroBottomBar**: 4 focused navigation destinations:
  1. **Share (`HomeScreen`)**: Send files, receive with short code, and view live transfer states.
  2. **Activity (`HistoryScreen`)**: Transfer logs with Sent/Received filters and clear-all action.
  3. **Identity (`ContactCardScreen`)**: Personal digital contact card with field privacy controls.
  4. **Settings (`SettingsScreen`)**: Custom COTURN server setup, signaling preferences, and hardware diagnostics.

### 3. Preserved Features
- **Physical Tap to Share**: Passive HCE Type 4 NFC tag emulation for instant physical phone-to-phone pairing.
- **Zero-Install Web Fallback**: NDEF URI multi-record dispatch allows non-TAP devices (e.g. iPhones) to download shared files in browser.
- **Digital Contact Card**: RFC 2426/6350 vCard generation with field privacy controls.
- **Physical NFC Card Writer**: Encodes external physical NFC cards (NTAG213, NTAG215, NTAG216, Mifare).
- **Universal QR Code**: Scannable with any native iOS or Android camera app.
- **Samsung Quick Share Handoff**: Optional 1-tap delegation to Samsung's native Quick Share activity.

---

## 3. Product Screens & Navigation

1. **Share (`HomeScreen`)**: Central transfer hub with Anywhere Transfer launcher, secure pairing code input, and recent activity preview.
2. **Select Content (`FilePickerScreen`)**: Content staged selector with per-file size preview and one-tap removal.
3. **Transfer Progress (`TransferProgressScreen`)**: Displays real-time progress, speed (MB/s), transport type indicator (`DIRECT P2P` vs `TURN RELAY`), pause/resume, and cancel controls.
4. **Receiver Approval (`ReceiverApprovalScreen`)**: Consent screen showing sender name, file list, total size, and SAS code.
5. **Activity (`HistoryScreen`)**: Transfer log with Sent/Received filtering and SQLite persistence.
6. **Digital Contact Card (`ContactCardScreen`)**: Contact preview, field privacy switches, QR code generator, and physical tag writer trigger.
7. **NFC Card Writer (`NfcCardWriterScreen`)**: Physical tag writer with live capacity audit and write progress.
8. **Settings (`SettingsScreen`)**: COTURN relay configuration, signaling URL settings, and device identity.
9. **Compatibility Diagnostics (`CompatibilityDiagnosticsScreen`)**: Hardware diagnostics auditing NFC, HCE, BLE, Wi-Fi Direct, and Camera.

---

## 4. Hardware & Network Compatibility Matrix

| Recipient Device & Network | Connection Method | Result | Recipient App Required? |
| :--- | :--- | :---: | :---: |
| **Android (Different Wi-Fi / Mobile Data)** | WebRTC Anywhere (STUN/TURN) | **Encrypted Remote Transfer** | Yes (TAP) |
| **Android (Same Wi-Fi / Hotspot)** | Physical Tap to Share (NFC + TCP) | **Instant Transfer with SAS** | Yes (TAP) |
| **Android (Offline, No Internet)** | Autonomous Wi-Fi Direct | **Offline High-Speed Transfer** | Yes (TAP) |
| **Android without TAP (Same Wi-Fi)** | Zero-Install Web Fallback (NFC URI) | **Direct Browser Download** | **NO** |
| **Android without TAP** | Background NFC Contact vCard | **Native "Add to Contacts"** | **NO** |
| **Apple iPhone (Same Local Network)** | Local browser fallback / Contact QR | **Direct Browser Download** | **NO** |
| **Apple iPhone (Physical NFC Tag)** | Tag Written by TAP NFC Writer | **Native iOS Contact Banner** | **NO** |
| **Desktop / Laptop (Same Local Network)** | Local Browser Share | **Direct Browser Download** | **NO** |
| **Samsung Galaxy (One UI 6 - 9.5)** | Quick Share System Handoff | **Native Quick Share Transfer** | **NO** (Quick Share) |

---

## 5. Security & Cryptographic Specifications

1. **End-to-End Encryption**: AES-256-GCM encryption with 96-bit monotonic nonces across all WebRTC DataChannel chunks.
2. **Ephemeral Key Exchange**: Ephemeral ECDH over curve `secp256r1`. Session keys are never reused or persisted.
3. **Short Authentication String (SAS)**: Deterministic 6-digit verification code derived from the exchanged public keys. Users should compare the code on both phones before trusting a transfer.
4. **Streaming SHA-256 Verification**: Pre-computed SHA-256 checksums are validated on-the-fly chunk-by-chunk by the receiver. Corrupt or modified files are immediately destroyed before filesystem commitment.
5. **Zero Server Storage**: Signaling servers and COTURN relays never receive unencrypted file data, and file payloads are never written to server disk.
6. **COTURN Authentication**: Standard TURN REST API dynamic credential derivation (`<timestamp>:<user>` + HMAC-SHA1 signature) prevents credential exposure.

---

## 6. Build and Verification Instructions

### Automated Unit Test Suite
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```
**Results**: **64 unit tests executed, 0 failures, 0 errors**:
- `WebRtcAnywhereTest`: 11 tests (signaling/session validation, bounded manifests and chunk frames, TURN credentials, streaming SHA-256).
- `ProximitySharingTest`: 15 tests (ECDH rotation, SAS matching, AES-GCM nonce/replay checks, handshake validation, SHA-256 integrity, NDEF repository, offer/response round-trip).
- `TapHostApduServiceTest`: 8 tests (ISO 7816-4 APDUs, Select AID, CC file, NDEF file read, proximity payload injection).
- `CapabilitiesTest`: 3 tests (Hardware capability detection).
- `ContactCardTest`: 5 tests (vCard 3.0/4.0 formatting, field privacy filters).
- `TapSecurityTest`: 5 tests (Filename sanitization, MIME validation).
- `TapProtocolTest`: 5 tests (JSON serialization and hostile manifest/chunk rejection).
- `SelectedFileTest`: 2 tests (File sizing and formatting).
- `LocalHttpServerTest`: 2 tests (exact session-token validation and authenticated download-link generation).
- `TapPreferencesRepositoryTest`: 3 tests (favorite-name normalization and nearby visibility policy).
- `BleAdvertisementCodecTest`: 3 tests (legacy-packet sizing, endpoint round-trip, malformed payload rejection).
- `SessionManagerTest`: 2 tests (advertised session adoption and unique BLE-prefix resolution).

### Compiling APKs
```bash
# Build debug APKs
./gradlew assembleDebug

# Build an unsigned release for local verification
./gradlew assembleRelease
```

Release signing is intentionally external to the repository. Set all four variables before a production build:

```bash
export TAP_RELEASE_STORE_FILE=/secure/path/tap-release.jks
export TAP_RELEASE_STORE_PASSWORD='...'
export TAP_RELEASE_KEY_ALIAS='...'
export TAP_RELEASE_KEY_PASSWORD='...'
./gradlew assembleRelease
```

Never commit a keystore or signing password. GitHub tag releases require the equivalent `TAP_RELEASE_*` repository secrets documented in `.github/workflows/release.yml`.

### Production deployment prerequisites

- Configure and test a TURN server for carrier-grade NAT and symmetric NAT fallback; STUN-only connectivity is not universal.
- Host and verify the `tap.dev` App Link (including `/.well-known/assetlinks.json`) before advertising HTTPS share links. The app intentionally uses an unverified link handler until that domain is deployed.
- Replace the default public `ntfy.sh` signaling endpoint with an operated, access-controlled endpoint for production privacy and availability guarantees.
- Create a private release keystore, store it in GitHub Actions secrets, and retain an offline recovery copy. Unsigned release APKs are verification artifacts only and cannot be distributed.
- Run the physical-device matrix below on at least two NFC/HCE-capable Android phones and on separate Wi-Fi/mobile networks before a public release.

---

## 7. Testing Anywhere File Transfer

### Scenario A: Remote Transfer (Sender on 5G, Receiver on Home Wi-Fi)
1. Install `app-universal-debug.apk` on both devices.
2. Ensure Phone A is connected to Mobile Data (Wi-Fi turned off).
3. Ensure Phone B is connected to Home Wi-Fi.
4. **On Phone A (Sender)**:
   - Select files in TAP and tap **"Send Anywhere"**.
   - Note the 8-character code (for example `TAP-7K9M2Q4R`).
5. **On Phone B (Receiver)**:
   - Tap **"Receive"** on the home screen and enter the sender's code.
   - The **Incoming Transfer Request** dialog appears showing Phone A's device name, file count, total size, and 6-digit SAS code.
   - Tap **"Accept"**.
6. Files transfer directly via WebRTC DataChannel (or through COTURN relay if symmetric NAT prevents direct P2P).
7. Receiver validates streaming SHA-256 checksum and saves files to `Download/TAP`.
