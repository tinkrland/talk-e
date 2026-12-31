# talk-e software architecture specification

## 1. system overview & licensing constraint
talk-e consists of two primary software clients that communicate peer-to-peer over local wi-fi (or optional encrypted relay) with zero backend servers:
1. talk-e android app: manages euicc profiles (via omapi / usb ccid), exposes per-sim voicemail & call forwarding controls, and runs a background local p2p bridge.
2. talk-e desktop app (windows/macos/linux): loads esim profiles onto the talk-e sim via a usb-c ccid reader and mirrors sms/2fa codes and call alerts from the android app (similar to microsoft phone link / kde connect).

* open-source license note: upstream openeuicc / easyeuicc is licensed under gpl-3.0, while its underlying lpac c library is lgpl-2.1. if you fork easyeuicc directly, your modified android app source must remain gpl-3.0 compliant. to keep ui and p2p sync modules proprietary, build a clean-room ui in kotlin/compose and dynamically link lpac under lgpl-2.1.

---

## 2. talk-e android app architecture
* tech stack: kotlin, jetpack compose (material 3), coroutines/flow, room (local encrypted db), android telephonymanager & omapi (android.se.omapi), jni binding to lpac.

### module a: euicc lpa engine (`core-euicc`)
* transport layer: implements apduinterface over omapi (seservice) to talk directly to the physical sim slot, plus android usb host api (usbmanager) to talk to external usb-c ccid readers.
* profile operations: wraps lpac c functions (es10x / es9p) to fetch eid, list installed profiles, enable/disable profiles, set nicknames (e.g., "us tello +1"), delete profiles, and download new profiles via `lpa:1$sm-dp+$matchingid` qr scan or manual paste.
* ara-m signature requirement: sign release builds with a dedicated keystore and extract the sha-1 / sha-256 certificate digest to burn into the talk-e sim card's ara-m applet at the factory.

### module b: per-sim call forwarding & voicemail controller (`core-telephony`)
* subscription isolation: uses `subscriptionmanager` to identify the `subscriptionid` matching the talk-e eid/iccid, then instantiates `val tm = telephonymanager.createforsubscriptionid(talkesubid)` so primary local sim settings are never touched.
* supplementary services (mmi / ussd): executes `tm.sendussdrequest(...)` on the talk-e `subid` to toggle:
  * unconditional forwarding: `**21*<number>#` (enable) / `##21#` (disable)
  * forward when unanswered: `*61*<number>#` / `##61#`
  * forward when unreachable: `*62*<number>#` / `##62#`
  * forward when busy: `*67*<number>#` / `##67#`
  * reset all forwarding: `##002#`
* carrier presets & work-hours scheduler: stores json presets for tello, ultra mobile, and giffgaff voicemail numbers and mmi codes. uses `workmanager` / `alarmmanager` to automatically toggle call forwarding to voicemail outside user-defined western work hours.
* vowifi / ims readiness check: queries `imsmanager` / `telephonycallback` to verify whether wi-fi calling (`registration_tech_iwlan`) is active on the talk-e slot and surfaces a 1-tap deep link to `settings.action_wireless_settings`.

### module c: local p2p companion bridge (`core-sync`)
* discovery & pairing: uses android nsd (mdns / zeroconf) (`_talke-sync._tcp.local.`) to auto-discover talk-e desktop on the same lan, paired via qr code scan exchanging an ed25519 / x25519 public key pair.
* encrypted transport: runs a lightweight local websocket / tls server using noise protocol / libsodium encryption.
* sms & call event listeners:
  * `broadcastreceiver` for `telephony.sms.intents.sms_received_action` filtering `subscription == talkesubid`. extracts sender, message body, and regex-parsed 4-8 digit 2fa otps, pushing an instant json payload to desktop.
  * `telephonycallback.callstatelistener` (bound to `talkesubid`) emitting `ringing`, `offhook`, and `idle` events with incoming caller id to desktop.

---

## 3. talk-e desktop app architecture
* architecture rationale: browsers block standard usb ccid smart-card readers (`class 0x0b`) from webusb for security reasons. a native tauri app accesses os pc/sc daemons natively without driver issues.
* tech stack: tauri (rust backend + react/typescript frontend) targeting windows, macos, and linux.

### module a: desktop esim writer (`rust-lpac-pcsc`)
* uses rust's `pcsc` crate (wrapping windows winscard, macos cryptotokenkit/pc/sc, and linux `pcscd`) to communicate with any plug-and-play usb-c ccid smart card reader.
* links `libeuicc` / `lpac` via rust ffi (`bindgen`) to download, enable, rename, or delete esim profiles on the talk-e sim card.

### module b: phone link companion (`rust-lan-bridge`)
* discovers the android device on the local network via `mdns-sd` crate and maintains an encrypted persistent websocket connection.
* 2fa auto-copy & os notifications: displays native os toast notifications for incoming +1/+44 sms and automatically copies detected otp codes to the system clipboard (with a 60-second auto-clear option).
* live call pop-up: shows incoming caller id with quick actions (dismiss, silence, or trigger call forwarding to voicemail via command back to the android app).

---

## 4. local p2p json protocol schema (android <-> desktop)
```json
{
  "version": 1,
  "device_id": "uuid-v4",
  "timestamp": 1767150000,
  "type": "sms_received",
  "sim_slot": {
    "sub_id": 2,
    "carrier": "tello",
    "number": "+15550192834"
  },
  "payload": {
    "sender": "+18005550199",
    "body": "your stripe verification code is 849201.",
    "extracted_otp": "849201"
  }
}
```
# recommended build sequence for ai agents

1. milestone 1 (desktop esim writer): build the tauri + rust pcsc + lpac wrapper first. verify profile listing and downloading using a usb-c smart card reader and a test euicc card.
2. milestone 2 (android lpa + telephony controls): wrap lpac-jni in kotlin/compose (or fork easyeuicc), generate release keystore sha-256 hash, and build the createforsubscriptionid ussd call-forwarding & vowifi status screen.
3. milestone 3 (mdns + encrypted p2p bridge): implement qr-code key exchange and local websocket sync between android and tauri for instant 2fa otp clipboard copy and incoming call alerts.
