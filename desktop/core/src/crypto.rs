//! pairing and frame encryption.
//!
//! no accounts, no server, no ca: a local wifi link that only two devices who
//! physically saw the same qr code (or typed the same 8 character code) can
//! open.
//!
//! * each device generates an x25519 static keypair, stored in the os keychain
//! * the desktop shows `tlk1.<base64 pubkey>.<8 char short code>` as a qr
//! * the phone scans or types the short code, then the two run ecdh
//! * the shared secret is expanded with hkdf-sha256 into a chacha20poly1305 key
//! * every frame after the handshake is `nonce(12) || ciphertext`
//!
//! the short code is the mitm guard for the manual path: it is the first five
//! bytes of the sha-256 of the desktop's public key, so a substituted key shows
//! a different code than the one the user is looking at.

use chacha20poly1305::aead::{Aead, KeyInit};
use chacha20poly1305::{ChaCha20Poly1305, Key, Nonce};
use hkdf::Hkdf;
use rand_core::{OsRng, RngCore};
use sha2::{Digest, Sha256};
use x25519_dalek::{PublicKey, StaticSecret};

use crate::{Error, Result};

const NONCE_LEN: usize = 12;
const PAIR_PREFIX: &str = "tlk1";
const BASE32: &[u8; 32] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

/// a fresh long term identity for one install.
pub struct Identity {
    secret: StaticSecret,
    public: PublicKey,
}

impl Identity {
    pub fn generate() -> Self {
        let secret = StaticSecret::random_from_rng(OsRng);
        let public = PublicKey::from(&secret);
        Self { secret, public }
    }

    /// rebuild from a keychain-stored 32 byte seed
    pub fn from_bytes(bytes: [u8; 32]) -> Self {
        let secret = StaticSecret::from(bytes);
        let public = PublicKey::from(&secret);
        Self { secret, public }
    }

    pub fn seed(&self) -> [u8; 32] {
        self.secret.to_bytes()
    }

    pub fn public_bytes(&self) -> [u8; 32] {
        self.public.to_bytes()
    }

    pub fn pairing_code(&self) -> PairingCode {
        PairingCode::of(self.public_bytes())
    }

    /// derive the session key against a peer's public key. both sides compute
    /// the same value; `salt` sorts the two device ids so order never matters.
    pub fn session(&self, peer: &[u8; 32], our_id: &str, peer_id: &str) -> SessionKey {
        let peer_public = PublicKey::from(*peer);
        let shared = self.secret.diffie_hellman(&peer_public);
        SessionKey::derive(shared.as_bytes(), our_id, peer_id)
    }
}

/// what the qr code carries, and what the 8 character fallback shows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PairingCode {
    public_key: [u8; 32],
    short: String,
}

impl PairingCode {
    pub fn of(public_key: [u8; 32]) -> Self {
        let short = short_code(&public_key);
        Self { public_key, short }
    }

    pub fn encode(&self) -> String {
        format!("{PAIR_PREFIX}.{}.{}", b64(self.public_key), self.short)
    }

    pub fn decode(text: &str) -> Result<Self> {
        let mut parts = text.trim().split('.');
        let prefix = parts.next().unwrap_or_default();
        if prefix != PAIR_PREFIX {
            return Err(Error::Pairing(format!("not a talk-e pairing code: {prefix}")));
        }
        let raw = parts.next().ok_or_else(|| Error::Pairing("missing public key".into()))?;
        let key = unb64(raw)?;
        if key.len() != 32 {
            return Err(Error::Pairing("public key must be 32 bytes".into()));
        }
        let mut public_key = [0u8; 32];
        public_key.copy_from_slice(&key);
        Ok(Self::of(public_key))
    }

    pub fn public_key(&self) -> [u8; 32] {
        self.public_key
    }

    /// uppercase, grouped 4-4 for reading off a screen
    pub fn short(&self) -> String {
        format!("{}-{}", &self.short[..4], &self.short[4..])
    }

    /// the manual path: does this peer key match the code the user saw?
    pub fn matches(&self, peer_key: &[u8; 32]) -> bool {
        short_code(peer_key) == self.short
    }

    pub fn fingerprint(&self) -> String {
        hex(&Sha256::digest(self.public_key)[..8])
    }
}

/// expanded shared secret. cheap to clone, never printed.
#[derive(Clone)]
pub struct SessionKey([u8; 32]);

impl SessionKey {
    fn derive(shared: &[u8; 32], a: &str, b: &str) -> Self {
        let (first, second) = if a <= b { (a, b) } else { (b, a) };
        let salt = format!("talke/{first}/{second}");
        let hk = Hkdf::<Sha256>::new(Some(salt.as_bytes()), shared);
        let mut okm = [0u8; 32];
        hk.expand(b"talke-sync-v1", &mut okm).expect("32 bytes is a valid hkdf length");
        Self(okm)
    }

    /// nonce || ciphertext. fresh nonce every frame, so a replayed frame just
    /// decrypts to an old message rather than breaking the stream.
    pub fn seal(&self, plaintext: &[u8]) -> Result<Vec<u8>> {
        let cipher = ChaCha20Poly1305::new(Key::from_slice(&self.0));
        let mut nonce_bytes = [0u8; NONCE_LEN];
        OsRng.fill_bytes(&mut nonce_bytes);
        let nonce = Nonce::from_slice(&nonce_bytes);
        let ciphertext = cipher.encrypt(nonce, plaintext).map_err(|_| Error::Decrypt)?;
        let mut frame = Vec::with_capacity(NONCE_LEN + ciphertext.len());
        frame.extend_from_slice(&nonce_bytes);
        frame.extend_from_slice(&ciphertext);
        Ok(frame)
    }

