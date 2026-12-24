import type {
  BackupSnapshot,
  CleanupResult,
  ConnectionState,
  GameTurboResult,
  NetworkBoostResult,
  NetworkStatus,
  PingReport,
  RadiographyReport,
  RamBoostResult,
  SecurityFinding,
  SimulationEstimate,
} from "../types/optimizer";

declare global {
  interface Window {
    __TAURI_INTERNALS__?: unknown;
  }
}

export const isTauriRuntime = (): boolean =>
  typeof window !== "undefined" && Boolean(window.__TAURI_INTERNALS__);

async function tauriInvoke<T>(cmd: string, args?: Record<string, unknown>): Promise<T> {
  const { invoke } = await import("@tauri-apps/api/core");
  return invoke<T>(cmd, args);
}

// Friendly label map for common Android packages in Easy Mode
const FRIENDLY_NAMES: Record<string, string> = {
  "com.facebook.katana": "Facebook",
  "com.zhiliaoapp.musically": "TikTok",
  "com.miui.msa.global": "Xiaomi Publicidad (MSA)",
  "com.android.browser": "Mi Browser",
  "com.google.android.gms": "Servicios de Google Play",
  "com.android.systemui": "Interfaz del Sistema",
  "com.instagram.android": "Instagram",
  "com.whatsapp": "WhatsApp",
  "com.miui.home": "Launcher MIUI",
};

export function formatProcessLabel(pkg: string, advanced: boolean): string {
  if (advanced) return pkg;
  return FRIENDLY_NAMES[pkg] ?? pkg.split(".").pop() ?? pkg;
}

// Demo state for interactive browser preview
let demoConnected = false;
let demoRemoved = new Set<string>();
let demoRamAvailable = 1180;
let demoTemp = 40.2;
let demoStorageFree = 4.6;
let demoNetworkStatus: NetworkStatus = {
  privateDnsMode: "opportunistic",
  privateDnsHost: "",
  restrictBackground: false,
  wifiSleepPolicy: "0",
};
let demoBackups: BackupSnapshot[] = [
  {
    id: "bkp_demo_inicial",
    serial: "DEMO-REDMI-N11",
    label: "Respaldo automático inicial",
    createdAt: new Date().toISOString(),
    modifiedPackages: [],
  },
];

