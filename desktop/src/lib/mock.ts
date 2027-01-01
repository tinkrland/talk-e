// a browser-only stand-in for the rust commands, so `npm run dev` works
// without building the tauri shell. keeps the same shapes as the real backend.

import type {
  AppStatus,
  BridgeStatus,
  MmiPreview,
  PairingOffer,
  ProfileInfo,
  Settings,
} from "./types";

const DEMO_EID = "89049032005008882600033249000011";

let profiles: ProfileInfo[] = [
  {
    iccid: "8901240000000000011",
    nickname: "us tello +1",
    serviceProvider: "tello",
    profileName: "tello us",
    enabled: true,
    isTest: false,
    class: "operational",
  },
  {
    iccid: "8944200000000000022",
    nickname: "uk giffgaff +44",
    serviceProvider: "giffgaff",
    profileName: "giffgaff uk",
    enabled: false,
    isTest: false,
    class: "operational",
  },
  {
    iccid: "8900000000000000033",
    nickname: null,
    serviceProvider: "test lab",
    profileName: "test profile",
    enabled: false,
    isTest: true,
    class: "test",
  },
];

let settings: Settings = {
  copyOtp: true,
  clearClipboardAfter: 60,
  notifySms: true,
  notifyCalls: true,
};

const bridge: BridgeStatus = {
  running: true,
  port: 47820,
  deviceId: "browser-preview",
  deviceName: "browser preview",
  fingerprint: "9f1c2b44a0de7731",
  pairing: null,
  peers: [
    {
      deviceId: "phone-demo",
      deviceName: "liat pixel",
      fingerprint: "0a71be2299cd4411",
      pairedAt: Math.floor(Date.now() / 1000) - 86400,
      lastSeen: Math.floor(Date.now() / 1000) - 120,
    },
  ],
  nearby: [],
  connected: null,
};

const status: AppStatus = {
  version: "0.1.0",
  backend: "mock",
  fallback: false,
  protocolVersion: 1,
  os: "browser",
  settings,
};

const mmiCodes: Array<{ service: string; label: string; code: string }> = [
  { service: "21", label: "all calls", code: "21" },
  { service: "61", label: "when unanswered", code: "61" },
  { service: "62", label: "when unreachable", code: "62" },
  { service: "67", label: "when busy", code: "67" },
];

function preview(number: string): MmiPreview[] {
  const clean = number.replace(/[^\d+]/g, "");
  return mmiCodes.map((entry) => ({
    service: entry.service,
    label: entry.label,
    enable: `**${entry.code}*${clean}#`,
    disable: `##${entry.code}#`,
    query: `*#${entry.code}#`,
  }));
}

export async function mockInvoke<T>(command: string, args?: Record<string, unknown>): Promise<T> {
  const as = <Value,>(value: unknown) => value as Value;
  const wait = () => new Promise((resolve) => setTimeout(resolve, 120));
  await wait();

  switch (command) {
    case "app_status":
      return as(status);
    case "list_readers":
      return as([{ name: "demo reader (browser)", kind: "usb-ccid", hasCard: true }]);
    case "read_card":
      return as({
        eid: DEMO_EID,
        freeNvramKb: 812,
        totalNvramKb: 1024,
        sasAccreditation: "demo",
        lpacVersion: "mock",
      });
    case "list_profiles":
      return as(profiles);
    case "download_profile": {
      const nickname = (args?.nickname as string | null) ?? null;
      const activation = String(args?.activationCode ?? "");
      if (!activation.includes("$")) {
        throw new Error("activation code must look like LPA:1$sm-dp+$matching-id");
      }
      profiles = [
        ...profiles,
        {
          iccid: `890124000000000${100 + profiles.length}`,
          nickname,
          serviceProvider: "downloaded",
          profileName: "new esim",
          enabled: false,
          isTest: false,
          class: "operational",
        },
      ];
      return as(undefined);
    }
    case "set_profile_enabled": {
      const iccid = String(args?.iccid);
      const enabled = Boolean(args?.enabled);
      profiles = profiles.map((profile) =>
        profile.iccid === iccid
          ? { ...profile, enabled }
          : enabled
            ? { ...profile, enabled: false }
            : profile,
      );
      return as(undefined);
    }
    case "rename_profile": {
      const iccid = String(args?.iccid);
      const nickname = String(args?.nickname);
      profiles = profiles.map((profile) =>
        profile.iccid === iccid ? { ...profile, nickname } : profile,
      );
      return as(undefined);
    }
    case "delete_profile": {
      const iccid = String(args?.iccid);
      profiles = profiles.filter((profile) => profile.iccid !== iccid);
      return as(undefined);
    }
    case "bridge_status":
      return as(bridge);
    case "bridge_begin_pairing": {
      const offer: PairingOffer = {
        code: `tlk1.${"A".repeat(43)}.7KQ2M4RX`,
        shortCode: "7KQ2-M4RX",
        expiresIn: 120,
      };
      bridge.pairing = offer;
      return as(offer);
    }
    case "bridge_cancel_pairing":
      bridge.pairing = null;
      return as(undefined);
    case "bridge_unpair":
      bridge.peers = bridge.peers.filter((peer) => peer.deviceId !== args?.deviceId);
      return as(undefined);
    case "bridge_send_forward":
      return as(undefined);
    case "mmi_preview":
      return as(preview(String(args?.number ?? "")));
    case "settings_get":
      return as(settings);
    case "settings_set":
      settings = args?.settings as Settings;
      return as(settings);
    default:
      throw new Error(`command ${command} is not available in the browser preview`);
  }
}
