import { useEffect, useState } from "react";

import { api, onBridgeEvent } from "../lib/ipc";
import type { BridgeStatus, CallPayload, PairingOffer, SmsEvent } from "../lib/types";
import { SmsFeed } from "./SmsFeed";

type Props = {
  onError: (message: string) => void;
  onInfo: (message: string) => void;
};

export function PhoneLinkPanel({ onError, onInfo }: Props) {
  const [status, setStatus] = useState<BridgeStatus | null>(null);
  const [offer, setOffer] = useState<PairingOffer | null>(null);
  const [sms, setSms] = useState<SmsEvent[]>([]);
  const [call, setCall] = useState<CallPayload | null>(null);
  const [log, setLog] = useState<string[]>([]);

  useEffect(() => {
    void api.bridge().then(setStatus).catch((error) => onError(String(error)));
  }, [onError]);

  useEffect(() => {
    let cancelled = false;
    const unsubscribers: Array<() => void> = [];

    void (async () => {
      const unlistenStatus = await onBridgeEvent("talke://bridge", (payload) => {
        if (!cancelled) setStatus(payload as BridgeStatus);
      });
      const unlistenSms = await onBridgeEvent("talke://sms", (payload) => {
        if (cancelled) return;
        const incoming = payload as SmsEvent;
        setSms((current) => [{ ...incoming, at: Date.now() }, ...current].slice(0, 40));
      });
      const unlistenCall = await onBridgeEvent("talke://call", (payload) => {
        if (!cancelled) setCall(payload as CallPayload);
      });
      const unlistenLog = await onBridgeEvent("talke://log", (payload) => {
        if (!cancelled) setLog((current) => [String(payload), ...current].slice(0, 20));
      });
      unsubscribers.push(unlistenStatus, unlistenSms, unlistenCall, unlistenLog);
    })();

    return () => {
      cancelled = true;
      unsubscribers.forEach((off) => off());
    };
  }, []);

  async function beginPairing() {
    try {
      const next = await api.beginPairing();
      setOffer(next);
      onInfo("pairing window is open for two minutes");
    } catch (error) {
      onError(String(error));
    }
  }

  async function cancelPairing() {
    await api.cancelPairing();
    setOffer(null);
  }

  async function unpair(deviceId: string, name: string) {
    if (!window.confirm(`forget ${name}? you will need to pair again with a new code.`)) return;
    try {
      await api.unpair(deviceId);
      setStatus(await api.bridge());
    } catch (error) {
      onError(String(error));
    }
  }

  const connected = status?.connected ?? null;

  return (
    <div className="panel">
      <header className="panel-head">
        <div>
          <h1>phone link</h1>
          <p className="muted">
            the phone pushes sms and call events over your wifi, sealed with a key the two devices exchanged
            once. no relay, no account.
          </p>
        </div>
        <div className="link-state">
          <span className={connected ? "dot on" : "dot"} />
          {connected ? "phone connected" : status?.running ? "waiting for phone" : "link stopped"}
          {status?.port ? <code className="mono-small">:{status.port}</code> : null}
        </div>
      </header>

      <section className="panel-block">
        <div className="panel-block-head">
          <h2>pair a phone</h2>
          {!offer && (
            <button className="primary" onClick={() => void beginPairing()}>
              show pairing code
            </button>
          )}
        </div>

        {offer ? (
          <div className="pairing">
            <div className="pairing-code">
              <span className="muted small">type this into the talk-e app</span>
              <strong>{offer.shortCode}</strong>
            </div>
            <div className="pairing-qr">
              <span className="muted small">or scan</span>
              <code className="qr-payload">{offer.code}</code>
            </div>
            <div className="pairing-actions">
              <span className="muted small">closes in {offer.expiresIn}s</span>
              <button className="ghost small" onClick={() => void cancelPairing()}>
                close
              </button>
            </div>
          </div>
        ) : (
          <p className="muted">
            open the talk-e app on the phone, choose <em>link this desktop</em>, and either scan the code or
            type the eight characters. the code is a fingerprint of this machine's key, so a swapped key
            shows a different code.
          </p>
        )}
      </section>

      <section className="panel-block">
        <h2>paired devices</h2>
        {(status?.peers.length ?? 0) === 0 ? (
          <p className="empty">no phone paired yet.</p>
        ) : (
          <ul className="peers">
            {status?.peers.map((peer) => (
              <li key={peer.deviceId}>
                <div>
                  <strong>{peer.deviceName}</strong>
                  <span className="muted small"> key {peer.fingerprint}</span>
                </div>
                <div className="peer-actions">
                  <span className={connected === peer.deviceId ? "dot on" : "dot"} />
                  <button
                    className="ghost small danger"
                    onClick={() => void unpair(peer.deviceId, peer.deviceName)}
                  >
                    forget
                  </button>
                </div>
              </li>
            ))}
          </ul>
        )}
        {(status?.nearby.length ?? 0) > 0 && (
          <p className="muted small">
            on this network, not paired: {status?.nearby.map((nearby) => nearby.deviceName).join(", ")}
          </p>
        )}
      </section>

      {call && (
        <section className="panel-block call-banner">
          <div>
            <h2>call {call.state}</h2>
            <p className="muted">{call.contact ?? call.number ?? "unknown number"}</p>
          </div>
          <button className="ghost small" onClick={() => setCall(null)}>
            dismiss
          </button>
        </section>
      )}

      <section className="panel-block">
        <h2>recent sms</h2>
        <SmsFeed messages={sms} />
      </section>

      {log.length > 0 && (
        <details className="log">
          <summary className="muted small">link log</summary>
          <ul>
            {log.map((line, index) => (
              <li key={index} className="mono-small">
                {line}
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  );
}
