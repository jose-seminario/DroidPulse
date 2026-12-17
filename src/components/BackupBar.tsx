import React, { useState } from "react";
import {
  RotateCcw,
  ShieldCheck,
  Smartphone,
  Sliders,
  Sparkles,
  Wifi,
  Usb,
  RefreshCw,
} from "lucide-react";
import type { AppMode, BackupSnapshot } from "../types/optimizer";

interface BackupBarProps {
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

export const BackupBar: React.FC<BackupBarProps> = ({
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

  return (
    <header className="sticky top-0 z-30 border-b border-slate-800/90 bg-[#0b111e]/95 backdrop-blur-lg">
      <div className="mx-auto flex max-w-6xl flex-wrap items-center justify-between gap-3 px-4 py-3">
        {/* Brand & Device Status */}
        <div className="flex items-center gap-3">
          <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-emerald-500 to-cyan-500 text-slate-950 shadow-lg shadow-emerald-500/20">
            <Smartphone className="h-5 w-5" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h1 className="text-base font-extrabold tracking-tight text-white">
                DroidPulse
              </h1>
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-xs font-bold text-emerald-400">
                <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />
                TELÉFONO LISTO
              </span>
              {isDemo && (
                <span className="rounded-full bg-amber-500/15 px-2 py-0.5 text-[11px] font-semibold text-amber-300">
                  MODO DEMO
                </span>
              )}
            </div>
            <p className="flex items-center gap-2 text-xs text-slate-400">
              <span className="font-semibold text-slate-200">
                {brand} {model}
              </span>
              <span>• Android {androidVersion}</span>
              <span className="inline-flex items-center gap-1 text-sky-400">
                {isWireless ? (
                  <>
                    <Wifi className="h-3 w-3" /> Wi-Fi
                  </>
                ) : (
                  <>
                    <Usb className="h-3 w-3" /> Cable USB
                  </>
                )}
              </span>
            </p>
          </div>
        </div>

        {/* Right Controls: Easy/Advanced + Rules + Always-Visible "Me arrepentí" */}
        <div className="flex flex-wrap items-center gap-2.5">
          {/* Mode Toggle */}
          <div className="flex rounded-xl border border-slate-700/80 bg-slate-900 p-1">
            <button
              onClick={() => onChangeAppMode("easy")}
              className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-bold transition ${
                appMode === "easy"
                  ? "bg-emerald-500 text-slate-950 shadow"
                  : "text-slate-400 hover:text-white"
              }`}
            >
              <Sparkles className="h-3.5 w-3.5" />
              Modo Fácil
            </button>
            <button
              onClick={() => onChangeAppMode("advanced")}
              className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-bold transition ${
                appMode === "advanced"
                  ? "bg-sky-500 text-slate-950 shadow"
                  : "text-slate-400 hover:text-white"
              }`}
            >
              <Sliders className="h-3.5 w-3.5" />
              Avanzado
            </button>
          </div>

          {/* Update Rules button */}
          <button
            onClick={onRefreshRules}
            title={`Base de reglas v${rulesVersion}`}
            className="hidden items-center gap-1.5 rounded-xl border border-slate-700/80 bg-slate-900 px-3 py-2 text-xs font-semibold text-slate-300 transition hover:border-slate-600 hover:text-white sm:inline-flex"
          >
            <RefreshCw className="h-3.5 w-3.5 text-cyan-400" />
            Reglas v{rulesVersion}
          </button>

          {/* Always-visible "Me arrepentí" button */}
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
              className="inline-flex items-center gap-2 rounded-xl border border-rose-500/40 bg-rose-500/15 px-3.5 py-2 text-xs font-extrabold text-rose-300 transition hover:bg-rose-500/25 disabled:opacity-40"
            >
              <RotateCcw className={`h-4 w-4 ${restoring ? "animate-spin" : ""}`} />
              {restoring ? "Restaurando..." : "Me arrepentí"}
            </button>

            {showBackups && backups.length > 0 && (
              <div className="absolute right-0 mt-2 w-72 rounded-2xl border border-slate-700 bg-slate-900 p-3 shadow-2xl">
                <div className="mb-2 flex items-center justify-between">
                  <span className="flex items-center gap-1.5 text-xs font-bold text-slate-200">
                    <ShieldCheck className="h-4 w-4 text-emerald-400" />
                    Respaldos guardados
                  </span>
                  <button
                    onClick={() => setShowBackups(false)}
                    className="text-xs text-slate-400 hover:text-white"
                  >
                    Cerrar
                  </button>
                </div>
                <div className="max-h-52 space-y-2 overflow-y-auto">
                  {backups.map((b) => (
                    <button
                      key={b.id}
                      onClick={() => {
                        setShowBackups(false);
                        void onRestoreBackup(b.id);
                      }}
                      className="w-full rounded-xl border border-slate-800 bg-slate-950/70 p-2.5 text-left transition hover:border-emerald-500/50"
                    >
                      <p className="text-xs font-bold text-slate-200">{b.label}</p>
                      <p className="mt-0.5 text-[11px] text-slate-400">
                        {b.modifiedPackages.length} apps registradas •{" "}
                        {new Date(b.createdAt).toLocaleTimeString()}
                      </p>
                    </button>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </header>
  );
};
