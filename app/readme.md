# talk-e android app

kotlin + jetpack compose, four modules, no backend (spec section 2).

## layout

```
app/
  app/                the compose ui and the manifest
    MainActivity.kt   one activity, four tabs, permission gate
    ui/               theme, view model, screens
  core-euicc/         the lpa engine
    ApduTransport     the seam: omapi or usb ccid
    OmapiTransport    the card in this phone's sim slot
    UsbCcidTransport  a usb-c reader over the usb host api
    LpacNative        the jni shim into libeuicc / lpac
    ActivationCode    LPA:1$... parsing
    EuiccRepository   what the ui calls
  core-telephony/     per-sim telephony
    TalkeSubscription       find the talk-e sub by iccid, never by slot
    CallForwardingController createForSubscriptionId + sendUssdRequest
    MmiCodes                3gpp ts 22.030 strings
    CarrierPresets          tello / giffgaff / ultra mobile
    VoWifiMonitor           iwlan state on the talk-e slot
    WorkHoursScheduler      workmanager nudge to voicemail outside hours
  core-sync/          the local p2p bridge
    SyncProtocol      the json envelope from spec section 4
    OtpExtractor      same scoring as the desktop's rust crate
    Pairing           x25519 + chacha20poly1305 + the 8 char code
    NsdDiscovery      _talke-sync._tcp. on the lan
    SyncClient        okhttp websocket, sealed frames after the handshake
    SyncService       foreground service that keeps the link up
    SmsRelay          sms on the talk-e sub
    CallRelay         call state on the talk-e sub
```

## build

```
cd app
./gradlew :app:assembleDebug
```

requires jdk 17 and the android sdk with platform 35 (write `sdk.dir` into `local.properties`, which is gitignored). the wrapper is committed, so no separate gradle install is needed.

minSdk is 28 because chacha20-poly1305 is a platform cipher from api 28. x25519 comes from bouncycastle, since the platform's `XDH` only exists from api 33.

## the ara-m step, in order

1. generate the release keystore (`keytool -genkeypair ...`), keep it out of git.
2. `./gradlew :app:signingReport` and copy the **sha-256** of the release certificate.
3. send that digest to the card factory so it is burned into the talk-e card's ara-m applet.
4. only then will `OmapiTransport` be allowed to open a logical channel on a stock, non-rooted phone. without it, android refuses the channel and the app says so in plain words.

debug builds cannot write to the card unless the debug certificate's digest is also burned in, which is why `applicationIdSuffix = ".debug"` exists: two installs, two digests.

## the lpac build

`LpacNative` loads `liblpac_jni.so`. the native side is a small jni wrapper around `libeuicc` that implements lpac's apdu callback by calling `ApduBridge.transmit` back into kotlin, so the same lpac code path works over omapi and over a usb-c reader.

that wrapper is **not written yet** and is the main piece of milestone 2:

- vendor `lpac` (lgpl-2.1) as a git submodule or a prebuilt `.so` per abi
- add `externalNativeBuild { cmake { path = "src/main/cpp/CMakeLists.txt" } }`
- expose the six functions declared in `LpacNative`

until then `EuiccRepository` falls back to `StubLpa`, which fails every card call with the reason, so the ui is honest instead of broken.

## state of the build

- `./gradlew :app:assembleDebug` passes on api 35 / minSdk 28 (a 63 MB debug apk, nothing stripped). that covers all four modules and the compose ui.
- not run on a device yet, and no card has been written. the lpac jni wrapper is the next piece of milestone 2.
- the desktop half of the link has not been paired against this build either; both sides speak the same envelope and the same frame format, but that has only been unit tested on the rust side.

known gaps:

- the pairing screen takes an address and a code but does not yet verify the code locally before connecting. the desktop verifies it during the handshake and refuses a mismatch, so a wrong code fails closed, but the app should check it first for a better error.
- no qr scanner yet, so pairing is typed.
- `SmsRelay` reads the `subscription` intent extra, which is set by aosp but is not public api. it falls back to the stored iccid.
- the work-hours worker toggles unconditional forwarding only; the conditional services are manual.
