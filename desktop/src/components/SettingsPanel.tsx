import { useState } from "react";

import { api } from "../lib/ipc";
import type { AppStatus, Settings } from "../lib/types";

type Props = {
  status: AppStatus | null;
  settings: Settings;
  onChange: (settings: Settings) => void;
  onError: (message: string) => void;
};

export function SettingsPanel({ status, settings, onChange, onError }: Props) {
  const [saving, setSaving] = useState(false);

  async function update(patch: Partial<Settings>) {
    const next = { ...settings, ...patch };
    onChange(next);
    setSaving(true);
    try {
      await api.saveSettings(next);
    } catch (error) {
      onError(String(error));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="panel">
      <header className="panel-head">
        <div>
          <h1>settings</h1>
          <p className="muted">stored as a small json file in the app config dir. nothing syncs anywhere.</p>
        </div>
        {saving && <span className="muted small">saving…</span>}
      </header>

      <section className="panel-block">
        <h2>sms</h2>
        <label className="toggle">
          <input
            type="checkbox"
            checked={settings.copyOtp}
            onChange={(event) => void update({ copyOtp: event.target.checked })}
          />
          <span>copy detected 2fa codes to the clipboard</span>
        </label>
        <label className="toggle">
          <input
            type="checkbox"
            checked={settings.notifySms}
            onChange={(event) => void update({ notifySms: event.target.checked })}
          />
          <span>show a desktop notification for every sms</span>
        </label>
        <label className="field narrow">
          <span>clear the copied code after (seconds, 0 keeps it)</span>
          <input
            type="number"
            min={0}
            max={600}
            value={settings.clearClipboardAfter}
            onChange={(event) => void update({ clearClipboardAfter: Number(event.target.value) })}
          />
        </label>
      </section>

      <section className="panel-block">
        <h2>calls</h2>
        <label className="toggle">
          <input
            type="checkbox"
            checked={settings.notifyCalls}
            onChange={(event) => void update({ notifyCalls: event.target.checked })}
          />
          <span>pop up incoming calls from the talk-e sim</span>
        </label>
      </section>

      <section className="panel-block">
        <h2>about</h2>
        <dl className="about">
          <dt>version</dt>
          <dd>{status?.version ?? "…"}</dd>
          <dt>esim backend</dt>
          <dd>
            {status?.backend ?? "…"}
            {status?.fallback ? " (lpac not found, demo card)" : ""}
          </dd>
          <dt>protocol</dt>
          <dd>v{status?.protocolVersion ?? 1}</dd>
          <dt>platform</dt>
          <dd>{status?.os ?? "…"}</dd>
        </dl>
      </section>
    </div>
  );
}
