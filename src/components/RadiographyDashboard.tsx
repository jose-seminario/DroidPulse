import React from "react";
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  Cpu,
  Gamepad2,
  HardDrive,
  Lock,
  RefreshCw,
  Thermometer,
  Trash2,
  Zap,
} from "lucide-react";
import type { AppMode, RadiographyReport } from "../types/optimizer";
import { formatProcessLabel } from "../services/bridge";

interface RadiographyDashboardProps {
  report: RadiographyReport;
  appMode: AppMode;
  boostingRam: boolean;
  onBoostRam: () => void;
  onRefresh: () => void;
  onGoToCleaner: () => void;
  onGoToNetwork: () => void;
  onSelectGame: (gamePackage: string) => void;
}

export const RadiographyDashboard: React.FC<RadiographyDashboardProps> = ({
  report,
  appMode,
  boostingRam,
  onBoostRam,
  onRefresh,
  onGoToCleaner,
  onGoToNetwork,
  onSelectGame,
}) => {
  const { metrics } = report;
  const ramPct =
    metrics.ramTotalMb > 0
      ? Math.round((metrics.ramUsedMb / metrics.ramTotalMb) * 100)
      : 0;
  const storagePct =
    metrics.storageTotalGb > 0
      ? Math.round(
          ((metrics.storageTotalGb - metrics.storageFreeGb) /
            metrics.storageTotalGb) *
            100
        )
      : 0;
  const isHot = metrics.temperatureC >= 39.5;
  const isLowStorage = storagePct >= 85;

  return (
    <div className="space-y-4">
      {/* Carrier / Security Warnings */}
      {report.lockWarnings.length > 0 && (
        <div className="flex items-start gap-3 rounded-md border border-amber-500/35 bg-amber-500/5 px-4 py-3">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-400" />
          <div className="space-y-0.5">
            <p className="text-xs font-semibold text-amber-200">
              Aviso de sistema / operadora
            </p>
            {report.lockWarnings.map((w, i) => (
              <p key={i} className="text-xs text-slate-300">
                {w}
              </p>
            ))}
          </div>
        </div>
      )}

      {/* Telemetry Grid */}
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <div className="rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="flex items-center justify-between text-slate-400">
            <span className="font-mono text-[11px] font-semibold uppercase tracking-wider">
              Memoria RAM
            </span>
            <Cpu className="h-4 w-4 text-emerald-400" strokeWidth={1.75} />
          </div>
          <p className="mt-2 font-mono text-2xl font-bold text-white tabular-nums">
            {(metrics.ramAvailableMb / 1024).toFixed(2)}{" "}
            <span className="text-xs font-medium text-slate-400">GB libres</span>
          </p>
          <p className="mt-0.5 text-xs text-slate-500 tabular-nums">
            {(metrics.ramTotalMb / 1024).toFixed(1)} GB totales • {ramPct}% ocupada
          </p>
          <div className="mt-3 h-1.5 w-full overflow-hidden rounded-sm bg-[#1E242E]">
            <div
              className={`h-full transition-all duration-300 ${
                ramPct > 80 ? "bg-rose-500" : "bg-emerald-500"
              }`}
              style={{ width: `${Math.min(100, ramPct)}%` }}
            />
          </div>
        </div>

        <div className="rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="flex items-center justify-between text-slate-400">
            <span className="font-mono text-[11px] font-semibold uppercase tracking-wider">
              Almacenamiento
            </span>
            <HardDrive
              className={`h-4 w-4 ${isLowStorage ? "text-amber-400" : "text-slate-400"}`}
              strokeWidth={1.75}
            />
          </div>
          <p className="mt-2 font-mono text-2xl font-bold text-white tabular-nums">
            {metrics.storageFreeGb}{" "}
            <span className="text-xs font-medium text-slate-400">GB libres</span>
          </p>
          <p
            className={`mt-0.5 text-xs tabular-nums ${
              isLowStorage ? "text-amber-400" : "text-slate-500"
            }`}
          >
            {isLowStorage
              ? `Memoria al ${storagePct}% (causa tirones)`
              : `${metrics.storageTotalGb} GB totales • ${storagePct}% en uso`}
          </p>
          <div className="mt-3 h-1.5 w-full overflow-hidden rounded-sm bg-[#1E242E]">
            <div
              className={`h-full transition-all duration-300 ${
                isLowStorage ? "bg-amber-500" : "bg-sky-500"
              }`}
              style={{ width: `${Math.min(100, storagePct)}%` }}
            />
          </div>
        </div>

        <div className="rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="flex items-center justify-between text-slate-400">
            <span className="font-mono text-[11px] font-semibold uppercase tracking-wider">
              Temperatura
            </span>
            <Thermometer
              className={`h-4 w-4 ${isHot ? "text-rose-400" : "text-slate-400"}`}
              strokeWidth={1.75}
            />
          </div>
          <p className="mt-2 font-mono text-2xl font-bold text-white tabular-nums">
            {metrics.temperatureC.toFixed(1)}{" "}
            <span className="text-xs font-medium text-slate-400">°C</span>
          </p>
          <p className={`mt-0.5 text-xs ${isHot ? "text-rose-400" : "text-slate-500"}`}>
            {isHot
              ? "Térmico alto: puede limitar FPS"
              : `Batería ${metrics.batteryLevel}% • Estable`}
          </p>
          <div className="mt-3 h-1.5 w-full overflow-hidden rounded-sm bg-[#1E242E]">
            <div
              className={`h-full transition-all duration-300 ${
                isHot ? "bg-rose-500" : "bg-emerald-500"
              }`}
              style={{ width: `${Math.min(100, Math.round((metrics.temperatureC / 50) * 100))}%` }}
            />
          </div>
        </div>

        <div className="flex flex-col justify-between rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="flex items-center justify-between text-slate-400">
            <span className="font-mono text-[11px] font-semibold uppercase tracking-wider">
              Basura Segura
            </span>
            <Trash2 className="h-4 w-4 text-emerald-400" strokeWidth={1.75} />
          </div>
          <div>
            <p className="mt-2 font-mono text-2xl font-bold text-white tabular-nums">
              {report.greenCount}{" "}
              <span className="text-xs font-medium text-slate-400">apps detectadas</span>
            </p>
            <button
              onClick={onGoToCleaner}
              className="btn-tactile mt-3 inline-flex w-full items-center justify-between rounded bg-emerald-500 px-3 py-1.5 text-xs font-bold text-slate-950 hover:bg-emerald-400"
            >
              <span>Limpiar en Semáforo</span>
              <ArrowRight className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      </div>

      {/* Bottom Split: Games + Network Shortcut & Live RAM Processes */}
      <div className="grid gap-4 lg:grid-cols-2">
        {/* Detected Games */}
        <div className="flex flex-col justify-between rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div>
            <div className="mb-3 flex items-center justify-between border-b border-[#1E242E] pb-2.5">
              <h3 className="flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-slate-200">
                <Gamepad2 className="h-4 w-4 text-emerald-400" strokeWidth={1.75} />
                Juegos detectados
              </h3>
              <span className="text-xs text-slate-500">
                Selecciona para Modo Turbo
              </span>
            </div>

            {report.games.length === 0 ? (
              <p className="rounded border border-[#1E242E] bg-[#0B0E13] p-4 text-xs text-slate-400">
                No detectamos Free Fire, COD o PUBG por ID estándar. Puedes configurar el
                Modo Juego manualmente en su pestaña.
              </p>
            ) : (
              <div className="divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
                {report.games.map((g) => (
                  <button
                    key={g.package}
                    onClick={() => onSelectGame(g.package)}
                    className="btn-tactile flex w-full items-center justify-between px-3.5 py-2.5 text-left hover:bg-[#131822]"
                  >
                    <div className="flex items-center gap-3">
                      <span className="flex h-7 w-10 items-center justify-center rounded border border-[#252C38] bg-[#141923] font-mono text-[10px] font-bold text-emerald-400">
                        {g.icon}
                      </span>
                      <div>
                        <p className="text-sm font-semibold text-white">{g.name}</p>
                        {appMode === "advanced" && (
                          <p className="font-mono text-[11px] text-slate-500">
                            {g.package}
                          </p>
                        )}
                      </div>
                    </div>
                    <span className="inline-flex items-center gap-1 text-xs font-semibold text-emerald-400">
                      Configurar <ArrowRight className="h-3.5 w-3.5" />
                    </span>
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="mt-4 flex items-center justify-between rounded border border-[#222834] bg-[#0B0E13] px-3.5 py-2.5">
            <div>
              <p className="text-xs font-semibold text-slate-200">
                ¿Problemas de Ping o tirones de red?
              </p>
              <p className="text-[11px] text-slate-500">
                Corta el tráfico en segundo plano y cambia tu DNS privado.
              </p>
            </div>
            <button
              onClick={onGoToNetwork}
              className="btn-tactile shrink-0 rounded border border-[#2C3444] bg-[#161B24] px-3 py-1.5 text-xs font-semibold text-slate-200 hover:border-sky-500/50 hover:text-white"
            >
              Ir a Red y Ping
            </button>
          </div>
        </div>

        {/* Live Processes + RAM Boost */}
        <div className="rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="mb-3 flex items-center justify-between border-b border-[#1E242E] pb-2.5">
            <h3 className="flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-slate-200">
              <Activity className="h-4 w-4 text-sky-400" strokeWidth={1.75} />
              Procesos activos en RAM
            </h3>
            <div className="flex items-center gap-2">
              <button
                onClick={onRefresh}
                disabled={boostingRam}
                className="btn-tactile inline-flex items-center gap-1 rounded border border-[#2C3444] bg-[#0B0E13] px-2.5 py-1.5 text-xs font-semibold text-slate-300 hover:border-sky-500/50 hover:text-white disabled:opacity-50"
                title="Actualizar lecturas reales del teléfono"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                Actualizar
              </button>
              <button
                onClick={onBoostRam}
                disabled={boostingRam}
                className="btn-tactile inline-flex items-center gap-1.5 rounded bg-emerald-500 px-3 py-1.5 text-xs font-bold text-slate-950 hover:bg-emerald-400 disabled:opacity-50"
              >
                <Zap className="h-3.5 w-3.5" />
                {boostingRam ? "Liberando..." : "Liberar RAM"}
              </button>
            </div>
          </div>

          <div className="divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
            {metrics.topProcesses.map((proc) => (
              <div
                key={proc.packageName}
                className="flex items-center justify-between px-3.5 py-2.5"
              >
                <div className="flex min-w-0 items-center gap-2.5">
                  {proc.isProtected ? (
                    <Lock className="h-3.5 w-3.5 shrink-0 text-rose-400" />
                  ) : (
                    <span className="h-2 w-2 shrink-0 rounded-full bg-amber-400" />
                  )}
                  <span
                    className={`truncate text-xs font-medium text-slate-200 ${
                      appMode === "advanced" ? "font-mono" : ""
                    }`}
                  >
                    {formatProcessLabel(proc.packageName, appMode === "advanced")}
                  </span>
                </div>
                <span className="shrink-0 font-mono text-xs font-semibold text-slate-300 tabular-nums">
                  {proc.ramMb} MB
                </span>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
};
