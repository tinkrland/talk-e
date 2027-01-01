// mirrors the serde shapes in src-tauri/src/euicc and src-tauri/src/bridge

export type ReaderInfo = {
  name: string;
  kind: "usb-ccid" | "builtin";
  hasCard: boolean;
};

export type CardInfo = {
  eid: string;
  freeNvramKb: number;
  totalNvramKb: number;
  sasAccreditation: string | null;
  lpacVersion: string;
};

export type ProfileInfo = {
  iccid: string;
  nickname: string | null;
  serviceProvider: string | null;
  profileName: string | null;
  enabled: boolean;
  isTest: boolean;
  class: string;
};

export type PairingOffer = {
  code: string;
  shortCode: string;
  expiresIn: number;
};

export type Peer = {
  deviceId: string;
  deviceName: string;
  fingerprint: string;
  pairedAt: number;
  lastSeen: number | null;
};

export type Nearby = {
  deviceId: string;
  deviceName: string;
  address: string;
  port: number;
};

export type BridgeStatus = {
  running: boolean;
  port: number;
  deviceId: string;
  deviceName: string;
  fingerprint: string;
  pairing: PairingOffer | null;
  peers: Peer[];
  nearby: Nearby[];
  connected: string | null;
};

export type Settings = {
  copyOtp: boolean;
  clearClipboardAfter: number;
  notifySms: boolean;
  notifyCalls: boolean;
};

export type AppStatus = {
  version: string;
  backend: string;
  fallback: boolean;
  protocolVersion: number;
  os: string;
  settings: Settings;
};

export type MmiPreview = {
  service: string;
  label: string;
  enable: string;
  disable: string;
  query: string;
};

export type SmsPayload = {
  sender: string;
  body: string;
  extractedOtp?: string | null;
};

export type CallPayload = {
  state: "ringing" | "offhook" | "idle";
  number?: string | null;
  contact?: string | null;
};

export type SmsEvent = {
  sender: string;
  body: string;
  extractedOtp?: string | null;
  at: number;
  carrier?: string;
  number?: string;
};
