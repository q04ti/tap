# TAP real-device release test matrix

Automated tests, Android lint, APK assembly, signing, and static protocol checks cannot reproduce every phone vendor's NFC, radio, power-management, and carrier-NAT behavior. Run this matrix on at least two physical Android phones before promoting a beta to a public production release.

## Setup

1. Install the signed universal APK on both phones. If v1.7.1 is already installed, confirm v1.8.0 updates it without uninstalling and retains settings/history.
2. Enable NFC, Bluetooth, and Wi-Fi; grant nearby-device, notification, camera, and file permissions when requested.
3. Open **Settings → Compatibility Diagnostics** on both phones and export the redacted report.

## Core transfer matrix

Test a zero-byte text file, photo, video larger than 100 MB, PDF, and a multi-file batch. For every completed case, confirm file names, byte sizes, openability, Activity history, and matching SAS codes.

| Sender | Receiver | Pairing path | Network path | Expected result |
|---|---|---|---|---|
| Phone A | Phone B | Manual code | Same Wi-Fi | Consent, direct transfer, checksum-verified completion |
| Phone B | Phone A | QR code | Same Wi-Fi | Same result with roles reversed |
| Phone A | Phone B | NFC physical tap | Same Wi-Fi | Connection animation on both phones, consent, verified transfer |
| Phone B | Phone A | NFC physical tap | Wi-Fi Direct/offline | Offline fallback connects and transfers |
| Phone A | Phone B | Shared pairing link | Separate Wi-Fi/cellular | WebRTC direct or TURN relay completes |
| Phone B | Phone A | Manual code | Cellular/Wi-Fi | Cross-network transfer completes |

## Lifecycle and failure checks

- Reorder the queue and confirm the receiver gets files in that order.
- Leave a pairing code unused for ten minutes; the countdown must reach zero and reject the stale code.
- Decline a transfer and confirm no file is written.
- Pause/resume, cancel, retry, rotate the screen, background/restore the app, and temporarily disable the active network.
- Lock both phones during an active transfer and verify foreground/background behavior allowed by each vendor.
- Attempt duplicate names, empty files, an inaccessible document URI, and insufficient receiver storage.
- Export Activity CSV and confirm it opens cleanly; share diagnostics and confirm Wi-Fi SSID/local IP are absent.

Record both phone models, Android versions, connection path, result, and the redacted diagnostics reports for every failure.
