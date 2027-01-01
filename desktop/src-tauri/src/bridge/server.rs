//! the websocket side of the phone link.

use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::Message;

use talke_core::crypto::{public_key_from_b64, public_key_to_b64, PairingCode};
use talke_core::protocol::{Envelope, Event, Hello, Welcome};

use super::{now_unix, Bridge};

pub const DEFAULT_PORT: u16 = 47820;

/// the handshake must finish quickly, or a half open connection ties up a task
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(15);

/// bind the phone link and start accepting. falls back to an ephemeral port so
/// a second talk-e instance on the same machine still works.
pub async fn listen(bridge: Arc<Bridge>) -> Result<u16, String> {
    let listener = match TcpListener::bind(("0.0.0.0", DEFAULT_PORT)).await {
        Ok(listener) => listener,
        Err(_) => TcpListener::bind(("0.0.0.0", 0)).await.map_err(|e| format!("cannot bind: {e}"))?,
    };
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    bridge.set_port(port);
    bridge.mark_running();
    bridge.publish_status();

    let accept_bridge = bridge.clone();
    tokio::spawn(async move {
        loop {
            match listener.accept().await {
                Ok((stream, addr)) => {
                    let per_connection = accept_bridge.clone();
                    tokio::spawn(async move {
                        handle(per_connection, stream, addr).await;
                    });
                }
                Err(e) => {
                    accept_bridge.sink.log(&format!("accept failed: {e}"));
                    tokio::time::sleep(Duration::from_millis(250)).await;
                }
            }
        }
    });

    Ok(port)
}

async fn handle(bridge: Arc<Bridge>, stream: TcpStream, addr: SocketAddr) {
    let _ = stream.set_nodelay(true);
    let mut ws = match tokio_tungstenite::accept_async(stream).await {
        Ok(ws) => ws,
        Err(e) => {
            bridge.sink.log(&format!("{addr} is not a websocket: {e}"));
            return;
        }
    };

    let hello = match tokio::time::timeout(HANDSHAKE_TIMEOUT, read_hello(&mut ws)).await {
        Ok(Ok(hello)) => hello,
        Ok(Err(reason)) => {
            bridge.sink.log(&format!("{addr} handshake failed: {reason}"));
            let _ = ws.close(None).await;
            return;
        }
        Err(_) => {
            bridge.sink.log(&format!("{addr} did not say hello in time"));
            let _ = ws.close(None).await;
            return;
        }
    };

    let peer_public = match public_key_from_b64(&hello.public_key) {
        Ok(key) => key,
        Err(e) => {
            bridge.sink.log(&format!("{addr} sent a bad key: {e}"));
            let _ = ws.close(None).await;
            return;
        }
    };

    // the fingerprint is derived, never trusted from the wire
    let derived = PairingCode::of(peer_public).fingerprint();
    if !hello.fingerprint.is_empty() && hello.fingerprint != derived {
        bridge.sink.log(&format!("{addr} fingerprint mismatch, refusing"));
        let _ = ws.close(None).await;
        return;
    }

    if !bridge.authorize(&hello.device_id, &peer_public, &hello.device_name) {
        bridge.sink.log(&format!("{} tried to pair without a matching code", hello.device_name));
        let _ = ws.close(None).await;
        return;
    }

    let session = bridge.session_with(&peer_public, &hello.device_id);
    let welcome = Welcome {
        device_id: bridge.device_id().to_string(),
        device_name: bridge.device_name().to_string(),
        public_key: public_key_to_b64(&bridge.public_key()),
        fingerprint: bridge.fingerprint(),
        session: uuid::Uuid::new_v4().to_string(),
    };
    let welcome_json = match serde_json::to_string(&welcome) {
        Ok(json) => json,
        Err(e) => {
            bridge.sink.log(&format!("cannot build welcome: {e}"));
            return;
        }
    };
    if ws.send(Message::Text(welcome_json)).await.is_err() {
        return;
    }

    let (mut writer, mut reader) = ws.split();
    let (tx, mut rx) = mpsc::unbounded_channel::<Vec<u8>>();
    bridge.register_outbox(&hello.device_id, session.clone(), tx).await;
    bridge.set_connected(Some(hello.device_id.clone()));

    let write_task = tokio::spawn(async move {
        while let Some(frame) = rx.recv().await {
            if writer.send(Message::Binary(frame)).await.is_err() {
                break;
            }
        }
    });

    while let Some(incoming) = reader.next().await {
        match incoming {
            Ok(Message::Binary(frame)) => match session.open_json::<Envelope>(&frame) {
                Ok(envelope) => dispatch(&bridge, envelope).await,
                Err(e) => bridge.sink.log(&format!("dropped a frame: {e}")),
            },
            // plaintext envelopes are a debug affordance only; the phone always
            // seals after the handshake
            Ok(Message::Text(text)) => {
                if let Ok(envelope) = Envelope::from_json(&text) {
                    dispatch(&bridge, envelope).await;
                }
            }
            Ok(Message::Close(_)) => break,
            Ok(Message::Ping(_)) | Ok(Message::Pong(_)) | Ok(Message::Frame(_)) => {}
            Err(e) => {
                bridge.sink.log(&format!("link error: {e}"));
                break;
            }
        }
    }

    bridge.clear_outbox().await;
    bridge.set_connected(None);
    write_task.abort();
}

async fn read_hello<S>(ws: &mut tokio_tungstenite::WebSocketStream<S>) -> Result<Hello, String>
where
    S: tokio::io::AsyncRead + tokio::io::AsyncWrite + Unpin,
{
    loop {
        match ws.next().await {
            Some(Ok(Message::Text(text))) => {
                return serde_json::from_str(&text).map_err(|e| format!("bad hello json: {e}"))
            }
            Some(Ok(Message::Ping(_))) | Some(Ok(Message::Pong(_))) => continue,
            Some(Ok(other)) => return Err(format!("expected hello, got {other:?}")),
            Some(Err(e)) => return Err(e.to_string()),
            None => return Err("connection closed before hello".to_string()),
        }
    }
}

async fn dispatch(bridge: &Arc<Bridge>, envelope: Envelope) {
    bridge.remember_slot(envelope.sim_slot.clone());
    match &envelope.event {
        Event::SmsReceived { .. } => bridge.sink.sms(&envelope),
        Event::CallState { .. } => bridge.sink.call(&envelope),
        Event::Ping => {
            let pong = Envelope::new(
                bridge.device_id().to_string(),
                now_unix(),
                envelope.sim_slot.clone(),
                Event::Pong,
            );
            if let Err(e) = bridge.send(&pong).await {
                bridge.sink.log(&format!("could not answer ping: {e}"));
            }
        }
        _ => {}
    }
}
