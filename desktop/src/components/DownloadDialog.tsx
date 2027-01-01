import { useState } from "react";

import { api } from "../lib/ipc";

type Props = {
  reader: string;
  onClose: () => void;
  onDone: (nickname: string | null) => void | Promise<void>;
  onError: (message: string) => void;
};

export function DownloadDialog({ reader, onClose, onDone, onError }: Props) {
  const [activationCode, setActivationCode] = useState("");
  const [confirmCode, setConfirmCode] = useState("");
  const [nickname, setNickname] = useState("");
  const [working, setWorking] = useState(false);

  async function submit() {
    setWorking(true);
    try {
      await api.download({
        reader,
        activationCode,
        confirmCode: confirmCode.trim() || null,
        nickname: nickname.trim() || null,
      });
      await onDone(nickname.trim() || null);
    } catch (error) {
      onError(String(error));
      setWorking(false);
    }
  }

  return (
    <div className="scrim" role="dialog" aria-modal="true">
      <div className="dialog">
        <h2>load an esim</h2>
        <p className="muted">
          paste the activation code from your carrier. it looks like{" "}
          <code className="mono-small">LPA:1$sm-dp.example.com$ABC-123</code>. the download runs on the card,
          so keep the reader plugged in.
        </p>

        <label className="field">
          <span>activation code</span>
          <textarea
            rows={2}
            autoFocus
            value={activationCode}
            placeholder="LPA:1$..."
            onChange={(event) => setActivationCode(event.target.value)}
          />
        </label>

        <label className="field">
          <span>confirmation code (only if the carrier gave one)</span>
          <input value={confirmCode} onChange={(event) => setConfirmCode(event.target.value)} />
        </label>

        <label className="field">
          <span>nickname</span>
          <input
            value={nickname}
            placeholder="us tello +1"
            onChange={(event) => setNickname(event.target.value)}
          />
        </label>

        <div className="dialog-actions">
          <button className="ghost" onClick={onClose} disabled={working}>
            cancel
          </button>
          <button className="primary" onClick={() => void submit()} disabled={working || !activationCode.trim()}>
            {working ? "writing to the card…" : "download"}
          </button>
        </div>
      </div>
    </div>
  );
}
