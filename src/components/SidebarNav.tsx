import React, { useState } from "react";
import {
  Activity,
  Gauge,
  Globe,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  SlidersHorizontal,
  Smartphone,
  TrafficCone,
  Usb,
  Wifi,
} from "lucide-react";
import type { ActiveTab, AppMode, BackupSnapshot } from "../types/optimizer";

interface SidebarNavProps {
  activeTab: ActiveTab;
  onChangeTab: (tab: ActiveTab) => void;
  greenCount: number;
  securityCount: number;
  turboActive: boolean;
  networkActive: boolean;
  model: string;
  brand: string;
  androidVersion: string;
  isWireless: boolean;
  isDemo: boolean;
  appMode: AppMode;
  onChangeAppMode: (mode: AppMode) => void;
  backups: BackupSnapshot[];
  onRestoreBackup: (backupId: string) => Promise<void>;
  onRefreshRules: () => void;
  rulesVersion: string;
  restoring: boolean;
}

export const SidebarNav: React.FC<SidebarNavProps> = ({
  activeTab,
  onChangeTab,
  greenCount,
  securityCount,
  turboActive,
  networkActive,
  model,
  brand,
  androidVersion,
  isWireless,
  isDemo,
  appMode,
  onChangeAppMode,
  backups,
  onRestoreBackup,
  onRefreshRules,
  rulesVersion,
  restoring,
}) => {
  const [showBackups, setShowBackups] = useState(false);
  const latestBackup = backups[0];

  const navItems: {
    id: ActiveTab;
    label: string;
    icon: React.ReactNode;
    badge?: string;
    badgeColor?: string;
  }[] = [
    {
      id: "radiography",
      label: "Radiografía",
      icon: <Activity className="h-4 w-4" strokeWidth={1.75} />,
    },
    {
      id: "cleaner",
      label: "Semáforo",
      icon: <TrafficCone className="h-4 w-4" strokeWidth={1.75} />,
      badge: greenCount > 0 ? `${greenCount}` : undefined,
      badgeColor: "text-emerald-400 bg-emerald-500/10 border-emerald-500/25",
    },
    {
      id: "network",
      label: "Red y Ping",
      icon: <Globe className="h-4 w-4" strokeWidth={1.75} />,
      badge: networkActive ? "ON" : undefined,
      badgeColor: "text-sky-400 bg-sky-500/10 border-sky-500/25",
    },
    {
      id: "turbo",
      label: "Modo Juego",
      icon: <Gauge className="h-4 w-4" strokeWidth={1.75} />,
      badge: turboActive ? "ON" : undefined,
      badgeColor: "text-emerald-400 bg-emerald-500/10 border-emerald-500/25",
    },
    {
      id: "security",
      label: "Seguridad",
      icon: <ShieldAlert className="h-4 w-4" strokeWidth={1.75} />,
      badge: securityCount > 0 ? `${securityCount}` : undefined,
      badgeColor: "text-rose-400 bg-rose-500/10 border-rose-500/25",
    },
  ];

  return (
    <aside className="flex w-full shrink-0 flex-col justify-between border-b border-[#222834] bg-[#0E1117] md:sticky md:top-0 md:h-screen md:w-60 md:border-b-0 md:border-r">
      <div>
        {/* Brand Header */}
        <div className="flex items-center justify-between border-b border-[#222834] px-4 py-3.5">
          <div className="flex items-center gap-2.5">
            <div className="flex h-7 w-7 items-center justify-center rounded border border-emerald-500/40 bg-emerald-500/10 text-emerald-400">
              <Smartphone className="h-4 w-4" strokeWidth={2} />
            </div>
            <div>
              <span className="block text-sm font-bold tracking-tight text-white">
                DroidPulse
              </span>
              <span className="block font-mono text-[10px] text-slate-500">
                BENCHMARK & TUNE
              </span>
            </div>
          </div>
          {isDemo && (
            <span className="rounded border border-amber-500/30 bg-amber-500/10 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-amber-300">
              DEMO
            </span>
          )}
        </div>

        {/* Device Status Block */}
        <div className="border-b border-[#222834] px-4 py-3">
          <div className="flex items-center gap-1.5">
            <span className="h-2 w-2 rounded-full bg-emerald-400" />
            <span className="font-mono text-[11px] font-semibold uppercase tracking-wider text-emerald-400">
              Teléfono listo
            </span>
          </div>
          <p className="mt-1 truncate text-[13px] font-semibold text-slate-100">
            {brand} {model}
          </p>
          <div className="mt-1 flex items-center gap-2 font-mono text-[11px] text-slate-400">
            <span>Android {androidVersion}</span>
            <span>•</span>
            <span className="inline-flex items-center gap-1 text-slate-300">
              {isWireless ? (
                <>
                  <Wifi className="h-3 w-3" /> Wi-Fi
                </>
              ) : (
                <>
                  <Usb className="h-3 w-3" /> USB
                </>
              )}
            </span>
          </div>
        </div>

        {/* Vertical Navigation */}
        <nav className="flex gap-1 overflow-x-auto p-2 md:flex-col md:overflow-visible">
          {navItems.map((item) => {
            const active = activeTab === item.id;
            return (
              <button
                key={item.id}
                onClick={() => onChangeTab(item.id)}
                className={`btn-tactile flex shrink-0 items-center justify-between rounded px-3 py-2 text-[13px] font-medium ${
                  active
                    ? "border-l-2 border-emerald-400 bg-[#171C26] text-white"
                    : "border-l-2 border-transparent text-slate-400 hover:bg-[#131720] hover:text-slate-200"
                }`}
              >
                <span className="flex items-center gap-2.5">
                  <span className={active ? "text-emerald-400" : "text-slate-500"}>
                    {item.icon}
                  </span>
                  {item.label}
                </span>
                {item.badge && (
                  <span
                    className={`ml-2 rounded border px-1.5 py-0.5 font-mono text-[10px] font-semibold tabular-nums ${item.badgeColor}`}
                  >
                    {item.badge}
                  </span>
                )}
              </button>
            );
          })}
        </nav>
      </div>

      {/* Bottom Controls: Easy/Advanced + Rules + Revert Safety */}
      <div className="space-y-2.5 border-t border-[#222834] p-3">
        {/* Mode Switch */}
        <div>
          <span className="mb-1.5 flex items-center gap-1.5 font-mono text-[10px] font-semibold uppercase tracking-wider text-slate-500">
            <SlidersHorizontal className="h-3 w-3" /> Nivel de vista
          </span>
          <div className="grid grid-cols-2 rounded border border-[#222834] bg-[#0A0C10] p-0.5">
            <button
              onClick={() => onChangeAppMode("easy")}
              className={`btn-tactile rounded-sm py-1.5 text-xs font-semibold ${
                appMode === "easy"
                  ? "bg-[#1D2430] text-white"
                  : "text-slate-500 hover:text-slate-300"
              }`}
            >
              Fácil
            </button>
            <button
              onClick={() => onChangeAppMode("advanced")}
              className={`btn-tactile rounded-sm py-1.5 text-xs font-semibold ${
                appMode === "advanced"
                  ? "bg-[#1D2430] text-white"
                  : "text-slate-500 hover:text-slate-300"
              }`}
            >
              Avanzado
            </button>
          </div>
        </div>

        <button
          onClick={onRefreshRules}
          className="btn-tactile flex w-full items-center justify-between rounded border border-[#222834] bg-[#131720] px-2.5 py-1.5 font-mono text-[11px] text-slate-400 hover:border-[#323B4D] hover:text-slate-200"
        >
          <span>Catálogo reglas</span>
          <span className="flex items-center gap-1 text-slate-300">
            v{rulesVersion}
            <RefreshCw className="h-3 w-3" />
          </span>
        </button>

        {/* Always-visible "Me arrepentí" safety restore */}
        <div className="relative">
          <button
            onClick={() => {
              if (backups.length <= 1 && latestBackup) {
                void onRestoreBackup(latestBackup.id);
              } else {
                setShowBackups((prev) => !prev);
              }
            }}
            disabled={restoring || !latestBackup}
            className="btn-tactile flex w-full items-center justify-center gap-2 rounded border border-rose-500/35 bg-rose-500/10 px-3 py-2 text-xs font-semibold text-rose-300 hover:bg-rose-500/20 disabled:opacity-40"
          >
            <RotateCcw className={`h-3.5 w-3.5 ${restoring ? "animate-spin" : ""}`} />
            {restoring ? "Restaurando..." : "Me arrepentí (Restaurar)"}
          </button>

          {showBackups && backups.length > 0 && (
            <div className="fixed bottom-16 left-4 z-50 w-72 rounded-md border border-[#2A3140] bg-[#131720] p-3 shadow-2xl md:absolute md:bottom-11 md:left-0">
              <div className="mb-2 flex items-center justify-between border-b border-[#222834] pb-2">
                <span className="text-xs font-semibold text-slate-200">
                  Puntos de restauración
                </span>
                <button
                  onClick={() => setShowBackups(false)}
                  className="text-[11px] text-slate-400 hover:text-white"
                >
                  Cerrar
                </button>
              </div>
              <div className="max-h-48 space-y-1.5 overflow-y-auto">
                {backups.map((b) => (
                  <button
                    key={b.id}
                    onClick={() => {
                      setShowBackups(false);
                      void onRestoreBackup(b.id);
                    }}
                    className="btn-tactile w-full rounded border border-[#222834] bg-[#0B0E14] p-2 text-left hover:border-emerald-500/50"
                  >
                    <p className="text-xs font-medium text-slate-200">{b.label}</p>
                    <p className="mt-0.5 font-mono text-[10px] text-slate-500">
                      {b.modifiedPackages.length} paquetes •{" "}
                      {new Date(b.createdAt).toLocaleTimeString()}
                    </p>
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      </div>
    </aside>
  );
};
