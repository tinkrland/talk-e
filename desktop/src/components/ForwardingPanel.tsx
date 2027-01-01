import { useEffect, useState } from "react";

import { api } from "../lib/ipc";
import type { MmiPreview } from "../lib/types";

type Props = {
  onError: (message: string) => void;
  onInfo: (message: string) => void;
};

const PRESETS = [
  { id: "tello", label: "tello (us)", region: "us" },
  { id: "giffgaff", label: "giffgaff (uk)", region: "gb" },
  { id: "ultra_mobile", label: "ultra mobile (us)", region: "us" },
];

export function ForwardingPanel({ onError, onInfo }: Props) {
  const [number, setNumber] = useState("+15550192834");
  const [preview, setPreview] = useState<MmiPreview[]>([]);
  const [preset, setPreset] = useState("tello");

  useEffect(() => {
    void api.mmiPreview(number).then(setPreview).catch((error) => onError(String(error)));
  }, [number, onError]);

  async function send(entry: MmiPreview, enabled: boolean) {
    try {
      await api.sendForward(entry.service, number, enabled);
      onInfo(enabled ? `asked the phone to forward ${entry.label}` : `asked the phone to stop forwarding ${entry.label}`);
    } catch (error) {
      onError(String(error));
    }
  }

  return (
    <div className="panel">
      <header className="panel-head">
        <div>
          <h1>forwarding</h1>
          <p className="muted">
            the phone sends these gsm codes on the talk-e subscription only, so your local sim keeps its own
            settings. the desktop can trigger them remotely when a call comes in.
          </p>
        </div>
      </header>

      <section className="row">
        <label className="field">
          <span>talk-e number</span>
          <input value={number} onChange={(event) => setNumber(event.target.value)} />
        </label>
        <label className="field">
          <span>carrier preset</span>
          <select value={preset} onChange={(event) => setPreset(event.target.value)}>
            {PRESETS.map((entry) => (
              <option key={entry.id} value={entry.id}>
                {entry.label}
              </option>
            ))}
          </select>
        </label>
      </section>

      <p className="muted small">
        voicemail access numbers are carrier specific and not filled in yet, so set them on the phone where
        the carrier's own sms can be checked. the codes below are standard 3gpp mmi strings.
      </p>

      <table className="profiles">
        <thead>
          <tr>
            <th>service</th>
            <th>enable</th>
            <th>disable</th>
            <th>query</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {preview.map((entry) => (
            <tr key={entry.service}>
              <td>{entry.label}</td>
              <td>
                <code className="mono-small">{entry.enable}</code>
              </td>
              <td>
                <code className="mono-small">{entry.disable}</code>
              </td>
              <td>
                <code className="mono-small">{entry.query}</code>
              </td>
              <td className="actions">
                <button className="ghost small" onClick={() => void send(entry, true)}>
                  forward
                </button>
                <button className="ghost small" onClick={() => void send(entry, false)}>
                  stop
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