const DEMO_REPORT_BASE: RadiographyReport = {
  serial: "DEMO-REDMI-N11",
  brand: "Xiaomi",
  model: "Redmi Note 11",
  androidVersion: "13",
  dbVersion: "2026.12.1",
  lockWarnings: [
    "Operadora detectada (Claro LATAM): apps promocionales de fábrica identificadas.",
  ],
  metrics: {
    ramTotalMb: 4096,
    ramAvailableMb: 1180,
    ramUsedMb: 2916,
    zramTotalMb: 2048,
    storageTotalGb: 64.0,
    storageFreeGb: 4.6,
    batteryLevel: 68,
    temperatureC: 40.2,
    topProcesses: [
      { packageName: "com.facebook.katana", ramMb: 342, isProtected: false },
      { packageName: "com.zhiliaoapp.musically", ramMb: 295, isProtected: false },
      { packageName: "com.android.browser", ramMb: 148, isProtected: false },
      { packageName: "com.miui.msa.global", ramMb: 112, isProtected: false },
      { packageName: "com.google.android.gms", ramMb: 215, isProtected: true },
      { packageName: "com.android.systemui", ramMb: 198, isProtected: true },
    ],
  },
  games: [
    { package: "com.dts.freefireth", name: "Free Fire", icon: "FF" },
    { package: "com.activision.callofduty.shooter", name: "Call of Duty: Mobile", icon: "COD" },
    { package: "com.tencent.ig", name: "PUBG Mobile", icon: "PUBG" },
  ],
  userPackages: [
    "com.dts.freefireth",
    "com.activision.callofduty.shooter",
    "com.tencent.ig",
    "com.facebook.katana",
    "com.zhiliaoapp.musically",
  ],
  apps: [
    {
      package: "com.miui.msa.global",
      label: "Publicidad del sistema Xiaomi (MSA)",
      description: "Muestra anuncios ocultos en carpetas de MIUI y consume RAM constante.",
      level: "green",
      reason: "Basura publicitaria verificada",
      estRamMb: 112,
      estStorageMb: 28,
      liveRamMb: 112,
      isSystem: true,
    },
    {
      package: "com.miui.analytics",
      label: "Telemetría Xiaomi Analytics",
      description: "Envía estadísticas en segundo plano y despierta el procesador.",
      level: "green",
      reason: "Telemetría segura de quitar",
      estRamMb: 68,
      estStorageMb: 18,
      liveRamMb: 68,
      isSystem: true,
    },
    {
      package: "com.miui.videoplayer",
      label: "Mi Video",
      description: "Reproductor pesado con anuncios y notificaciones frecuentes.",
      level: "green",
      reason: "Bloatware de fábrica",
      estRamMb: 94,
      estStorageMb: 145,
      liveRamMb: 94,
      isSystem: true,
    },
    {
      package: "com.android.browser",
      label: "Mi Browser",
      description: "Navegador con noticias y publicidad; Chrome o Brave rinden mejor.",
      level: "green",
      reason: "Bloatware de fábrica",
      estRamMb: 148,
      estStorageMb: 210,
      liveRamMb: 148,
      isSystem: true,
    },
    {
      package: "com.facebook.services",
      label: "Facebook Services + AppManager",
      description: "Servicios de Meta ocultos que siempre arrancan al encender el celular.",
      level: "green",
      reason: "Demonio en segundo plano",
      estRamMb: 120,
      estStorageMb: 65,
      liveRamMb: 120,
      isSystem: true,
    },
    {
      package: "com.xiaomi.mipicks",
      label: "GetApps (Tienda Xiaomi)",
      description: "Tienda alternativa de Xiaomi. Quítala si solo usas Google Play Store.",
      level: "yellow",
      reason: "Opcional según uso",
      estRamMb: 85,
      estStorageMb: 95,
      liveRamMb: 85,
      isSystem: true,
    },
    {
      package: "com.google.android.apps.wellbeing",
      label: "Bienestar Digital",
      description: "Mide el tiempo en cada app constantemente. Quitarlo ahorra batería y CPU.",
      level: "yellow",
      reason: "Opcional según uso",
      estRamMb: 62,
      estStorageMb: 48,
      liveRamMb: 62,
      isSystem: true,
    },
    {
      package: "com.facebook.katana",
      label: "Facebook",
      description: "App de usuario muy pesada en RAM. Recomendado congelar al jugar.",
      level: "yellow",
      reason: "App pesada de usuario",
      estRamMb: 342,
      estStorageMb: 420,
      liveRamMb: 342,
      isSystem: false,
    },
    {
      package: "com.zhiliaoapp.musically",
      label: "TikTok",
      description: "Consume caché y memoria en segundo plano. Ideal pausar en Modo Juego.",
      level: "yellow",
      reason: "App pesada de usuario",
      estRamMb: 295,
      estStorageMb: 380,
      liveRamMb: 295,
      isSystem: false,
    },
    {
      package: "com.android.systemui",
      label: "Interfaz del Sistema (SystemUI)",
      description: "Controla barra de estado, pantalla de bloqueo y botones.",
      level: "red",
      reason: "Componente vital de Android",
      estRamMb: 0,
      estStorageMb: 0,
      liveRamMb: 198,
      isSystem: true,
    },
    {
      package: "com.google.android.gms",
      label: "Servicios de Google Play",
      description: "Necesario para iniciar sesión en juegos, mapas y Play Store.",
      level: "red",
      reason: "Componente vital de Android",
      estRamMb: 0,
      estStorageMb: 0,
      liveRamMb: 215,
      isSystem: true,
    },
    {
      package: "com.miui.home",
      label: "Pantalla de Inicio (Launcher)",
      description: "Escritorio principal del teléfono.",
      level: "red",
      reason: "Launcher activo protegido",
      estRamMb: 0,
      estStorageMb: 0,
      liveRamMb: 110,
      isSystem: true,
    },
  ],
  greenCount: 5,
  yellowCount: 4,
  redCount: 3,
};

export function setDemoConnected(val: boolean) {
  demoConnected = val;
}

