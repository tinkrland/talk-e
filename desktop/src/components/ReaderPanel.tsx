import { useEffect, useState } from "react";

import { api } from "../lib/ipc";
import type { CardInfo, ProfileInfo, ReaderInfo } from "../lib/types";
import { DownloadDialog } from "./DownloadDialog";
import { ProfileTable } from "./ProfileTable";

type Props = {
  onError: (message: string) => void;
  onInfo: (message: string) => void;
};

export function ReaderPanel({ onError, onInfo }: Props) {
  const [readers, setReaders] = useState<ReaderInfo[]>([]);
  const [reader, setReader] = useState<string | null>(null);
  const [card, setCard] = useState<CardInfo | null>(null);
  const [profiles, setProfiles] = useState<ProfileInfo[]>([]);
  const [busy, setBusy] = useState<string | null>(null);
  const [showDownload, setShowDownload] = useState(false);

  async function loadReaders() {
    try {
      const found = await api.readers();
      setReaders(found);
      const withCard = found.find((entry) => entry.hasCard);
      setReader((current) => current ?? withCard?.name ?? found[0]?.name ?? null);
    } catch (error) {
      onError(String(error));
    }
  }

  async function loadCard(target: string) {
    setBusy("reading the card");
    try {
      const [info, list] = await Promise.all([api.card(target), api.profiles(target)]);
      setCard(info);
      setProfiles(list);
    } catch (error) {
      setCard(null);
      setProfiles([]);
      onError(String(error));
    } finally {
      setBusy(null);
    }
  }

  useEffect(() => {
    void loadReaders();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (reader) {
      void loadCard(reader);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [reader]);

  async function refresh(target = reader) {
    if (target) {
      await loadCard(target);
    }
  }

  async function toggle(profile: ProfileInfo) {
    if (!reader) return;
    setBusy(profile.enabled ? "disabling" : "enabling");
    try {
      await api.setEnabled(reader, profile.iccid, !profile.enabled);
      await refresh();
      onInfo(`${profile.nickname ?? profile.iccid} ${profile.enabled ? "disabled" : "enabled"}`);
    } catch (error) {
      onError(String(error));
    } finally {
      setBusy(null);
    }
  }

  async function rename(profile: ProfileInfo) {
    if (!reader) return;
    const next = window.prompt("nickname for this profile", profile.nickname ?? "");
    if (next === null) return;
    try {
      await api.rename(reader, profile.iccid, next.trim());
      await refresh();
    } catch (error) {
      onError(String(error));
    }
  }

  async function remove(profile: ProfileInfo) {
    if (!reader) return;
    const label = profile.nickname ?? profile.iccid;
    if (!window.confirm(`delete ${label} from the card? this cannot be undone.`)) return;
    try {
      await api.remove(reader, profile.iccid);
      await refresh();
      onInfo(`${label} deleted`);
    } catch (error) {
      onError(String(error));
    }
  }

  const usedKb = card ? Math.max(card.totalNvramKb - card.freeNvramKb, 0) : 0;
  const usedPercent = card && card.totalNvramKb > 0 ? Math.round((usedKb / card.totalNvramKb) * 100) : 0;

  return (
    <div className="panel">
      <header className="panel-head">
        <div>
          <h1>esim writer</h1>
          <p className="muted">
            plug the talk-e card into a usb-c reader, or use a laptop slot. profiles are written over pc/sc,
            nothing leaves the machine.
          </p>
        </div>
        <button className="ghost" onClick={() => void loadReaders()}>
          rescan readers
        </button>
      </header>

      <section className="row">
        <label className="field">
          <span>reader</span>
          <select value={reader ?? ""} onChange={(event) => setReader(event.target.value || null)}>
            {readers.length === 0 && <option value="">no readers found</option>}
            {readers.map((entry) => (
              <option key={entry.name} value={entry.name}>
                {entry.name} {entry.hasCard ? "· card" : "· empty"} · {entry.kind}
              </option>
            ))}
          </select>
        </label>
        {card && (
          <div className="card-readout">
            <div>
              <span className="muted">eid</span>
              <code>{card.eid}</code>
            </div>
            <div>
              <span className="muted">nvram</span>
              <div className="meter" title={`${usedKb} of ${card.totalNvramKb} kb used`}>
                <div className="meter-fill" style={{ width: `${usedPercent}%` }} />
              </div>
              <span className="muted small">
                {usedKb}/{card.totalNvramKb} kb
              </span>
            </div>
            <div>
              <span className="muted">lpac</span>
              <code>{card.lpacVersion}</code>
            </div>
          </div>
        )}
      </section>

      <section className="panel-block">
        <div className="panel-block-head">
          <h2>profiles</h2>
          <button
            className="primary"
            disabled={!reader || busy !== null}
            onClick={() => setShowDownload(true)}
          >
            load an esim
          </button>
        </div>
        <ProfileTable
          profiles={profiles}
          busy={busy !== null}
          onToggle={(profile) => void toggle(profile)}
          onRename={(profile) => void rename(profile)}
          onDelete={(profile) => void remove(profile)}
        />
      </section>

      {busy && <p className="status-line">{busy}…</p>}

      {showDownload && reader && (
        <DownloadDialog
          reader={reader}
          onClose={() => setShowDownload(false)}
          onDone={async (nickname) => {
            setShowDownload(false);
            await refresh(reader);
            onInfo(nickname ? `${nickname} is on the card` : "profile downloaded");
          }}
          onError={onError}
        />
      )}
    </div>
  );
}
