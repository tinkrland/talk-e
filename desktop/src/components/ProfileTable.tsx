import type { ProfileInfo } from "../lib/types";

type Props = {
  profiles: ProfileInfo[];
  busy: boolean;
  onToggle: (profile: ProfileInfo) => void;
  onRename: (profile: ProfileInfo) => void;
  onDelete: (profile: ProfileInfo) => void;
};

export function ProfileTable({ profiles, busy, onToggle, onRename, onDelete }: Props) {
  if (profiles.length === 0) {
    return (
      <p className="empty">
        nothing on this card yet. load an esim with an activation code from tello, giffgaff or your travel
        carrier.
      </p>
    );
  }

  return (
    <table className="profiles">
      <thead>
        <tr>
          <th>profile</th>
          <th>carrier</th>
          <th>iccid</th>
          <th>state</th>
          <th />
        </tr>
      </thead>
      <tbody>
        {profiles.map((profile) => (
          <tr key={profile.iccid} className={profile.enabled ? "enabled" : undefined}>
            <td>
              <span className="profile-name">{profile.nickname ?? profile.profileName ?? "unnamed"}</span>
              {profile.isTest && <span className="tag">test</span>}
            </td>
            <td className="muted">{profile.serviceProvider ?? "—"}</td>
            <td>
              <code className="mono-small">{profile.iccid}</code>
            </td>
            <td>
              <span className={profile.enabled ? "dot on" : "dot"} />
              {profile.enabled ? "enabled" : "disabled"}
            </td>
            <td className="actions">
              <button className="ghost small" disabled={busy} onClick={() => onToggle(profile)}>
                {profile.enabled ? "disable" : "enable"}
              </button>
              <button className="ghost small" disabled={busy} onClick={() => onRename(profile)}>
                rename
              </button>
              <button className="ghost small danger" disabled={busy} onClick={() => onDelete(profile)}>
                delete
              </button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
