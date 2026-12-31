# talk-e

a one-time-purchase removable esim card and local-first software suite that lets people in india and southeast asia run real, non-voip international numbers (like +1 or +44) and destination travel esims on phones without built-in esim hardware.

no recurring subscription to talk-e. no download caps. zero cloud servers.

---

## who it's for
1. **solo founders & global agencies (primary):** founders running us llcs, uk ltds, or global businesses from india/sea who need a real, non-voip carrier number (e.g., tello, giffgaff) for stripe, mercury, chase, and irs 2fa without buying a second iphone.
2. **international travelers (secondary):** people traveling abroad who want to load local destination esims onto their existing dual-sim phone instead of paying roaming fees or carrying a second device.
3. **remote western job seekers (tertiary):** candidates applying to us/uk/eu roles who want a local +1/+44 number on their resume to avoid country-code filtering and pay-band anchoring, while taking calls over wi-fi.

---

## the hardware side (what we source & sell)
talk-e is not a chip fab or a telecom carrier. we white-label off-the-shelf industrial smart cards and bundle them for consumers:

* **blank consumer rsp euicc nano-sim:**
  * sourced in bulk (500–1,000 moq at ~$2.50–$3.50/unit) from upstream smart-card factories.
  * carries valid gsma root ci certificates and a real 32-digit eid so carriers treat it identically to an iphone's built-in esim.
  * 512kb–1mb flash memory (holds 10–15 profiles simultaneously) with unrestricted profile downloads/swaps.
  * **factory ara-m hash:** our android app's sha-256 signing certificate hash is burned into the card's ara-m applet during production so our app can write profiles on non-rooted androids.
  * **on-card stk (sim toolkit) menu:** built-in applet allowing users to switch already-loaded profiles on any device (including iphones or basic phones) without needing an app.
* **usb-c ccid smart card reader (bundled in pro kit):**
  * standard off-the-shelf usb-c smart card reader (~$2.20–$3.00 wholesale) that lets users plug the talk-e sim directly into a laptop to load/manage esims.
* **skus & unit economics:**
  * **talk-e card only ($25 / ₹2,099):** euicc card + quick-start guide (~$3.50 landed cogs -> ~85% gross margin).
  * **talk-e pro kit ($39 / ₹3,299):** euicc card + usb-c reader + guide (~$6.50 landed cogs -> ~83% gross margin).

---

## the software side (what we build)
zero backend servers, zero user accounts, zero ongoing cloud burn. everything runs locally on the user's devices:

### 1. talk-e android app (kotlin + jetpack compose + `lpac`)
* **esim profile manager:** wraps the open-source `lpac` c library over android's omapi (`android.se.omapi`) and usb host api to scan qr codes, download, enable/disable, rename, and delete profiles on the card.
* **per-sim call forwarding & voicemail:** uses `telephonymanager.createforsubscriptionid()` bound strictly to the talk-e sim slot to send gsm mmi/ussd commands (`*61*`, `*62*`, `**21*`, `##002#`). fixes budget android skins that hide secondary-sim call settings, plus adds one-tap carrier presets (tello/giffgaff) and a business-hours voicemail scheduler.
* **vowifi readiness monitor:** checks ims registration status (`registration_tech_iwlan`) on the talk-e slot so users know wi-fi calling (or dual-sim backup calling over slot 1 data) is active before making/receiving calls abroad.
* **local p2p sync engine:** uses mdns (`_talke-sync._tcp.local.`) and an encrypted local websocket to mirror incoming +1/+44 sms and call states to the desktop app over home wi-fi.

### 2. talk-e desktop app (tauri / rust + react)
* **usb-c esim provisioner:** talks directly to os pc/sc daemons (winscard, macos cryptotokenkit, linux `pcscd`) via rust `pcsc` + `lpac` bindings. lets laptop-first founders and iphone users load esim profiles onto the talk-e card in seconds.
* **phone link companion:** pairs with the android app via local qr key exchange to display native desktop notifications for incoming +1/+44 sms, auto-copy 2fa otps to the clipboard, and show live caller id alerts.

---

## how it all fits together for the user
1. user buys the talk-e card (or pro kit) once, no subscription to talk-e.
2. user buys any real carrier esim directly (e.g., tello $5/mo for a permanent +1 number, or a travel data esim) and owns their number/portability outright.
3. user loads the esim onto the talk-e card via the android app or desktop usb-c reader, pops it into sim slot 2 alongside their local sim, and uses wi-fi calling + desktop 2fa sync daily.
4.
