import React, { useMemo, useState } from "react";
import {
  CheckCircle2,
  FlaskConical,
  Lock,
  RotateCcw,
  ShieldCheck,
  Sparkles,
  Trash2,
} from "lucide-react";
import type {
  AppMode,
  ClassifiedApp,
  SimulationEstimate,
} from "../types/optimizer";

interface TrafficLightCleanerProps {
  apps: ClassifiedApp[];
  disabledApps: string[];
  appMode: AppMode;
  busy: boolean;
  simulation: SimulationEstimate | null;
  onSimulate: (packages: string[]) => void;
  onClean: (packages: string[]) => void;
  onEnableApp: (pkg: string) => void;
}

export const TrafficLightCleaner: React.FC<TrafficLightCleanerProps> = ({
  apps,
  disabledApps,
  appMode,
  busy,
  simulation,
  onSimulate,
  onClean,
  onEnableApp,
}) => {
  const greenApps = useMemo(
    () => apps.filter((a) => a.level === "green"),
    [apps]
  );
  const yellowApps = useMemo(
    () => apps.filter((a) => a.level === "yellow" || a.level === "orange"),
    [apps]
  );
  const redApps = useMemo(() => apps.filter((a) => a.level === "red"), [apps]);

  const [selectedYellow, setSelectedYellow] = useState<Record<string, boolean>>(
    {}
  );
  const [showProtected, setShowProtected] = useState(false);
  const [showDisabled, setShowDisabled] = useState(false);

  const selectedPackages = useMemo(() => {
    const greens = greenApps.map((a) => a.package);
    if (appMode === "easy") {
      return greens;
    }
    const yellows = yellowApps
      .filter((a) => selectedYellow[a.package])
      .map((a) => a.package);
    return [...greens, ...yellows];
  }, [appMode, greenApps, yellowApps, selectedYellow]);

  const toggleYellow = (pkg: string) => {
    setSelectedYellow((prev) => ({ ...prev, [pkg]: !prev[pkg] }));
  };

  return (
    <div className="space-y-4">
      {/* Top Action Header */}
      <div className="flex flex-col justify-between gap-3 rounded-md border border-[#222834] bg-[#11151C] p-4 sm:flex-row sm:items-center">
        <div>
          <h2 className="text-base font-bold text-white">
            Semáforo de Limpieza Estricta
          </h2>
          <p className="mt-0.5 text-xs text-slate-400">
            {appMode === "easy"
              ? "Modo Fácil: solo se eliminará la basura verificada (verde) con respaldo previo."
              : `Modo Avanzado: ${greenApps.length} basura segura + ${
                  Object.values(selectedYellow).filter(Boolean).length
                } opcionales marcadas.`}
          </p>
        </div>

        <div className="flex flex-wrap gap-2">
          <button
            onClick={() => onSimulate(selectedPackages)}
            disabled={busy || selectedPackages.length === 0}
            className="btn-tactile inline-flex items-center gap-1.5 rounded border border-[#2C3444] bg-[#0B0E13] px-3.5 py-2 text-xs font-semibold text-slate-200 hover:border-sky-500/50 hover:text-white disabled:opacity-40"
          >
            <FlaskConical className="h-3.5 w-3.5 text-sky-400" />
            Simular primero
          </button>

          <button
            onClick={() => onClean(selectedPackages)}
            disabled={busy || selectedPackages.length === 0}
            className="btn-tactile inline-flex items-center gap-1.5 rounded bg-emerald-500 px-4 py-2 text-xs font-bold text-slate-950 hover:bg-emerald-400 disabled:opacity-40"
          >
            <Sparkles className="h-3.5 w-3.5" />
            {busy
              ? "Limpiando..."
              : `Limpiar ${selectedPackages.length} apps seguras`}
          </button>
        </div>
      </div>

      {/* Simulation Estimate */}
      {simulation && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-sky-500/40 bg-sky-500/5 px-4 py-3">
          <div>
            <p className="text-xs font-bold text-sky-300">
              Resultado de simulación previa (sin cambios aplicados todavía)
            </p>
            <p className="mt-0.5 text-xs text-slate-300 tabular-nums">
              {simulation.selectedCount} apps seleccionadas • Estimado:{" "}
              <strong className="font-mono text-emerald-400">
                +{simulation.estRamMb} MB RAM
              </strong>{" "}
              y{" "}
              <strong className="font-mono text-sky-300">
                +{simulation.estStorageMb} MB de espacio
              </strong>
              {simulation.blockedCount > 0 &&
                ` • ${simulation.blockedCount} protegidas omitidas.`}
              {simulation.unknownEstimateCount > 0 &&
                ` • ${simulation.unknownEstimateCount} sin estimación previa (se medirá real al limpiar).`}
            </p>
          </div>
          <button
            onClick={() => onClean(selectedPackages)}
            disabled={busy}
            className="btn-tactile rounded bg-sky-400 px-3.5 py-1.5 text-xs font-bold text-slate-950 hover:bg-sky-300"
          >
            Aplicar ahora
          </button>
        </div>
      )}

      {/* GREEN: Safe Junk */}
      <section className="rounded-md border border-[#222834] bg-[#11151C] p-4">
        <div className="mb-3 flex items-center justify-between border-b border-[#1E242E] pb-2.5">
          <div className="flex items-center gap-2">
            <span className="h-2.5 w-2.5 rounded-full bg-emerald-400" />
            <h3 className="text-xs font-bold uppercase tracking-wider text-emerald-400">
              Basura Segura ({greenApps.length})
            </h3>
          </div>
          <span className="font-mono text-[11px] text-slate-400">
            ELIMINACIÓN 100% SEGURA
          </span>
        </div>

        {greenApps.length === 0 ? (
          <div className="flex items-center gap-2 rounded border border-[#1E242E] bg-[#0B0E13] p-3.5 text-xs text-emerald-400">
            <CheckCircle2 className="h-4 w-4" />
            No queda basura segura pendiente en este equipo.
          </div>
        ) : (
          <div className="divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
            {greenApps.map((app) => (
              <div
                key={app.package}
                className="flex items-center justify-between gap-4 px-3.5 py-3"
              >
                <div className="min-w-0">
                  <p className="text-[13px] font-semibold text-white">
                    {app.label}
                  </p>
                  <p className="mt-0.5 text-xs text-slate-400">{app.description}</p>
                  {appMode === "advanced" && (
                    <p className="mt-1 font-mono text-[11px] text-slate-500">
                      {app.package}
                    </p>
                  )}
                </div>
                <div className="shrink-0 text-right font-mono tabular-nums">
                  <span className="block text-xs font-semibold text-emerald-400">
                    {app.liveRamMb > 0
                      ? `${app.liveRamMb} MB en uso`
                      : `~${app.estRamMb} MB est.`}
                  </span>
                  {app.estStorageMb > 0 && (
                    <span className="block text-[11px] text-slate-500">
                      {app.estStorageMb} MB disco est.
                    </span>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* YELLOW: User Choice */}
      <section className="rounded-md border border-[#222834] bg-[#11151C] p-4">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2 border-b border-[#1E242E] pb-2.5">
          <div className="flex items-center gap-2">
            <span className="h-2.5 w-2.5 rounded-full bg-amber-400" />
            <h3 className="text-xs font-bold uppercase tracking-wider text-amber-400">
              Tú Decides ({yellowApps.length})
            </h3>
          </div>
          <span className="font-mono text-[11px] text-slate-400">
            {appMode === "easy"
              ? "HABILITA MODO AVANZADO PARA EDITAR"
              : "ACTIVA SOLO LAS QUE NO UTILICES"}
          </span>
        </div>

        <div className="divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
          {yellowApps.map((app) => {
            const checked = Boolean(selectedYellow[app.package]);
            return (
              <div
                key={app.package}
                className="flex items-center justify-between gap-4 px-3.5 py-3"
              >
                <div className="min-w-0">
                  <p className="text-[13px] font-semibold text-white">
                    {app.label}
                  </p>
                  <p className="mt-0.5 text-xs text-slate-400">{app.description}</p>
                  <div className="mt-1 flex items-center gap-2 font-mono text-[11px] text-slate-500 tabular-nums">
                    <span className="text-amber-300/90">
                      {app.liveRamMb > 0
                        ? `${app.liveRamMb} MB en uso ahora`
                        : app.estRamMb > 0
                        ? `~${app.estRamMb} MB est.`
                        : "Sin consumo activo"}
                    </span>
                    {appMode === "advanced" && <span>• {app.package}</span>}
                  </div>
                </div>

                {appMode === "advanced" ? (
                  <button
                    onClick={() => toggleYellow(app.package)}
                    className={`relative h-6 w-11 shrink-0 rounded border transition-colors ${
                      checked
                        ? "border-amber-400 bg-amber-400"
                        : "border-[#2D3646] bg-[#161B24]"
                    }`}
                    aria-label={`Seleccionar ${app.label}`}
                  >
                    <span
                      className={`absolute top-0.5 h-4 w-4 rounded-sm transition-transform ${
                        checked
                          ? "translate-x-5 bg-slate-950"
                          : "translate-x-0.5 bg-slate-400"
                      }`}
                    />
                  </button>
                ) : (
                  <span className="shrink-0 rounded border border-[#222834] bg-[#141923] px-2 py-0.5 font-mono text-[10px] text-slate-400">
                    INTACTA
                  </span>
                )}
              </div>
            );
          })}
        </div>
      </section>

      {/* RED: Hard-Protected */}
      <section className="rounded-md border border-rose-500/30 bg-[#11151C] p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <span className="h-2.5 w-2.5 rounded-full bg-rose-500" />
            <div>
              <h3 className="text-xs font-bold uppercase tracking-wider text-rose-400">
                Protegidas del Sistema ({redApps.length})
              </h3>
              <p className="text-xs text-slate-400">
                Bloqueadas desde el motor en Rust. No se pueden desactivar para evitar fallos del equipo.
              </p>
            </div>
          </div>
          <button
            onClick={() => setShowProtected((s) => !s)}
            className="btn-tactile inline-flex items-center gap-1.5 rounded border border-rose-500/30 bg-rose-500/10 px-3 py-1.5 text-xs font-semibold text-rose-300 hover:bg-rose-500/20"
          >
            <ShieldCheck className="h-3.5 w-3.5" />
            {showProtected ? "Ocultar" : "Ver bloqueadas"}
          </button>
        </div>

        {showProtected && (
          <div className="mt-3 divide-y divide-[#1E242E] rounded border border-rose-500/20 bg-[#0B0E13]">
            {redApps.map((app) => (
              <div
                key={app.package}
                className="flex items-center justify-between gap-3 px-3.5 py-2.5"
              >
                <div className="min-w-0">
                  <p className="truncate text-xs font-semibold text-rose-200">
                    {app.label}
                  </p>
                  <p className="truncate font-mono text-[11px] text-slate-500">
                    {app.package}
                  </p>
                </div>
                <span className="inline-flex shrink-0 items-center gap-1 rounded border border-rose-500/30 bg-rose-500/10 px-2 py-0.5 font-mono text-[10px] font-bold text-rose-300">
                  <Lock className="h-3 w-3" /> BLOQUEADA
                </span>
              </div>
            ))}
          </div>
        )}
      </section>

      {disabledApps.length > 0 && (
        <section className="rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h3 className="text-xs font-bold uppercase tracking-wider text-sky-400">
                Apps Deshabilitadas ({disabledApps.length})
              </h3>
              <p className="text-xs text-slate-400">
                Puedes reactivar cualquier app individual en 1 clic sin restaurar todo el respaldo.
              </p>
            </div>
            <button
              onClick={() => setShowDisabled((s) => !s)}
              className="btn-tactile inline-flex items-center gap-1.5 rounded border border-sky-500/30 bg-sky-500/10 px-3 py-1.5 text-xs font-semibold text-sky-300 hover:bg-sky-500/20"
            >
              <RotateCcw className="h-3.5 w-3.5" />
              {showDisabled ? "Ocultar" : "Ver deshabilitadas"}
            </button>
          </div>

          {showDisabled && (
            <div className="mt-3 divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
              {disabledApps.map((pkg) => (
                <div
                  key={pkg}
                  className="flex items-center justify-between gap-3 px-3.5 py-2.5"
                >
                  <span className="truncate font-mono text-xs text-slate-200">{pkg}</span>
                  <button
                    onClick={() => onEnableApp(pkg)}
                    disabled={busy}
                    className="btn-tactile inline-flex shrink-0 items-center gap-1 rounded border border-emerald-500/40 bg-emerald-500/15 px-2.5 py-1 text-xs font-semibold text-emerald-300 hover:bg-emerald-500/25 disabled:opacity-40"
                  >
                    <RotateCcw className="h-3 w-3" /> Reactivar
                  </button>
                </div>
              ))}
            </div>
          )}
        </section>
      )}

      {appMode === "advanced" && selectedPackages.length > 0 && (
        <div className="flex justify-end">
          <button
            onClick={() => onClean(selectedPackages)}
            disabled={busy}
            className="btn-tactile inline-flex items-center gap-2 rounded bg-emerald-500 px-4 py-2.5 text-xs font-bold text-slate-950 hover:bg-emerald-400"
          >
            <Trash2 className="h-3.5 w-3.5" />
            Aplicar selección ({selectedPackages.length})
          </button>
        </div>
      )}
    </div>
  );
};
