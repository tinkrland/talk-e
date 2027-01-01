import { useCallback, useEffect, useState } from "react";

import { ForwardingPanel } from "./components/ForwardingPanel";
import { PhoneLinkPanel } from "./components/PhoneLinkPanel";
import { ReaderPanel } from "./components/ReaderPanel";
import { SettingsPanel } from "./components/SettingsPanel";
import { api, isTauri } from "./lib/ipc";
import type { AppStatus, Settings } from "./lib/types";

type Tab = "writer" | "link" | "forwarding" | "settings";

type Toast = { id: number; kind: "info" | "error"; message: string };

const TABS: Array<{ id: Tab; label: string; hint: string }> = [
  { id: "writer", label: "esim writer", hint: "usb-c reader" },
  { id: "link", label: "phone link", hint: "sms + calls" },
  { id: "forwarding", label: "forwarding", hint: "mmi codes" },
  { id: "settings", label: "settings", hint: "local only" },
];

const DEFAULT_SETTINGS: Settings = {
  copyOtp: true,
  clearClipboardAfter: 60,
  notifySms: true,
  notifyCalls: true,
};

export function App() {
  const [tab, setTab] = useState<Tab>("writer");
  const [status, setStatus] = useState<AppStatus | null>(null);
  const [settings, setSettings] = useState<Settings>(DEFAULT_SETTINGS);
  const [toasts, setToasts] = useState<Toast[]>([]);

  const push = useCallback((kind: Toast["kind"], message: string) => {
    const id = Date.now() + Math.random();
    setToasts((current) => [...current, { id, kind, message }]);
    window.setTimeout(() => {
      setToasts((current) => current.filter((toast) => toast.id !== id));
    }, kind === "error" ? 7000 : 4000);
  }, []);

  const onError = useCallback((message: string) => push("error", message), [push]);
  const onInfo = useCallback((message: string) => push("info", message), [push]);

  useEffect(() => {
    void api
      .status()
      .then((next) => {
        setStatus(next);
        setSettings(next.settings);
      })
      .catch((error) => onError(String(error)));
  }, [onError]);

  return (
    <div className="app">
      <aside className="sidebar">
        <div className="brand">
          <span className="brand-mark">talk·e</span>
          <span className="muted small">desktop {status?.version ?? ""}</span>
        </div>

        <nav>
          {TABS.map((entry) => (
            <button
              key={entry.id}
              className={tab === entry.id ? "nav active" : "nav"}
              onClick={() => setTab(entry.id)}
            >
              <span>{entry.label}</span>
              <span className="muted small">{entry.hint}</span>
            </button>
          ))}
        </nav>

        <div className="sidebar-foot">
          <div className="chip">
            <span className={status && !status.fallback ? "dot on" : "dot warn"} />
            {status?.backend ?? "starting"}
          </div>
          {status?.fallback && (
            <p className="muted small">
              lpac was not found on this machine, so the writer is showing a demo card. install lpac or set
              TALKE_LPAC_BIN.
            </p>
          )}
          {!isTauri && <p className="muted small">browser preview: commands are stubbed in memory.</p>}
        </div>
      </aside>

      <main className="content">
        {tab === "writer" && <ReaderPanel onError={onError} onInfo={onInfo} />}
        {tab === "link" && <PhoneLinkPanel onError={onError} onInfo={onInfo} />}
        {tab === "forwarding" && <ForwardingPanel onError={onError} onInfo={onInfo} />}
        {tab === "settings" && (
          <SettingsPanel status={status} settings={settings} onChange={setSettings} onError={onError} />
        )}
      </main>

      <div className="toasts">
        {toasts.map((toast) => (
          <div key={toast.id} className={`toast ${toast.kind}`}>
            {toast.message}
          </div>
        ))}
      </div>
    </div>
  );
}
