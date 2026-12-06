# Pebble Index Trigger (standalone Android BLE trigger app)

日本語版: [README.md](README.md)

An Android app that uses a Pebble Index 01 as a generic button trigger while the
ring stays paired with the official Pebble app on an iPhone (voice memos,
transcription, AI). The Android side does **not** install the official app,
does **not** pair with the ring, and does **not** open a GATT connection —
it only listens to the ring's BLE Advertising.

- No audio is captured on Android; audio stays with the official iPhone app.
- Recognized gestures can be POSTed as JSON to a configurable Webhook URL
  (in test mode nothing is sent).

## How it works

```
TriggerService (Foreground Service: connectedDevice)
  -> IndexBleScanner       screen ON: unfiltered + LOW_LATENCY / screen OFF: mfr 0x0EEA + BALANCED
  -> AdvertisementParser   Manufacturer Data (Company ID 0x0EEA) / 6-byte payload / flags 0x20 = recording state
  -> ButtonStateTracker    OFF->ON = DOWN, ON->OFF = UP (recovers fast multi-clicks via collection-count delta)
  -> GestureRecognizer     SINGLE / DOUBLE / TRIPLE / HOLD / CLICK_THEN_HOLD / EXTRA_LONG_HOLD
  -> GestureDispatcher     test mode: log only / live mode: POST to webhook
```

### Identifying the ring and the payload

- Do **not** filter by service UUID: the service UUID
  `607B5C9B-3700-4E94-F44A-2DF900BCB0C3` is not present in the advertising data.
- The ring is identified by **Manufacturer Data Company ID `0x0EEA`**.
- The payload is 6 bytes: a 4-byte fingerprint, a collection-count / sequence
  byte, and a flags byte.
- Key flag bits: `0x20` = recording state (this is the button signal:
  OFF->ON is DOWN, ON->OFF is UP), `0x40` = needs servicing,
  `0x80` = moving, `0x10` = has debug info, `0x08` = dark.

### Gestures

| Gesture | Meaning | Webhook trigger |
|---|---|---|
| SINGLE | single click | `btn.single` |
| DOUBLE | double click | `btn.double` |
| TRIPLE | triple click | `btn.triple` |
| HOLD_START | hold started (~800 ms) | `btn.hold` |
| HOLD_END | hold released | (not sent) |
| CLICK_THEN_HOLD | click followed by a hold | `btn.click_hold` |
| EXTRA_LONG_HOLD | extra-long hold (~3 s) | `btn.extra_long_hold` |

## Status (as of 2026-12-07)

- Runs as a Foreground Service (type: `connectedDevice`, with a stop action in
  the notification).
- End-to-end verified on a real Android device with **iPhone Bluetooth ON**
  (alongside the official Pebble app): reception, gesture recognition, and live
  webhook POST.
- Uses `BLUETOOTH_SCAN` with `neverForLocation`, so Android 12+ requires no
  location permission and keeps receiving while locked.
- Verified `SINGLE`, `DOUBLE`, `TRIPLE`, `HOLD`, and `EXTRA_LONG_HOLD` on a
  real device (fast multi-clicks without an intervening OFF packet are
  recovered from the collection-count delta).

### Two-stage scanning & screen-off wake

To balance Android's screen-off scanning rules with low-latency detection:

1. **Screen ON**: **unfiltered (`null`) + `LOW_LATENCY`** — avoids hardware
   APCF filter throttling/deduplication so short ~100 ms presses and fast
   multi-clicks are caught reliably.
2. **Screen OFF**: **Manufacturer Data filter (`0x0EEA`, zero mask) +
   `BALANCED`** (with battery usage set to "unrestricted"). On the first press
   detected while off (`flags & 0x20` or the post-release fast advertising
   burst), the service **wakes the screen and vibrates briefly**, switching
   automatically into screen-ON high-accuracy mode (the wake press itself is
   not dispatched to avoid accidental triggers).

## Webhook integration

In live mode, each recognized gesture is POSTed to the configured Webhook URL
as-is — no path is hard-coded; the URL itself is the setting.

To configure: enter your endpoint URL in the app's "Webhook URL" field, save
it, and switch the mode to live. The default value is only an example
placeholder; replace it with your own endpoint.

JSON body:

```json
{"trigger":"btn.single","source":"pebble:remote","gesture":"SINGLE","payload":{"label":"Pebble Index 01 Single (シングル)","deviceName":"Pebble Index 01","deviceProfileId":"pebble:default","rawValue":"single"}}
```

Any JSON-capable endpoint works: your own control server, IFTTT, Home
Assistant, and so on. What a trigger does is decided on the receiving side.

Example: a control server that builds an input ID from `source` + `trigger`
(e.g. `pebble:btn.single`) can map these as observed inputs directly.

## Security notes

- BLE Advertising is an unauthenticated broadcast; any nearby device can
  receive the same signal.
- Do not assign sensitive or privileged operations to ring triggers.
- Add authentication, deduplication, and rate limiting on the webhook
  receiver as needed.

## Known limitations

- Right after a press, while the official iPhone app connects briefly over BLE
  to pull the audio recording, the ring may pause advertising for a few
  seconds; normal reception resumes once the transfer finishes.
- BLE Advertising has no delivery guarantee and can have slight latency. The
  hold (~800 ms) and single-confirm (~900 ms) thresholds are provisional.
- On some OEM Android stacks, another app initiating a background BLE
  connection can temporarily suspend all system BLE scans and fail to resume
  them while the screen is off.

## Build

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

- Android 12+ requires the BLUETOOTH_SCAN runtime permission.
- Package name: `com.pebbleindex.trigger`

## Docs

- [docs/TECHNICAL_NOTES.md](docs/TECHNICAL_NOTES.md) — technical findings from
  on-device measurements (in Japanese).

## License

MIT License — see [LICENSE](LICENSE).
