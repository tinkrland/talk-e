import { invoke as tauriInvoke } from "@tauri-apps/api/core";

import { mockInvoke } from "./mock";
import type {
  AppStatus,
  BridgeStatus,
  CardInfo,
  MmiPreview,
  PairingOffer,
  ProfileInfo,
  ReaderInfo,
  Settings,
} from "./types";

/// true inside the tauri shell, false in a plain browser tab
export const isTauri = typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;

async function call<T>(command: string, args?: Record<string, unknown>): Promise<T> {
  if (!isTauri) {
    return mockInvoke<T>(command, args);
  }
  return tauriInvoke<T>(command, args);
}

export const api = {
  status: () => call<AppStatus>("app_status"),
  readers: () => call<ReaderInfo[]>("list_readers"),
  card: (reader: string) => call<CardInfo>("read_card", { reader }),
  profiles: (reader: string) => call<ProfileInfo[]>("list_profiles", { reader }),
  download: (input: {
    reader: string;
    activationCode: string;
    confirmCode?: string | null;
    nickname?: string | null;
  }) => call<void>("download_profile", input),
  setEnabled: (reader: string, iccid: string, enabled: boolean) =>
    call<void>("set_profile_enabled", { reader, iccid, enabled }),
  rename: (reader: string, iccid: string, nickname: string) =>
    call<void>("rename_profile", { reader, iccid, nickname }),
  remove: (reader: string, iccid: string) => call<void>("delete_profile", { reader, iccid }),

  bridge: () => call<BridgeStatus>("bridge_status"),
  beginPairing: () => call<PairingOffer>("bridge_begin_pairing"),
  cancelPairing: () => call<void>("bridge_cancel_pairing"),
  unpair: (deviceId: string) => call<void>("bridge_unpair", { deviceId }),
  sendForward: (service: string, number: string, enabled: boolean) =>
    call<void>("bridge_send_forward", { service, number, enabled }),
  mmiPreview: (number: string) => call<MmiPreview[]>("mmi_preview", { number }),

  settings: () => call<Settings>("settings_get"),
  saveSettings: (settings: Settings) => call<Settings>("settings_set", { settings }),
};

/// subscribe to events pushed from rust. no-op in the browser preview.
export async function onBridgeEvent(
  name: "talke://sms" | "talke://call" | "talke://bridge" | "talke://log",
  handler: (payload: unknown) => void,
): Promise<() => void> {
  if (!isTauri) {
    return () => {};
  }
  const { listen } = await import("@tauri-apps/api/event");
  const unlisten = await listen(name, (event) => handler(event.payload));
  return unlisten;
}