export const bridge = {
  async checkConnection(force = false): Promise<ConnectionState> {
    if (isTauriRuntime()) {
      return tauriInvoke<ConnectionState>("cmd_check_connection", { force });
    }
    if (!demoConnected) {
      return {
        status: "disconnected",
        serial: null,
        brand: null,
        model: null,
        androidVersion: null,
        isWireless: false,
        xiaomiSecurityMissing: false,
        lockWarnings: [],
        message: "Conecta el dispositivo por USB o Depuración Inalámbrica.",
      };
    }
    return {
      status: "ready",
      serial: "DEMO-REDMI-N11",
      brand: "Xiaomi",
      model: "Redmi Note 11",
      androidVersion: "13",
      isWireless: false,
      xiaomiSecurityMissing: false,
      lockWarnings: DEMO_REPORT_BASE.lockWarnings,
      message: "TELÉFONO LISTO",
    };
  },

  async wirelessPair(address: string, code: string): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_wireless_pair", { address, code });
    }
    return `Emparejado correctamente con ${address} (código ${code})`;
  },

  async wirelessConnect(address: string): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_wireless_connect", { address });
    }
    demoConnected = true;
    return `Conectado vía Wi-Fi a ${address}`;
  },

  async getRadiography(): Promise<RadiographyReport> {
    if (isTauriRuntime()) {
      return tauriInvoke<RadiographyReport>("cmd_get_radiography");
    }
    const apps = DEMO_REPORT_BASE.apps.filter((a) => !demoRemoved.has(a.package));
    const greenCount = apps.filter((a) => a.level === "green").length;
    const yellowCount = apps.filter((a) => a.level === "yellow" || a.level === "orange").length;
    const redCount = apps.filter((a) => a.level === "red").length;
    const topProcesses = DEMO_REPORT_BASE.metrics.topProcesses.filter(
      (p) => !demoRemoved.has(p.packageName)
    );
    return {
      ...DEMO_REPORT_BASE,
      apps,
      greenCount,
      yellowCount,
      redCount,
      metrics: {
        ...DEMO_REPORT_BASE.metrics,
        ramAvailableMb: demoRamAvailable,
        ramUsedMb: 4096 - demoRamAvailable,
        storageFreeGb: demoStorageFree,
        temperatureC: demoTemp,
        topProcesses,
      },
    };
  },

  async scanSecurity(serial: string): Promise<SecurityFinding[]> {
    if (isTauriRuntime()) {
      return tauriInvoke<SecurityFinding[]>("cmd_scan_security", { serial });
    }
    return [
      {
        package: "com.clean.master.boost.apk",
        installer: "com.whatsapp (APK externo)",
        isSideloaded: true,
        riskLevel: "high",
        dangerousPermissions: [
          "Control de Accesibilidad",
          "Dibujar sobre otras apps",
          "Instalar otras apps",
        ],
        summary:
          "Instalada fuera de Play Store con permisos de accesibilidad e instalación automática.",
      },
      {
        package: "com.free.skins.ff.tool",
        installer: "desconocido",
        isSideloaded: true,
        riskLevel: "high",
        dangerousPermissions: ["Dibujar sobre otras apps", "Leer tus SMS / códigos"],
        summary:
          "App externa con acceso a pantalla superpuesta y lectura de SMS. Riesgo de seguridad.",
      },
    ];
  },

  async simulateCleanup(serial: string, packages: string[]): Promise<SimulationEstimate> {
    if (isTauriRuntime()) {
      return tauriInvoke<SimulationEstimate>("cmd_simulate_cleanup", { serial, packages });
    }
    const selected = DEMO_REPORT_BASE.apps.filter((a) => packages.includes(a.package));
    const blocked = selected.filter((a) => a.level === "red");
    const safe = selected.filter((a) => a.level !== "red");
    return {
      selectedCount: safe.length,
      blockedCount: blocked.length,
      estRamMb: safe.reduce((acc, a) => acc + a.estRamMb, 0),
      estStorageMb: safe.reduce((acc, a) => acc + a.estStorageMb, 0),
      unknownEstimateCount: 0,
      warnings: blocked.map((b) => `BLOQUEADO [${b.package}]: ${b.reason}`),
    };
  },

  async applyCleanup(serial: string, packages: string[]): Promise<CleanupResult> {
    if (isTauriRuntime()) {
      return tauriInvoke<CleanupResult>("cmd_apply_cleanup", { serial, packages });
    }
    const ramBefore = demoRamAvailable;
    const storageBefore = demoStorageFree;
    const tempBefore = demoTemp;

    const safePkgs = packages.filter((p) => {
      const found = DEMO_REPORT_BASE.apps.find((a) => a.package === p);
      return found && found.level !== "red";
    });

    const estRam = safePkgs.reduce((acc, p) => {
      const item = DEMO_REPORT_BASE.apps.find((a) => a.package === p);
      return acc + (item?.estRamMb ?? 50);
    }, 0);

    const estSto = safePkgs.reduce((acc, p) => {
      const item = DEMO_REPORT_BASE.apps.find((a) => a.package === p);
      return acc + (item?.estStorageMb ?? 30);
    }, 0);

    safePkgs.forEach((p) => demoRemoved.add(p));
    demoRamAvailable = Math.min(3400, demoRamAvailable + estRam + 190);
    demoStorageFree = Number((demoStorageFree + estSto / 1024).toFixed(2));
    demoTemp = Number(Math.max(34.5, demoTemp - 2.8).toFixed(1));

    const bkpId = `bkp_${Date.now()}`;
    demoBackups.unshift({
      id: bkpId,
      serial,
      label: "Respaldo automático antes de limpieza",
      createdAt: new Date().toISOString(),
      modifiedPackages: safePkgs,
    });

    return {
      backupId: bkpId,
      removed: safePkgs,
      failed: [],
      ramBeforeMb: ramBefore,
      ramAfterMb: demoRamAvailable,
      ramGainedMb: demoRamAvailable - ramBefore,
      storageBeforeGb: storageBefore,
      storageAfterGb: demoStorageFree,
      tempBeforeC: tempBefore,
      tempAfterC: demoTemp,
    };
  },

  async listBackups(serial: string): Promise<BackupSnapshot[]> {
    if (isTauriRuntime()) {
      return tauriInvoke<BackupSnapshot[]>("cmd_list_backups", { serial });
    }
    return [...demoBackups];
  },

  async restoreBackup(serial: string, backupId: string): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_restore_backup", { serial, backupId });
    }
    demoRemoved.clear();
    demoRamAvailable = 1180;
    demoStorageFree = 4.6;
    demoTemp = 40.2;
    demoNetworkStatus = {
      privateDnsMode: "opportunistic",
      privateDnsHost: "",
      restrictBackground: false,
      wifiSleepPolicy: "0",
    };
    return "Respaldo aplicado: apps, pantalla y configuración de red restauradas.";
  },

  async boostRam(serial: string, targetPackages: string[]): Promise<RamBoostResult> {
    if (isTauriRuntime()) {
      return tauriInvoke<RamBoostResult>("cmd_boost_ram", { serial, targetPackages });
    }
    const before = demoRamAvailable;
    demoRamAvailable = Math.min(3450, demoRamAvailable + 420);
    demoTemp = Number(Math.max(34.0, demoTemp - 1.4).toFixed(1));
    return {
      ramBeforeMb: before,
      ramAfterMb: demoRamAvailable,
      ramGainedMb: demoRamAvailable - before,
      pausedApps: targetPackages,
    };
  },

  async activateGameTurbo(
    serial: string,
    gamePackage: string,
    scalePercent: number,
    pausePackages: string[]
  ): Promise<GameTurboResult> {
    if (isTauriRuntime()) {
      return tauriInvoke<GameTurboResult>("cmd_activate_game_turbo", {
        serial,
        gamePackage,
        scalePercent,
        pausePackages,
      });
    }
    const w = Math.round((1080 * scalePercent) / 100);
    const h = Math.round((2400 * scalePercent) / 100);
    demoRamAvailable = Math.min(3550, demoRamAvailable + 310);
    return {
      active: true,
      gamePackage,
      appliedResolution: scalePercent < 100 ? `${w}x${h} (${scalePercent}%)` : "Nativa",
      compiledGame: true,
      pausedApps: pausePackages,
      backupId: demoBackups[0]?.id ?? "bkp_demo_inicial",
      warnings: [],
    };
  },

  async deactivateGameTurbo(
    serial: string,
    pausedApps: string[],
    backupId?: string
  ): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_deactivate_game_turbo", {
        serial,
        pausedApps,
        backupId,
      });
    }
    return "Pantalla, animaciones y apps en segundo plano restauradas.";
  },

  async getNetworkStatus(serial: string): Promise<NetworkStatus> {
    if (isTauriRuntime()) {
      return tauriInvoke<NetworkStatus>("cmd_get_network_status", { serial });
    }
    return { ...demoNetworkStatus };
  },

  async measurePing(serial: string, targetHost: string): Promise<PingReport> {
    if (isTauriRuntime()) {
      return tauriInvoke<PingReport>("cmd_measure_ping", { serial, targetHost });
    }
    const boosted = demoNetworkStatus.restrictBackground || demoNetworkStatus.privateDnsMode === "hostname";
    const samples = boosted
      ? [28.4, 29.1, 27.9, 28.8, 30.2, 28.6]
      : [46.2, 84.5, 51.0, 112.4, 49.8, 63.1];
    const minMs = Math.min(...samples);
    const maxMs = Math.max(...samples);
    const avgMs = Number((samples.reduce((a, b) => a + b, 0) / samples.length).toFixed(1));
    const jitterMs = boosted ? 0.9 : 29.8;
    return {
      targetHost,
      minMs,
      avgMs,
      maxMs,
      jitterMs,
      packetLossPct: boosted ? 0 : 0,
      samples,
    };
  },

  async applyNetworkBoost(
    serial: string,
    dnsPreset: string,
    gamePackage: string | null,
    restrictBackground: boolean,
    keepWifiAwake: boolean
  ): Promise<NetworkBoostResult> {
    if (isTauriRuntime()) {
      return tauriInvoke<NetworkBoostResult>("cmd_apply_network_boost", {
        serial,
        dnsPreset,
        gamePackage,
        restrictBackground,
        keepWifiAwake,
      });
    }
    const hostMap: Record<string, string> = {
      cloudflare: "1dot1dot1dot1.cloudflare-dns.com",
      adguard: "dns.adguard-dns.com",
      google: "dns.google",
    };
    demoNetworkStatus = {
      privateDnsMode: dnsPreset === "auto" ? "opportunistic" : "hostname",
      privateDnsHost: hostMap[dnsPreset] ?? "",
      restrictBackground,
      wifiSleepPolicy: keepWifiAwake ? "2" : "0",
    };
    return {
      status: { ...demoNetworkStatus },
      whitelistedGame: restrictBackground ? gamePackage : null,
      warnings: [],
      message: "Perfil de red gamer aplicado.",
    };
  },

  async listDisabledApps(serial: string): Promise<string[]> {
    if (isTauriRuntime()) {
      return tauriInvoke<string[]>("cmd_list_disabled_apps", { serial });
    }
    return [...demoRemoved];
  },

  async enableApp(serial: string, pkg: string): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_enable_app", { serial, package: pkg });
    }
    demoRemoved.delete(pkg);
    return `App ${pkg} reactivada.`;
  },

  async saveRemoteRules(rawJson: string): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_save_remote_rules", { rawJson });
    }
    const parsed = JSON.parse(rawJson) as { version?: string };
    return parsed.version ?? "local";
  },

  async resetNetwork(serial: string): Promise<NetworkStatus> {
    if (isTauriRuntime()) {
      return tauriInvoke<NetworkStatus>("cmd_reset_network", { serial });
    }
    demoNetworkStatus = {
      privateDnsMode: "opportunistic",
      privateDnsHost: "",
      restrictBackground: false,
      wifiSleepPolicy: "0",
    };
    return { ...demoNetworkStatus };
  },

  async uninstallRiskyApp(serial: string, pkg: string): Promise<string> {
    if (isTauriRuntime()) {
      return tauriInvoke<string>("cmd_uninstall_risky_app", {
        serial,
        package: pkg,
      });
    }
    demoRemoved.add(pkg);
    return `Success (${pkg} desinstalada)`;
  },
};
