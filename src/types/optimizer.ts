export type SafetyLevel = "green" | "yellow" | "orange" | "red";

export type MascotMood =
  | "waiting"
  | "guiding"
  | "ready"
  | "scanning"
  | "cleaning"
  | "network"
  | "turbo"
  | "celebrating"
  | "alert";

export type AppMode = "easy" | "advanced";

export type ActiveTab =
  | "radiography"
  | "cleaner"
  | "network"
  | "turbo"
  | "security";

export interface ConnectionState {
  status: "disconnected" | "unauthorized" | "offline" | "ready" | "no_adb";
  serial?: string | null;
  brand?: string | null;
  model?: string | null;
  androidVersion?: string | null;
  isWireless: boolean;
  xiaomiSecurityMissing: boolean;
  lockWarnings: string[];
  message: string;
}

export interface ProcessMetric {
  packageName: string;
  ramMb: number;
  isProtected: boolean;
}

export interface LiveMetrics {
  ramTotalMb: number;
  ramAvailableMb: number;
  ramUsedMb: number;
  zramTotalMb: number;
  storageTotalGb: number;
  storageFreeGb: number;
  batteryLevel: number;
  temperatureC: number;
  topProcesses: ProcessMetric[];
}

export interface ClassifiedApp {
  package: string;
  label: string;
  description: string;
  level: SafetyLevel;
  reason: string;
  estRamMb: number;
  estStorageMb: number;
  liveRamMb: number;
  isSystem: boolean;
}

export interface InstalledGame {
  package: string;
  name: string;
  icon: string;
}

export interface RadiographyReport {
  serial: string;
  brand: string;
  model: string;
  androidVersion: string;
  metrics: LiveMetrics;
  apps: ClassifiedApp[];
  games: InstalledGame[];
  userPackages: string[];
  greenCount: number;
  yellowCount: number;
  redCount: number;
  lockWarnings: string[];
  dbVersion: string;
}

export interface SecurityFinding {
  package: string;
  installer: string;
  isSideloaded: boolean;
  riskLevel: "high" | "medium";
  dangerousPermissions: string[];
  summary: string;
}

export interface BackupSnapshot {
  id: string;
  serial: string;
  label: string;
  createdAt: string;
  modifiedPackages: string[];
}

export interface SimulationEstimate {
  selectedCount: number;
  blockedCount: number;
  estRamMb: number;
  estStorageMb: number;
  unknownEstimateCount: number;
  warnings: string[];
}

export interface CleanupResult {
  backupId: string;
  removed: string[];
  failed: string[];
  ramBeforeMb: number;
  ramAfterMb: number;
  ramGainedMb: number;
  storageBeforeGb: number;
  storageAfterGb: number;
  tempBeforeC: number;
  tempAfterC: number;
}

export interface RamBoostResult {
  ramBeforeMb: number;
  ramAfterMb: number;
  ramGainedMb: number;
  pausedApps: string[];
}

export interface GameTurboResult {
  active: boolean;
  gamePackage: string;
  appliedResolution: string;
  compiledGame: boolean;
  pausedApps: string[];
  backupId: string;
  warnings: string[];
}

export interface NetworkStatus {
  privateDnsMode: string;
  privateDnsHost: string;
  restrictBackground: boolean;
  wifiSleepPolicy: string;
}

export interface PingReport {
  targetHost: string;
  minMs: number;
  avgMs: number;
  maxMs: number;
  jitterMs: number;
  packetLossPct: number;
  samples: number[];
}

export interface NetworkBoostResult {
  status: NetworkStatus;
  whitelistedGame?: string | null;
  warnings: string[];
  message: string;
}
