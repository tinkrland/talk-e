# talk-e desktop

tauri shell for the two desktop jobs in `spec.md` section 3:

1. **esim writer** — write, enable, rename and delete profiles on a talk-e card through any usb-c pc/sc reader.
2. **phone link** — pair with the android app over local wifi, show incoming sms and calls, copy 2fa codes to the clipboard.

no server, no account, no telemetry. the only file it writes is `settings.json` in the app config dir.

## layout

```
desktop/
  core/                     talke-core: platform-free rust, unit tested
    src/protocol.rs         the local p2p json envelope (spec section 4)
    src/otp.rs              2fa extraction and scoring
    src/mmi.rs              gsm forwarding codes, carrier presets
    src/crypto.rs           x25519 pairing, chacha20poly1305 frames
  src/                    react + typescript ui
    lib/ipc.ts              one typed wrapper per tauri command
    lib/mock.ts             in-memory stand-in so `npm run dev` works in a browser
    components/             writer, phone link, forwarding, settings
  src-tauri/              the shell
    src/euicc/              pc/sc reader discovery, lpac backend, demo card
    src/bridge/             websocket server, mdns, pairing state
    src/commands.rs         the invoke surface
    src/state.rs            settings file + tauri event sink
```

the split matters: `euicc/` and `bridge/` know nothing about tauri, `core/` knows nothing about either. only `commands.rs`, `state.rs` and `lib.rs` touch the shell.

## build

```
npm install
npm run dev            # ui only, in a browser, backed by lib/mock.ts
npm run tauri:dev      # the real app
npm run tauri:build    # bundles for the host os
```

prerequisites: rust stable, node 18+, and on linux `libwebkit2gtk-4.1-dev`, `libpcsclite-dev`, `pkg-config`.

## esim backend

`src-tauri/src/euicc/lpac.rs` drives the `lpac` executable over its pc/sc apdu driver. it is looked up as `$TALKE_LPAC_BIN`, then `lpac` on `PATH`.

- install lpac from https://github.com/estkme-group/lpac and make sure its pc/sc driver builds, otherwise nothing will talk to the card.
- when `lpac` is missing the app falls back to an in-memory demo card and says so in the sidebar, instead of pretending a reader is attached.
- `TALKE_MOCK=1` forces the demo card even when lpac is installed.
- reader selection is passed as `LPAC_APDU_PCSC_READER`; some lpac builds ignore it and use the first reader. if you have more than one reader, check the name the ui shows.

the ffi route (`bindgen` against `libeuicc`) is the intended end state, and the `LpacBackend` trait is the seam for it: one impl, no call-site changes.

## phone link

- the desktop is the server on `47820` (falls back to an ephemeral port), advertised over mdns as `_talke-sync._tcp.local.`.
- pairing: the desktop shows `tlk1.<base64 x25519 key>.<8 char code>`. the 8 characters are the first five bytes of sha-256 over the public key, so a substituted key shows a different code. the window is two minutes, one device, and a paired key is remembered.
- after the handshake every frame is `nonce(12) || chacha20poly1305(json)` under an hkdf-sha256 key salted with both device ids.
- sms with a detected code goes to the clipboard and is wiped after 60s (configurable, and only if you have not copied something else since).

## state of the build

done and tested:

- `core/` — 27 unit tests (`cd core && cargo test`), covering the envelope wire shape against the spec example, otp scoring, mmi strings and the pairing/frame crypto.
- `src-tauri/` — `cargo check --all-targets`, `cargo build` and `cargo test --lib` all pass against tauri 2, pcsc, mdns-sd and tokio-tungstenite, on linux with `libwebkit2gtk-4.1-dev` (8 more tests: lpac output parsing, activation-code normalisation).
- ui — `npm run build` passes (`tsc --noEmit` plus a vite build).

not done yet:

- nothing has touched a real card or a real phone. no reader, no euicc, no android device was involved in any of the above.
- `npm run tauri:build` (the bundler) has not been run, only `cargo build`. expect first-run papercuts in the bundle config, not in the code.
- the pairing flow is typed, not scanned: the qr payload is shown as text.

known gaps:

- carrier voicemail deposit numbers are not filled in (`core/src/mmi.rs` presets carry `voicemail_number: None`). they need verifying per carrier rather than guessing.
- the pairing qr is rendered as text, not an image. the phone side needs a real qr encode/decode pass.
- icons are placeholders; run `npm run tauri icon path/to/icon.png` to regenerate the full set.