    pub fn open(&self, frame: &[u8]) -> Result<Vec<u8>> {
        if frame.len() <= NONCE_LEN {
            return Err(Error::Frame(format!("frame of {} bytes is too short", frame.len())));
        }
        let (nonce_bytes, ciphertext) = frame.split_at(NONCE_LEN);
        let cipher = ChaCha20Poly1305::new(Key::from_slice(&self.0));
        cipher.decrypt(Nonce::from_slice(nonce_bytes), ciphertext).map_err(|_| Error::Decrypt)
    }

    pub fn seal_json<T: serde::Serialize>(&self, value: &T) -> Result<Vec<u8>> {
        let json = serde_json::to_vec(value)?;
        self.seal(&json)
    }

    pub fn open_json<T: serde::de::DeserializeOwned>(&self, frame: &[u8]) -> Result<T> {
        let json = self.open(frame)?;
        Ok(serde_json::from_slice(&json)?)
    }
}

/// first five bytes of sha-256(public key), base32 encoded, 8 characters.
fn short_code(public_key: &[u8; 32]) -> String {
    let digest = Sha256::digest(public_key);
    base32(&digest[..5])
}

fn base32(bytes: &[u8]) -> String {
    let mut out = String::new();
    let mut buffer: u32 = 0;
    let mut bits = 0u8;
    for byte in bytes {
        buffer = (buffer << 8) | *byte as u32;
        bits += 8;
        while bits >= 5 {
            let index = ((buffer >> (bits - 5)) & 0b11111) as usize;
            out.push(BASE32[index] as char);
            bits -= 5;
        }
    }
    if bits > 0 {
        let index = ((buffer << (5 - bits)) & 0b11111) as usize;
        out.push(BASE32[index] as char);
    }
    out
}

/// decode a bare base64 public key, as the android handshake sends it.
pub fn public_key_from_b64(text: &str) -> Result<[u8; 32]> {
    let raw = unb64(text.trim())?;
    if raw.len() != 32 {
        return Err(Error::Pairing(format!("public key must be 32 bytes, got {}", raw.len())));
    }
    let mut key = [0u8; 32];
    key.copy_from_slice(&raw);
    Ok(key)
}

pub fn public_key_to_b64(key: &[u8; 32]) -> String {
    b64(*key)
}

fn b64(bytes: [u8; 32]) -> String {
    use base64::{engine::general_purpose::STANDARD_NO_PAD, Engine};
    STANDARD_NO_PAD.encode(bytes)
}

fn unb64(text: &str) -> Result<Vec<u8>> {
    use base64::{engine::general_purpose::STANDARD_NO_PAD, Engine};
    STANDARD_NO_PAD.decode(text).map_err(|e| Error::Pairing(format!("bad base64: {e}")))
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn both_sides_derive_the_same_key() {
        let desk = Identity::generate();
        let phone = Identity::generate();
        let a = desk.session(&phone.public_bytes(), "desk-id", "phone-id");
        let b = phone.session(&desk.public_bytes(), "phone-id", "desk-id");
        assert_eq!(a.seal(b"hello").unwrap().len(), NONCE_LEN + 5 + 16);
        let frame = a.seal(b"mirror me").unwrap();
        assert_eq!(b.open(&frame).unwrap(), b"mirror me");
    }

    #[test]
    fn third_party_cannot_open() {
        let desk = Identity::generate();
        let phone = Identity::generate();
        let eve = Identity::generate();
        let frame = desk.session(&phone.public_bytes(), "a", "b").seal(b"code 849201").unwrap();
        let wrong = eve.session(&desk.public_bytes(), "c", "a");
        assert!(matches!(wrong.open(&frame), Err(Error::Decrypt)));
    }

    #[test]
    fn frames_are_not_reusable_across_keys() {
        let desk = Identity::generate();
        let phone = Identity::generate();
        let key = desk.session(&phone.public_bytes(), "a", "b");
        assert_ne!(key.seal(b"x").unwrap(), key.seal(b"x").unwrap());
    }

    #[test]
    fn pairing_code_round_trips() {
        let identity = Identity::generate();
        let code = identity.pairing_code();
        let text = code.encode();
        let parsed = PairingCode::decode(&text).unwrap();
        assert_eq!(parsed.public_key(), identity.public_bytes());
        assert!(parsed.matches(&identity.public_bytes()));
        assert_eq!(parsed.short().len(), 9); // 8 chars plus the dash
    }

    #[test]
    fn short_code_rejects_a_swapped_key() {
        let real = Identity::generate().pairing_code();
        let attacker = Identity::generate();
        assert!(!real.matches(&attacker.public_bytes()));
    }

    #[test]
    fn short_code_is_stable_across_builds() {
        // locks the encoding so an upgrade does not orphan paired devices
        assert_eq!(short_code(&[0u8; 32]), "MZUHVLPY");
    }

    #[test]
    fn bare_key_b64_round_trips() {
        let identity = Identity::generate();
        let text = public_key_to_b64(&identity.public_bytes());
        assert_eq!(public_key_from_b64(&text).unwrap(), identity.public_bytes());
        assert!(public_key_from_b64("nope").is_err());
    }

    #[test]
    fn json_frames_round_trip() {
        let desk = Identity::generate();
        let phone = Identity::generate();
        let key = desk.session(&phone.public_bytes(), "a", "b");
        let env = crate::protocol::Envelope::sms(
            "phone",
            1,
            crate::protocol::SimSlot::new(2, "tello", "+15550192834"),
            "+18005550199",
            "your code is 849201",
        );
        let frame = key.seal_json(&env).unwrap();
        let back: crate::protocol::Envelope = key.open_json(&frame).unwrap();
        assert_eq!(back, env);
    }
}
