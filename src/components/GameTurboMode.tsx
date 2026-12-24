import React, { useState } from "react";
import { CheckCircle2, Gauge, Monitor, PauseCircle, RotateCcw } from "lucide-react";
import type {
  ClassifiedApp,
  GameTurboResult,
  InstalledGame,
} from "../types/optimizer";

interface GameTurboModeProps {
  games: InstalledGame[];
  userPackages: string[];
  apps: ClassifiedApp[];
  selectedGame: string;
  onSelectGame: (pkg: string) => void;
  turboState: GameTurboResult | null;
  busy: boolean;
  onActivateTurbo: (
    gamePkg: string,
    scalePercent: number,
    pausePackages: string[]
  ) => void;
  onDeactivateTurbo: () => void;
}

const SCALE_PRESETS = [
  { value: 100, label: "100% Nativa", desc: "Resolución original del panel" },
  { value: 85, label: "85% Balanceado", desc: "Alivio térmico moderado" },
  { value: 75, label: "75% Recomendado", desc: "Ideal gama baja/media (720p)" },
  { value: 65, label: "65% Máximo FPS", desc: "Menor carga gráfica posible" },
];

export const GameTurboMode: React.FC<GameTurboModeProps> = ({
  games,
  userPackages,
  apps,
  selectedGame,
  onSelectGame,
  turboState,
  busy,
  onActivateTurbo,
  onDeactivateTurbo,
}) => {
  const [scalePercent, setScalePercent] = useState(75);
  const pauseCandidates = apps.filter(
    (a) => !a.isSystem && (a.level === "yellow" || a.level === "orange")
  );
  const [excludedSelection, setExcludedSelection] = useState<
    Record<string, boolean>
  >({});

  const chosenPackages = pauseCandidates
    .filter((a) => !excludedSelection[a.package])
    .map((a) => a.package);

  return (
    <div className="space-y-4">
      {turboState?.active && (
        <div className="flex flex-col justify-between gap-3 rounded-md border border-emerald-500/40 bg-emerald-500/10 p-4 sm:flex-row sm:items-center">
          <div className="flex items-start gap-3">
            <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-emerald-400" />
            <div>
              <p className="text-sm font-bold text-white">
                Modo Juego Turbo Activo
              </p>
              <p className="mt-0.5 font-mono text-xs text-slate-300">
                Resolución: {turboState.appliedResolution} •{" "}
                {turboState.pausedApps.length} apps pausadas •{" "}
                {turboState.compiledGame ? "Paquete pre-compilado" : "Animaciones ajustadas"}
              </p>
              {turboState.warnings.length > 0 && (
                <p className="mt-1 text-[11px] text-amber-300">
                  Avisos: {turboState.warnings.join(" | ")}
                </p>
              )}
            </div>
          </div>

          <button
            onClick={onDeactivateTurbo}
            disabled={busy}
            className="btn-tactile inline-flex shrink-0 items-center gap-2 rounded bg-white px-4 py-2 text-xs font-bold text-slate-950 hover:bg-slate-200"
          >
            <RotateCcw className="h-3.5 w-3.5" />
            Volver a la normalidad
          </button>
        </div>
      )}

      <div className="grid gap-4 lg:grid-cols-2">
        <div className="space-y-4 rounded-md border border-[#222834] bg-[#11151C] p-4">
          <h3 className="flex items-center gap-2 border-b border-[#1E242E] pb-2.5 text-xs font-bold uppercase tracking-wider text-slate-200">
            <Gauge className="h-4 w-4 text-emerald-400" />
            1. Juego y escalado de pantalla
          </h3>

          <div className="grid gap-2 sm:grid-cols-2">
            {games.map((g) => (
              <button
                key={g.package}
                onClick={() => onSelectGame(g.package)}
                className={`btn-tactile flex items-center gap-2.5 rounded border p-2.5 text-left ${
                  selectedGame === g.package
                    ? "border-emerald-500/60 bg-emerald-500/10 text-white"
                    : "border-[#222834] bg-[#0B0E13] text-slate-300 hover:border-[#323B4D]"
                }`}
              >
                <span className="flex h-6 w-9 items-center justify-center rounded border border-[#252C38] bg-[#141923] font-mono text-[10px] font-bold text-emerald-400">
                  {g.icon}
                </span>
                <span className="text-xs font-semibold">{g.name}</span>
              </button>
            ))}
          </div>

          {userPackages.length > 0 && (
            <div>
              <label className="mb-1 block font-mono text-[10px] font-semibold uppercase tracking-wider text-slate-400">
                O elige cualquier app instalada (si tu juego no aparece arriba)
              </label>
              <select
                value={selectedGame}
                onChange={(e) => onSelectGame(e.target.value)}
                className="w-full rounded border border-[#252C38] bg-[#0B0E13] px-2.5 py-2 font-mono text-xs text-white focus:border-emerald-500 focus:outline-none"
              >
                <option value="">Solo ajustar pantalla y pausar apps (sin pre-compilar)</option>
                {userPackages.map((pkg) => (
                  <option key={pkg} value={pkg}>
                    {pkg}
                  </option>
                ))}
              </select>
            </div>
          )}

          <div>
            <label className="mb-2 flex items-center gap-1.5 font-mono text-[11px] font-semibold uppercase tracking-wider text-slate-400">
              <Monitor className="h-3.5 w-3.5 text-sky-400" />
              Resolución temporal (se restaura al salir)
            </label>
            <div className="grid gap-2 sm:grid-cols-2">
              {SCALE_PRESETS.map((p) => (
                <button
                  key={p.value}
                  onClick={() => setScalePercent(p.value)}
                  className={`btn-tactile rounded border p-2.5 text-left ${
                    scalePercent === p.value
                      ? "border-sky-500/60 bg-sky-500/10"
                      : "border-[#222834] bg-[#0B0E13] hover:border-[#323B4D]"
                  }`}
                >
                  <p className="text-xs font-bold text-white">{p.label}</p>
                  <p className="text-[11px] text-slate-400">{p.desc}</p>
                </button>
              ))}
            </div>
          </div>
        </div>

        <div className="flex flex-col justify-between space-y-4 rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div>
            <h3 className="flex items-center gap-2 border-b border-[#1E242E] pb-2.5 text-xs font-bold uppercase tracking-wider text-slate-200">
              <PauseCircle className="h-4 w-4 text-amber-400" />
              2. Pausar apps pesadas en segundo plano
            </h3>
            <p className="mt-2 text-xs text-slate-400">
              Las apps seleccionadas no se borran: solo se suspenden temporalmente hasta que presiones "Volver a la normalidad".
            </p>

            <div className="mt-3 divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
              {pauseCandidates.length === 0 ? (
                <p className="p-4 text-xs text-slate-400">
                  No hay apps pesadas pendientes por pausar.
                </p>
              ) : (
                pauseCandidates.map((app) => {
                  const active = !excludedSelection[app.package];
                  return (
                    <label
                      key={app.package}
                      className="flex cursor-pointer items-center justify-between px-3.5 py-2.5 hover:bg-[#131822]"
                    >
                      <div>
                        <p className="text-xs font-semibold text-white">
                          {app.label}
                        </p>
                        <p className="font-mono text-[11px] text-slate-500 tabular-nums">
                          ~{app.estRamMb} MB RAM
                        </p>
                      </div>
                      <input
                        type="checkbox"
                        checked={active}
                        onChange={() =>
                          setExcludedSelection((prev) => ({
                            ...prev,
                            [app.package]: !prev[app.package],
                          }))
                        }
                        className="h-4 w-4 accent-emerald-500"
                      />
                    </label>
                  );
                })
              )}
            </div>
          </div>

          <button
            onClick={() =>
              onActivateTurbo(
                selectedGame || games[0]?.package || "",
                scalePercent,
                chosenPackages
              )
            }
            disabled={busy || (scalePercent === 100 && chosenPackages.length === 0 && !selectedGame)}
            className="btn-tactile flex w-full items-center justify-center gap-2 rounded bg-emerald-500 px-4 py-3 text-xs font-bold uppercase tracking-wide text-slate-950 hover:bg-emerald-400 disabled:opacity-50"
          >
            <Gauge className="h-4 w-4" />
            {busy ? "Activando..." : "Activar Modo Juego Turbo"}
          </button>
        </div>
      </div>
    </div>
  );
};
