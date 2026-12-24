import { useCallback, useEffect, useRef, useState } from "react";
import { AlertTriangle, BookOpen, RefreshCw } from "lucide-react";
import {
  bridge,
  isTauriRuntime,
  setDemoConnected,
} from "./services/bridge";
import { REMOTE_RULES_URL } from "./data/bloatwareDb";
import type {
  ActiveTab,
  AppMode,
  BackupSnapshot,
  CleanupResult,
  ConnectionState,
  GameTurboResult,
  MascotMood,
  NetworkStatus,
  PingReport,
  RadiographyReport,
  SecurityFinding,
  SimulationEstimate,
} from "./types/optimizer";
import { ConnectionScreen } from "./components/ConnectionScreen";
import { SidebarNav } from "./components/SidebarNav";
import { MascotGuide } from "./components/MascotGuide";
import { RadiographyDashboard } from "./components/RadiographyDashboard";
import { TrafficLightCleaner } from "./components/TrafficLightCleaner";
import { NetworkOptimizer } from "./components/NetworkOptimizer";
import { SecurityScanner } from "./components/SecurityScanner";
import { GameTurboMode } from "./components/GameTurboMode";
import { ShareResultModal } from "./components/ShareResultModal";
import { GuideModal } from "./components/GuideModal";

export function App() {
  const [connection, setConnection] = useState<ConnectionState>({
    status: "disconnected",
    isWireless: false,
    xiaomiSecurityMissing: false,
    lockWarnings: [],
    message: "Buscando dispositivo Android...",
  });
  const [isDemo, setIsDemo] = useState(false);
  const [appMode, setAppMode] = useState<AppMode>("easy");
  const [activeTab, setActiveTab] = useState<ActiveTab>("radiography");

  const [report, setReport] = useState<RadiographyReport | null>(null);
  const [backups, setBackups] = useState<BackupSnapshot[]>([]);
  const [disabledApps, setDisabledApps] = useState<string[]>([]);
  const [securityFindings, setSecurityFindings] = useState<SecurityFinding[]>([]);
  const [simulation, setSimulation] = useState<SimulationEstimate | null>(null);
  const [cleanupResult, setCleanupResult] = useState<CleanupResult | null>(null);
  const [turboState, setTurboState] = useState<GameTurboResult | null>(null);
  const [networkStatus, setNetworkStatus] = useState<NetworkStatus>({
    privateDnsMode: "opportunistic",
    privateDnsHost: "",
    restrictBackground: false,
    wifiSleepPolicy: "0",
  });
  const [pingReport, setPingReport] = useState<PingReport | null>(null);

  const [selectedGame, setSelectedGame] = useState("");
  const [rulesVersion, setRulesVersion] = useState("2026.12.1");

  const [busy, setBusy] = useState(false);
  const [scanningSec, setScanningSec] = useState(false);
  const [measuringPing, setMeasuringPing] = useState(false);
  const [restoring, setRestoring] = useState(false);
  const [showGuide, setShowGuide] = useState(false);
  const [toast, setToast] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const reportRef = useRef<RadiographyReport | null>(null);
  const isDemoRef = useRef(false);
  const selectedGameRef = useRef("");
  const loadingRef = useRef(false);

  reportRef.current = report;
  isDemoRef.current = isDemo;
  selectedGameRef.current = selectedGame;

  const showToast = useCallback((msg: string) => {
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
    }
    setToast(msg);
    toastTimerRef.current = window.setTimeout(() => {
      setToast(null);
      toastTimerRef.current = null;
    }, 6000);
  }, []);

  const loadDeviceData = useCallback(async () => {
    if (loadingRef.current) return;
    loadingRef.current = true;
    try {
      const rep = await bridge.getRadiography();
      setReport(rep);
      setRulesVersion(rep.dbVersion);
      if (!selectedGameRef.current && rep.games.length > 0) {
        setSelectedGame(rep.games[0].package);
      }
      const [bkp, disabled, net] = await Promise.all([
        bridge.listBackups(rep.serial),
        bridge.listDisabledApps(rep.serial).catch(() => [] as string[]),
        bridge.getNetworkStatus(rep.serial),
      ]);
      setBackups(bkp);
      setDisabledApps(disabled);
      setNetworkStatus(net);
    } catch (e) {
      showToast(String(e));
    } finally {
      loadingRef.current = false;
    }
  }, [showToast]);

  const pollConnection = useCallback(
    async (force = false) => {
      try {
        const state = await bridge.checkConnection(force);
        setConnection(state);
        if (state.status === "ready" && (!reportRef.current || force)) {
          await loadDeviceData();
          if (state.serial) {
            bridge
              .scanSecurity(state.serial)
              .then(setSecurityFindings)
              .catch(() => {});
          }
        } else if (state.status !== "ready" && reportRef.current && !isDemoRef.current) {
          setReport(null);
          setTurboState(null);
          setDisabledApps([]);
          setSecurityFindings([]);
          setPingReport(null);
        }
      } catch (e) {
        showToast(String(e));
      }
    },
    [loadDeviceData, showToast]
  );

  useEffect(() => {
    if (
      !isTauriRuntime() &&
      typeof window !== "undefined" &&
      window.location.search.includes("demo=1")
    ) {
      setDemoConnected(true);
      setIsDemo(true);
      isDemoRef.current = true;
    }
  }, []);

  useEffect(() => {
    void pollConnection(false);
    const id = setInterval(() => {
      void pollConnection(false);
    }, 2500);
    return () => clearInterval(id);
  }, [pollConnection]);

  const handleStartDemo = async () => {
    setDemoConnected(true);
    setIsDemo(true);
    isDemoRef.current = true;
    const state = await bridge.checkConnection(false);
    setConnection(state);
    await loadDeviceData();
    if (state.serial) {
      const sec = await bridge.scanSecurity(state.serial);
      setSecurityFindings(sec);
    }
  };

  const handleRefreshTelemetry = async () => {
    setBusy(true);
    try {
      await loadDeviceData();
      showToast("Lecturas actualizadas desde el teléfono.");
    } finally {
      setBusy(false);
    }
  };

  const handleSimulate = async (packages: string[]) => {
    if (!report) return;
    setBusy(true);
    try {
      const sim = await bridge.simulateCleanup(report.serial, packages);
      setSimulation(sim);
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleClean = async (packages: string[]) => {
    if (!report) return;
    setBusy(true);
    setSimulation(null);
    try {
      const res = await bridge.applyCleanup(report.serial, packages);
      if (res.removed.length > 0) {
        setCleanupResult(res);
      } else if (res.failed.length > 0) {
        showToast(`No se pudo limpiar ninguna app: ${res.failed.slice(0, 2).join(" | ")}`);
      } else {
        showToast("No hubo cambios que aplicar.");
      }
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleEnableApp = async (pkg: string) => {
    if (!report) return;
    setBusy(true);
    try {
      const msg = await bridge.enableApp(report.serial, pkg);
      showToast(msg);
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleBoostRam = async () => {
    if (!report) return;
    setBusy(true);
    try {
      const targets = report.apps
        .filter((a) => !a.isSystem && a.level !== "red")
        .map((a) => a.package);
      const res = await bridge.boostRam(report.serial, targets);
      showToast(
        `RAM liberada: +${Math.round(res.ramGainedMb)} MB disponibles (${res.pausedApps.length} apps detenidas).`
      );
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleRestoreBackup = async (backupId: string) => {
    if (!report) return;
    setRestoring(true);
    try {
      const msg = await bridge.restoreBackup(report.serial, backupId);
      setTurboState(null);
      setSimulation(null);
      showToast(msg);
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setRestoring(false);
    }
  };

  const handleScanSecurity = async () => {
    if (!report) return;
    setScanningSec(true);
    try {
      const sec = await bridge.scanSecurity(report.serial);
      setSecurityFindings(sec);
      showToast(
        sec.length > 0
          ? `Se detectaron ${sec.length} apps con permisos sensibles.`
          : "Escaneo finalizado sin alertas."
      );
    } catch (e) {
      showToast(String(e));
    } finally {
      setScanningSec(false);
    }
  };

  const handleRemoveRiskyApp = async (pkg: string) => {
    if (!report) return;
    setBusy(true);
    try {
      await bridge.uninstallRiskyApp(report.serial, pkg);
      setSecurityFindings((prev) => prev.filter((f) => f.package !== pkg));
      showToast(`App ${pkg} desinstalada correctamente.`);
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleActivateTurbo = async (
    gamePkg: string,
    scalePercent: number,
    pausePackages: string[]
  ) => {
    if (!report) return;
    setBusy(true);
    try {
      const res = await bridge.activateGameTurbo(
        report.serial,
        gamePkg,
        scalePercent,
        pausePackages
      );
      setTurboState(res);
      showToast(
        res.warnings.length > 0
          ? `Modo Juego activo con avisos: ${res.warnings[0]}`
          : "Modo Juego Turbo activado."
      );
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleDeactivateTurbo = async () => {
    if (!report || !turboState) return;
    setBusy(true);
    try {
      const msg = await bridge.deactivateGameTurbo(
        report.serial,
        turboState.pausedApps,
        turboState.backupId
      );
      setTurboState(null);
      showToast(msg);
      await loadDeviceData();
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleMeasurePing = async (host: string) => {
    if (!report) return;
    setMeasuringPing(true);
    try {
      const rep = await bridge.measurePing(report.serial, host);
      setPingReport(rep);
    } catch (e) {
      showToast(String(e));
    } finally {
      setMeasuringPing(false);
    }
  };

  const handleApplyNetwork = async (
    dnsPreset: string,
    gamePackage: string | null,
    restrictBackground: boolean,
    keepWifiAwake: boolean
  ) => {
    if (!report) return;
    setBusy(true);
    try {
      const res = await bridge.applyNetworkBoost(
        report.serial,
        dnsPreset,
        gamePackage,
        restrictBackground,
        keepWifiAwake
      );
      setNetworkStatus(res.status);
      showToast(
        res.warnings.length > 0
          ? `${res.message} ${res.warnings[0]}`
          : res.message
      );
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleResetNetwork = async () => {
    if (!report) return;
    setBusy(true);
    try {
      const status = await bridge.resetNetwork(report.serial);
      setNetworkStatus(status);
      showToast("Configuración de red restaurada a valores originales.");
    } catch (e) {
      showToast(String(e));
    } finally {
      setBusy(false);
    }
  };

  const handleRefreshRules = async () => {
    try {
      const res = await fetch(REMOTE_RULES_URL);
      if (!res.ok) throw new Error("Sin conexión al catálogo remoto");
      const rawJson = await res.text();
      const savedVersion = await bridge.saveRemoteRules(rawJson);
      setRulesVersion(savedVersion);
      showToast(`Reglas actualizadas y guardadas: v${savedVersion}`);
      if (reportRef.current) {
        await loadDeviceData();
      }
    } catch (e) {
      showToast(`No se pudo actualizar (${String(e)}). Sigue activo v${rulesVersion}.`);
    }
  };

  if (connection.status !== "ready" || !report) {
    return (
      <>
        <ConnectionScreen
          connection={connection}
          onStartDemo={() => void handleStartDemo()}
          onForceRefresh={() => void pollConnection(true)}
          onOpenGuide={() => setShowGuide(true)}
        />
        {showGuide && <GuideModal onClose={() => setShowGuide(false)} />}
      </>
    );
  }

  const networkActive =
    networkStatus.restrictBackground ||
    networkStatus.privateDnsMode === "hostname";

  let mascotMood: MascotMood = "ready";
  let mascotMessage = `${report.brand} ${report.model} conectado. Tienes ${report.greenCount} apps de basura segura listas para limpiar.`;

  if (turboState?.active) {
    mascotMood = "turbo";
    mascotMessage =
      "Modo Juego Turbo activo: carga gráfica reducida y apps en segundo plano pausadas.";
  } else if (activeTab === "cleaner") {
    mascotMood = "cleaning";
    mascotMessage =
      "Verde es basura segura, Amarillo es opcional y Rojo está protegido en Rust para cuidar el sistema.";
  } else if (activeTab === "network") {
    mascotMood = "network";
    mascotMessage =
      "Activa el bloqueo de tráfico de fondo y DNS privado, luego mide tu Ping y Jitter antes de entrar a partida.";
  } else if (activeTab === "security") {
    mascotMood = securityFindings.length > 0 ? "alert" : "scanning";
    mascotMessage =
      securityFindings.length > 0
        ? `Atención: detectamos ${securityFindings.length} apps externas con permisos sensibles.`
        : "Sin apps de riesgo detectadas fuera de tiendas oficiales.";
  } else if (activeTab === "turbo") {
    mascotMood = "turbo";
    mascotMessage =
      "Selecciona tu juego y escala al 75% para ganar estabilidad de FPS en equipos gama baja o media.";
  }

  return (
    <div className="flex min-h-screen flex-col md:flex-row">
      <SidebarNav
        activeTab={activeTab}
        onChangeTab={setActiveTab}
        greenCount={report.greenCount}
        securityCount={securityFindings.length}
        turboActive={Boolean(turboState?.active)}
        networkActive={networkActive}
        model={report.model}
        brand={report.brand}
        androidVersion={report.androidVersion}
        isWireless={connection.isWireless}
        isDemo={isDemo}
        appMode={appMode}
        onChangeAppMode={setAppMode}
        backups={backups}
        onRestoreBackup={handleRestoreBackup}
        onRefreshRules={() => void handleRefreshRules()}
        rulesVersion={rulesVersion}
        restoring={restoring}
      />

      <main className="min-w-0 flex-1 space-y-4 px-5 py-5 lg:px-7">
        {/* Top strip with Mascot + Prominent Heartbeat GUÍA Button */}
        <div className="flex flex-col gap-3 sm:flex-row sm:items-stretch">
          <div className="min-w-0 flex-1">
            <MascotGuide mood={mascotMood} message={mascotMessage} />
          </div>
          <button
            onClick={() => setShowGuide(true)}
            className="guide-heartbeat btn-tactile inline-flex shrink-0 items-center justify-center gap-2 rounded-md border border-amber-400/70 bg-amber-400 px-5 py-3 text-xs font-extrabold uppercase tracking-wider text-slate-950 hover:bg-amber-300"
          >
            <span className="h-2 w-2 rounded-full bg-slate-950" />
            <BookOpen className="h-4 w-4" />
            GUÍA
          </button>
        </div>

        {connection.xiaomiSecurityMissing && (
          <div className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-amber-500/45 bg-amber-500/10 px-4 py-3">
            <div className="flex items-start gap-2.5">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-400" />
              <div>
                <p className="text-xs font-bold text-amber-200">
                  Xiaomi / HyperOS: falta permiso de Ajustes de seguridad
                </p>
                <p className="text-xs text-slate-300">
                  En tu celular activa <strong>Opciones de desarrollador → Depuración USB (Ajustes de seguridad)</strong> para poder usar Red y Modo Juego.
                </p>
              </div>
            </div>
            <button
              onClick={() => void pollConnection(true)}
              className="btn-tactile inline-flex shrink-0 items-center gap-1.5 rounded border border-amber-400/60 bg-amber-400 px-3 py-1.5 text-xs font-bold text-slate-950 hover:bg-amber-300"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Reverificar
            </button>
          </div>
        )}

        {toast && (
          <div className="rounded-md border border-emerald-500/40 bg-emerald-500/10 px-4 py-2.5 text-xs font-semibold text-emerald-300">
            {toast}
          </div>
        )}

        {activeTab === "radiography" && (
          <RadiographyDashboard
            report={report}
            appMode={appMode}
            boostingRam={busy}
            onBoostRam={() => void handleBoostRam()}
            onRefresh={() => void handleRefreshTelemetry()}
            onGoToCleaner={() => setActiveTab("cleaner")}
            onGoToNetwork={() => setActiveTab("network")}
            onSelectGame={(pkg) => {
              setSelectedGame(pkg);
              setActiveTab("turbo");
            }}
          />
        )}

        {activeTab === "cleaner" && (
          <TrafficLightCleaner
            apps={report.apps}
            disabledApps={disabledApps}
            appMode={appMode}
            busy={busy}
            simulation={simulation}
            onSimulate={(pkgs) => void handleSimulate(pkgs)}
            onClean={(pkgs) => void handleClean(pkgs)}
            onEnableApp={(pkg) => void handleEnableApp(pkg)}
          />
        )}

        {activeTab === "network" && (
          <NetworkOptimizer
            games={report.games}
            userPackages={report.userPackages}
            selectedGame={selectedGame}
            onSelectGame={setSelectedGame}
            networkStatus={networkStatus}
            pingReport={pingReport}
            busy={busy}
            measuringPing={measuringPing}
            onMeasurePing={(host) => void handleMeasurePing(host)}
            onApplyNetwork={(dns, game, rest, wifi) =>
              void handleApplyNetwork(dns, game, rest, wifi)
            }
            onResetNetwork={() => void handleResetNetwork()}
          />
        )}

        {activeTab === "turbo" && (
          <GameTurboMode
            games={report.games}
            userPackages={report.userPackages}
            apps={report.apps}
            selectedGame={selectedGame}
            onSelectGame={setSelectedGame}
            turboState={turboState}
            busy={busy}
            onActivateTurbo={(g, s, p) => void handleActivateTurbo(g, s, p)}
            onDeactivateTurbo={() => void handleDeactivateTurbo()}
          />
        )}

        {activeTab === "security" && (
          <SecurityScanner
            findings={securityFindings}
            scanning={scanningSec}
            onScan={() => void handleScanSecurity()}
            onRemoveRiskyApp={(pkg) => void handleRemoveRiskyApp(pkg)}
          />
        )}
      </main>

      {cleanupResult && (
        <ShareResultModal
          result={cleanupResult}
          deviceName={`${report.brand} ${report.model}`}
          onClose={() => setCleanupResult(null)}
        />
      )}

      {showGuide && <GuideModal onClose={() => setShowGuide(false)} />}
    </div>
  );
}

export default App;
