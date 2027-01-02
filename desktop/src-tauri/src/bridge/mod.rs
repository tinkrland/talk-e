//! milestone 3: the local phone link (spec sections 2c and 3b).
//!
//! the desktop is the server. the phone finds it over mdns, pairs once with a
//! qr code, and from then on pushes sealed json envelopes at it. there is no
//! relay, no account and no cloud hop: if the two devices are not on the same
//! wifi, nothing works, which is the point.

pub mod discovery;
pub mod server;

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::Serialize;
use talke_core::crypto::{Identity, PairingCode, SessionKey};
use talke_core::protocol::{Envelope, SimSlot};

use crate::euicc::EuiccService;

/// how long a pairing window stays open
pub const PAIRING_TTL: Duration = Duration::from_secs(120);

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Peer {
    pub device_id: String,
    pub device_name: String,
    pub fingerprint: String,
    pub paired_at: i64,
    pub last_seen: Option<i64>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PairingOffer {
    /// the full string to encode in the qr code
    pub code: String,
    /// what the user can read out loud if the camera will not cooperate
    pub short_code: String,
    pub expires_in: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Nearby {
    pub device_id: String,
    pub device_name: String,
    pub address: String,
    pub port: u16,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BridgeStatus {
    pub running: bool,
    pub port: u16,
    pub device_id: String,
    pub device_name: String,
    pub fingerprint: String,
    pub pairing: Option<PairingOffer>,
    pub peers: Vec<Peer>,
    pub nearby: Vec<Nearby>,
    /// device id of the phone that is connected right now
    pub connected: Option<String>,
}

/// what the tauri layer implements so this module stays free of tauri types.
pub trait EventSink: Send + Sync {
    fn sms(&self, envelope: &Envelope);
    fn call(&self, envelope: &Envelope);
    fn status(&self, status: &BridgeStatus);
    fn log(&self, message: &str);
}

struct PairingWindow {
    code: PairingCode,
    opened: Instant,
}

struct Inner {
    pairing: RwLock<Option<PairingWindow>>,
    peers: RwLock<Vec<Peer>>,
    nearby: RwLock<Vec<Nearby>>,
    connected: RwLock<Option<String>>,
    outbox: tokio::sync::Mutex<Option<(String, SessionKey, tokio::sync::mpsc::UnboundedSender<Vec<u8>>)>>,
    /// the sim slot the phone last reported, so desktop-initiated commands can
    /// address the right subscription
    last_slot: RwLock<Option<SimSlot>>,
    port: RwLock<u16>,
    running: AtomicBool,
}

pub struct Bridge {
    identity: Identity,
    device_id: String,
    device_name: String,
    sink: Arc<dyn EventSink>,
    euicc: Arc<EuiccService>,
    inner: Arc<Inner>,
}

impl Bridge {
    pub fn new(device_name: String, sink: Arc<dyn EventSink>, euicc: Arc<EuiccService>) -> Arc<Self> {
        Arc::new(Self {
            identity: Identity::generate(),
            device_id: talke_core::protocol::new_device_id(),
            device_name,
            sink,
            euicc,
            inner: Arc::new(Inner {
                pairing: RwLock::new(None),
                peers: RwLock::new(Vec::new()),
                nearby: RwLock::new(Vec::new()),
                connected: RwLock::new(None),
                outbox: tokio::sync::Mutex::new(None),
                last_slot: RwLock::new(None),
                port: RwLock::new(0),
                running: AtomicBool::new(false),
            }),
        })
    }

    /// write a line to the ui's link log
    pub fn log(&self, message: &str) {
        self.sink.log(message);
    }

    pub fn device_id(&self) -> &str {
        &self.device_id
    }

    pub fn device_name(&self) -> &str {
        &self.device_name
    }

    pub fn fingerprint(&self) -> String {
        self.identity.pairing_code().fingerprint()
    }

    pub fn public_key(&self) -> [u8; 32] {
        self.identity.public_bytes()
    }

    pub fn euicc(&self) -> &Arc<EuiccService> {
        &self.euicc
    }

    pub fn session_with(&self, peer_public: &[u8; 32], peer_id: &str) -> SessionKey {
        self.identity.session(peer_public, &self.device_id, peer_id)
    }

    pub fn status(&self) -> BridgeStatus {
        let pairing = self.inner.pairing.read().ok().and_then(|guard| {
            guard.as_ref().map(|window| {
                let elapsed = window.opened.elapsed();
                let left = PAIRING_TTL.saturating_sub(elapsed).as_secs();
                PairingOffer {
                    code: window.code.encode(),
                    short_code: window.code.short(),
                    expires_in: left,
                }
            })
        });

        BridgeStatus {
            running: self.inner.running.load(Ordering::Relaxed),
            port: self.inner.port.read().map(|p| *p).unwrap_or(0),
            device_id: self.device_id.clone(),
            device_name: self.device_name.clone(),
            fingerprint: self.fingerprint(),
            pairing,
            peers: self.inner.peers.read().map(|p| p.clone()).unwrap_or_default(),
            nearby: self.inner.nearby.read().map(|n| n.clone()).unwrap_or_default(),
            connected: self.inner.connected.read().ok().and_then(|c| c.clone()),
        }
    }

    pub fn publish_status(&self) {
        let status = self.status();
        self.sink.status(&status);
    }

    /// open a two minute window and hand back the qr payload.
    pub fn begin_pairing(&self) -> PairingOffer {
        let code = self.identity.pairing_code();
        let offer = PairingOffer {
            code: code.encode(),
            short_code: code.short(),
            expires_in: PAIRING_TTL.as_secs(),
        };
        if let Ok(mut guard) = self.inner.pairing.write() {
            *guard = Some(PairingWindow { code, opened: Instant::now() });
        }
        self.publish_status();
        offer
    }

    pub fn cancel_pairing(&self) {
        if let Ok(mut guard) = self.inner.pairing.write() {
            *guard = None;
        }
        self.publish_status();
    }

    pub fn pairing_open(&self) -> bool {
        match self.inner.pairing.read() {
            Ok(guard) => match guard.as_ref() {
                Some(window) => window.opened.elapsed() < PAIRING_TTL,
                None => false,
            },
            Err(_) => false,
        }
    }

    /// is this key allowed in? either it matches the open window, or it is a
    /// device we already paired.
    pub fn authorize(&self, peer_id: &str, peer_public: &[u8; 32], peer_name: &str) -> bool {
        let known = self
            .inner
            .peers
            .read()
            .map(|peers| peers.iter().any(|p| p.device_id == peer_id))
            .unwrap_or(false);
        if known {
            self.touch_peer(peer_id);
            return true;
        }

        let matches_window = self
            .inner
            .pairing
            .read()
            .ok()
            .and_then(|guard| {
                guard.as_ref().map(|window| {
                    window.opened.elapsed() < PAIRING_TTL && window.code.matches(peer_public)
                })
            })
            .unwrap_or(false);
        if !matches_window {
            return false;
        }

        if let Ok(mut peers) = self.inner.peers.write() {
            if !peers.iter().any(|p| p.device_id == peer_id) {
                peers.push(Peer {
                    device_id: peer_id.to_string(),
                    device_name: peer_name.to_string(),
                    fingerprint: talke_core::crypto::PairingCode::of(*peer_public).fingerprint(),
                    paired_at: now_unix(),
                    last_seen: Some(now_unix()),
                });
            }
        }
        if let Ok(mut guard) = self.inner.pairing.write() {
            *guard = None;
        }
        self.publish_status();
        true
    }

    pub fn unpair(&self, device_id: &str) {
        if let Ok(mut peers) = self.inner.peers.write() {
            peers.retain(|p| p.device_id != device_id);
        }
        self.publish_status();
    }

    fn touch_peer(&self, device_id: &str) {
        if let Ok(mut peers) = self.inner.peers.write() {
            if let Some(peer) = peers.iter_mut().find(|p| p.device_id == device_id) {
                peer.last_seen = Some(now_unix());
            }
        }
    }

    pub fn set_connected(&self, device_id: Option<String>) {
        if let Ok(mut guard) = self.inner.connected.write() {
            *guard = device_id;
        }
        self.publish_status();
    }

    pub fn set_port(&self, port: u16) {
        if let Ok(mut guard) = self.inner.port.write() {
            *guard = port;
        }
    }

    pub fn mark_running(&self) {
        self.inner.running.store(true, Ordering::Relaxed);
    }

    pub async fn register_outbox(
        &self,
        device_id: &str,
        key: SessionKey,
        sender: tokio::sync::mpsc::UnboundedSender<Vec<u8>>,
    ) {
        let mut guard = self.inner.outbox.lock().await;
        *guard = Some((device_id.to_string(), key, sender));
    }

    pub async fn clear_outbox(&self) {
        let mut guard = self.inner.outbox.lock().await;
        *guard = None;
    }

    /// push an envelope to the connected phone (used by the call pop-up's
    /// "send to voicemail" action).
    pub async fn send(&self, envelope: &Envelope) -> Result<(), String> {
        let guard = self.inner.outbox.lock().await;
        let Some((_, key, sender)) = guard.as_ref() else {
            return Err("no phone is connected".into());
        };
        let frame = key.seal_json(envelope).map_err(|e| e.to_string())?;
        sender.send(frame).map_err(|_| "phone link closed".to_string())
    }

    pub fn remember_slot(&self, slot: SimSlot) {
        if let Ok(mut guard) = self.inner.last_slot.write() {
            *guard = Some(slot);
        }
    }

    pub fn last_slot(&self) -> Option<SimSlot> {
        self.inner.last_slot.read().ok().and_then(|guard| guard.clone())
    }

    pub fn set_nearby(&self, nearby: Vec<Nearby>) {
        if let Ok(mut guard) = self.inner.nearby.write() {
            *guard = nearby;
        }
        self.publish_status();
    }
}

pub fn now_unix() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0)
}
