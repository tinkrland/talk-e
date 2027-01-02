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

## the lpac engine

`core-euicc/src/main/cpp/lpac_jni.cpp` is the jni shim around libeuicc. it is linked, not compiled in: lpac is lgpl-2.1 and `System.loadLibrary` is dynamic linking, so the ui stays free to be proprietary (spec section 1).

lpac asks its host for exactly two things, and both are kotlin:

| lpac wants | talk-e gives it |
| --- | --- |
| `euicc_apdu_interface` (connect, channel, transmit) | `LpacSession` -> `ApduTransport` (omapi or usb ccid) |
| `euicc_http_interface` (one post per es9p step) | `LpacSession` -> `HttpTransport` (okhttp) |

that is why there is no libcurl and no pcsc driver in the apk: the sm-dp+ traffic goes out through the same http client the rest of the app uses, and the card traffic goes out through whichever reader the user picked.

what the shim does:

- `nativeChipInfo` — `es10c_get_eid` plus `es10c_ex_get_euiccinfo2` (free nvram, installed apps, sas accreditation), as json.
- `nativeProfileList` — `es10c_get_profiles_info`, as json. note lpac reports `profileState` and `profileClass` as **strings** (`"enabled"`, `"operational"`), not numbers.
- `nativeProfileDownload` — the sgp.22 sequence: `es10b_get_euicc_challenge_and_info` -> `es9p_initiate_authentication` -> `es10b_authenticate_server` -> `es9p_authenticate_client` -> `es9p_get_bound_profile_package` -> `es10b_load_bound_profile_package`, with `es9p_cancel_session` on any failure so a half-open session does not hold the card.
- `nativeProfileEnable` / `nativeProfileNickname` / `nativeProfileDelete` — the es10c calls, with `refreshFlag = 1` so the card runs its refresh procedure.

failures arrive in kotlin as `IllegalStateException` carrying the step name and the card's own `status.message`; the repository turns that into `LpaResult.Failed` and the ui shows it as-is.

### building it

lpac is a git submodule at `app/third_party/lpac`:

```
git submodule update --init app/third_party/lpac
cd app && ./gradlew :app:assembleDebug
```

`core-euicc/build.gradle.kts` only switches on the cmake build when `third_party/lpac/euicc/euicc.h` exists, so a clone without the submodule still assembles and the app reports `lpac is not built into this apk` instead of failing to link.

needs ndk `27.2.12479018` and cmake `3.31.0` (both declared in the module; lpac wants cmake 3.23 or newer, and the sdk only ships 3.22.1 as the old default). the first configure downloads cjson through lpac's `FetchContent`, so the build machine needs network once.

### the isd-r aid

`ISD_R_AID` in `ApduTransport.kt` is `A0 00 00 05 59 10 10 FF FF FF FF 89 00 00 01 00`, taken from lpac's `euicc.c`. the zeros variant that appears in older gsma test material is not what real cards answer, and selecting it is the fastest way to get a silent failure.

## state of the build

- `./gradlew :app:assembleDebug` passes on api 35 / minSdk 28, **with the native library built**: `liblpac_jni.so` comes out for arm64-v8a, armeabi-v7a and x86_64 and lands in the apk (542 KB for arm64), with all seven `Java_com_talke_euicc_LpacNative_*` entry points exported. debug apk is 71 MB, nothing stripped.
- that build ran on a clean linux vm via `tools/ci.sh`, which installs the jdk, sdk, ndk and cmake, pulls the submodule, and assembles. it is the exact recipe, not a description of one.
- not run on a device yet, and no card has been written. nothing here has touched a real euicc.
- the desktop half of the link has not been paired against this build either; both sides speak the same envelope and the same frame format, but that has only been unit tested on the rust side.

known gaps:

- the pairing screen takes an address and a code but does not yet verify the code locally before connecting. the desktop verifies it during the handshake and refuses a mismatch, so a wrong code fails closed, but the app should check it first for a better error.
- no qr scanner yet, so pairing is typed.
- `SmsRelay` reads the `subscription` intent extra, which is set by aosp but is not public api. it falls back to the stored iccid.
- the work-hours worker toggles unconditional forwarding only; the conditional services are manual.
