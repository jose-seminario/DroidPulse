import React, { useState } from "react";
import { Activity, Globe, RotateCcw, Shield, Wifi } from "lucide-react";
import type {
  InstalledGame,
  NetworkStatus,
  PingReport,
} from "../types/optimizer";

interface NetworkOptimizerProps {
  games: InstalledGame[];
  userPackages: string[];
  selectedGame: string;
  onSelectGame: (pkg: string) => void;
  networkStatus: NetworkStatus;
  pingReport: PingReport | null;
  busy: boolean;
  measuringPing: boolean;
  onMeasurePing: (host: string) => void;
  onApplyNetwork: (
    dnsPreset: string,
    gamePackage: string | null,
    restrictBackground: boolean,
    keepWifiAwake: boolean
  ) => void;
  onResetNetwork: () => void;
}

const DNS_OPTIONS = [
  {
    id: "cloudflare",
    name: "Cloudflare Gaming",
    host: "1dot1dot1dot1.cloudflare-dns.com",
    desc: "Baja latencia de resolución DNS (1.1.1.1).",
  },
  {
    id: "adguard",
    name: "AdGuard Anti-Trackers",
    host: "dns.adguard-dns.com",
    desc: "Bloquea dominios de publicidad y telemetría que roban ancho de banda.",
  },
  {
    id: "google",
    name: "Google Public DNS",
    host: "dns.google",
    desc: "Estable y compatible con todas las operadoras.",
  },
  {
    id: "auto",
    name: "Automático (Operadora)",
    host: "opportunistic",
    desc: "Configuración original de fábrica.",
  },
];

const PING_HOSTS = [
  { label: "Cloudflare (1.1.1.1)", value: "1.1.1.1" },
  { label: "Google (8.8.8.8)", value: "8.8.8.8" },
  { label: "Quad9 (9.9.9.9)", value: "9.9.9.9" },
];

export const NetworkOptimizer: React.FC<NetworkOptimizerProps> = ({
  games,
  userPackages,
  selectedGame,
  onSelectGame,
  networkStatus,
  pingReport,
  busy,
  measuringPing,
  onMeasurePing,
  onApplyNetwork,
  onResetNetwork,
}) => {
  const [dnsPreset, setDnsPreset] = useState("cloudflare");
  const [restrictBg, setRestrictBg] = useState(true);
  const [keepWifiAwake, setKeepWifiAwake] = useState(true);
  const [pingHost, setPingHost] = useState("1.1.1.1");

  const isBoosted =
    networkStatus.restrictBackground ||
    networkStatus.privateDnsMode === "hostname";

  return (
    <div className="space-y-4">
      {/* Header Status */}
      <div className="flex flex-col justify-between gap-3 rounded-md border border-[#222834] bg-[#11151C] p-4 sm:flex-row sm:items-center">
        <div>
          <div className="flex items-center gap-2">
            <h2 className="text-base font-bold text-white">
              Prioridad de Red y Estabilizador de Ping
            </h2>
            {isBoosted && (
              <span className="rounded border border-sky-500/35 bg-sky-500/10 px-2 py-0.5 font-mono text-[10px] font-semibold text-sky-400">
                ACTIVO
              </span>
            )}
          </div>
          <p className="mt-0.5 text-xs text-slate-400">
            Corta paquetes en segundo plano (`netpolicy`) dando paso exclusivo a tu juego y usa DNS privado de baja latencia.
          </p>
        </div>

        <button
          onClick={onResetNetwork}
          disabled={busy}
          className="btn-tactile inline-flex shrink-0 items-center gap-1.5 rounded border border-[#2C3444] bg-[#0B0E13] px-3 py-2 text-xs font-semibold text-slate-300 hover:border-slate-500 hover:text-white"
        >
          <RotateCcw className="h-3.5 w-3.5" />
          Restaurar red original
        </button>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        {/* Left: Network Controls */}
        <div className="space-y-4 rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div>
            <label className="mb-2 flex items-center gap-1.5 font-mono text-[11px] font-semibold uppercase tracking-wider text-slate-400">
              <Globe className="h-3.5 w-3.5 text-sky-400" />
              1. DNS Privado (DNS-over-TLS)
            </label>
            <div className="grid gap-2 sm:grid-cols-2">
              {DNS_OPTIONS.map((opt) => (
                <button
                  key={opt.id}
                  onClick={() => setDnsPreset(opt.id)}
                  className={`btn-tactile rounded border p-2.5 text-left ${
                    dnsPreset === opt.id
                      ? "border-sky-500/60 bg-sky-500/10"
                      : "border-[#222834] bg-[#0B0E13] hover:border-[#323B4D]"
                  }`}
                >
                  <p className="text-xs font-semibold text-white">{opt.name}</p>
                  <p className="mt-0.5 text-[11px] text-slate-400">{opt.desc}</p>
                </button>
              ))}
            </div>
          </div>

          <div className="space-y-2 border-t border-[#1E242E] pt-3">
            <span className="block font-mono text-[11px] font-semibold uppercase tracking-wider text-slate-400">
              2. Prioridad de paquetes y Wi-Fi
            </span>

            <label className="flex cursor-pointer items-center justify-between rounded border border-[#222834] bg-[#0B0E13] px-3 py-2.5">
              <div>
                <p className="text-xs font-semibold text-slate-200">
                  Bloquear tráfico de fondo (`netpolicy`)
                </p>
                <p className="text-[11px] text-slate-500">
                  Aplica en datos móviles / redes medidas (`netpolicy`) para que otras apps no consuman en segundo plano; tu juego queda en whitelist.
                </p>
              </div>
              <input
                type="checkbox"
                checked={restrictBg}
                onChange={(e) => setRestrictBg(e.target.checked)}
                className="ml-3 h-4 w-4 accent-emerald-500"
              />
            </label>

            {restrictBg && (games.length > 0 || userPackages.length > 0) && (
              <div className="rounded border border-[#222834] bg-[#0B0E13] px-3 py-2">
                <label className="block text-[11px] font-semibold text-slate-400">
                  Juego con paso libre (Whitelist):
                </label>
                <select
                  value={selectedGame}
                  onChange={(e) => onSelectGame(e.target.value)}
                  className="mt-1 w-full rounded border border-[#252C38] bg-[#11151C] px-2.5 py-1.5 text-xs text-white focus:border-sky-500 focus:outline-none"
                >
                  <option value="">Ninguno seleccionado</option>
                  {games.map((g) => (
                    <option key={g.package} value={g.package}>
                      {g.name} ({g.package})
                    </option>
                  ))}
                  {userPackages
                    .filter((pkg) => !games.some((g) => g.package === pkg))
                    .map((pkg) => (
                      <option key={pkg} value={pkg}>
                        {pkg}
                      </option>
                    ))}
                </select>
              </div>
            )}

            <label className="flex cursor-pointer items-center justify-between rounded border border-[#222834] bg-[#0B0E13] px-3 py-2.5">
              <div>
                <p className="text-xs font-semibold text-slate-200">
                  Evitar ahorro de energía en Wi-Fi
                </p>
                <p className="text-[11px] text-slate-500">
                  Mantiene la antena Wi-Fi despierta para evitar micro-desconexiones.
                </p>
              </div>
              <input
                type="checkbox"
                checked={keepWifiAwake}
                onChange={(e) => setKeepWifiAwake(e.target.checked)}
                className="ml-3 h-4 w-4 accent-emerald-500"
              />
            </label>
          </div>

          <button
            onClick={() =>
              onApplyNetwork(
                dnsPreset,
                selectedGame || games[0]?.package || null,
                restrictBg,
                keepWifiAwake
              )
            }
            disabled={busy}
            className="btn-tactile flex w-full items-center justify-center gap-2 rounded bg-emerald-500 px-4 py-2.5 text-xs font-bold text-slate-950 hover:bg-emerald-400 disabled:opacity-50"
          >
            <Shield className="h-4 w-4" />
            {busy ? "Aplicando perfil de red..." : "Aplicar Prioridad de Red Gamer"}
          </button>
        </div>

        {/* Right: Real Ping & Jitter Analyzer */}
        <div className="flex flex-col justify-between space-y-4 rounded-md border border-[#222834] bg-[#11151C] p-4">
          <div className="space-y-3">
            <div className="flex items-center justify-between border-b border-[#1E242E] pb-2.5">
              <h3 className="flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-slate-200">
                <Activity className="h-4 w-4 text-sky-400" />
                Medidor real desde el teléfono
              </h3>
              <span className="font-mono text-[11px] text-slate-500">
                DNS actual: {networkStatus.privateDnsMode === "hostname" ? networkStatus.privateDnsHost : "Automático"}
              </span>
            </div>

            <div className="flex flex-wrap gap-2">
              <select
                value={pingHost}
                onChange={(e) => setPingHost(e.target.value)}
                className="flex-1 rounded border border-[#252C38] bg-[#0B0E13] px-3 py-2 font-mono text-xs text-white focus:border-sky-500 focus:outline-none"
              >
                {PING_HOSTS.map((h) => (
                  <option key={h.value} value={h.value}>
                    {h.label}
                  </option>
                ))}
              </select>
              <button
                onClick={() => onMeasurePing(pingHost)}
                disabled={measuringPing}
                className="btn-tactile inline-flex items-center gap-1.5 rounded border border-sky-500/40 bg-sky-500/15 px-3.5 py-2 text-xs font-bold text-sky-300 hover:bg-sky-500/25 disabled:opacity-50"
              >
                <Wifi className={`h-3.5 w-3.5 ${measuringPing ? "animate-pulse" : ""}`} />
                {measuringPing ? "Midiendo..." : "Medir Ping y Jitter"}
              </button>
            </div>

            {pingReport ? (
              <div className="space-y-3 pt-1">
                <div className="grid grid-cols-4 gap-2">
                  <div className="rounded border border-[#222834] bg-[#0B0E13] p-2.5">
                    <span className="block font-mono text-[10px] uppercase text-slate-500">
                      Mínimo
                    </span>
                    <span className="font-mono text-base font-bold text-emerald-400 tabular-nums">
                      {pingReport.minMs} ms
                    </span>
                  </div>
                  <div className="rounded border border-[#222834] bg-[#0B0E13] p-2.5">
                    <span className="block font-mono text-[10px] uppercase text-slate-500">
                      Promedio
                    </span>
                    <span className="font-mono text-base font-bold text-white tabular-nums">
                      {pingReport.avgMs} ms
                    </span>
                  </div>
                  <div className="rounded border border-[#222834] bg-[#0B0E13] p-2.5">
                    <span className="block font-mono text-[10px] uppercase text-slate-500">
                      Jitter
                    </span>
                    <span
                      className={`font-mono text-base font-bold tabular-nums ${
                        pingReport.jitterMs > 12 ? "text-amber-400" : "text-emerald-400"
                      }`}
                    >
                      {pingReport.jitterMs} ms
                    </span>
                  </div>
                  <div className="rounded border border-[#222834] bg-[#0B0E13] p-2.5">
                    <span className="block font-mono text-[10px] uppercase text-slate-500">
                      Pérdida
                    </span>
                    <span
                      className={`font-mono text-base font-bold tabular-nums ${
                        pingReport.packetLossPct > 0 ? "text-rose-400" : "text-emerald-400"
                      }`}
                    >
                      {pingReport.packetLossPct}%
                    </span>
                  </div>
                </div>

                {/* Sample bars */}
                <div className="rounded border border-[#222834] bg-[#0B0E13] p-3">
                  <span className="mb-2 block font-mono text-[10px] uppercase tracking-wider text-slate-500">
                    6 paquetes enviados desde la antena del teléfono ({pingReport.targetHost})
                  </span>
                  <div className="space-y-1.5">
                    {pingReport.samples.map((ms, idx) => {
                      const pct = Math.min(100, Math.round((ms / 130) * 100));
                      return (
                        <div key={idx} className="flex items-center gap-2.5">
                          <span className="w-10 font-mono text-[10px] text-slate-500">
                            PKT #{idx + 1}
                          </span>
                          <div className="h-2 flex-1 overflow-hidden rounded-sm bg-[#1A202B]">
                            <div
                              className={`h-full ${
                                ms > 80
                                  ? "bg-rose-500"
                                  : ms > 45
                                  ? "bg-amber-400"
                                  : "bg-emerald-500"
                              }`}
                              style={{ width: `${pct}%` }}
                            />
                          </div>
                          <span className="w-14 text-right font-mono text-[11px] font-semibold text-slate-300 tabular-nums">
                            {ms} ms
                          </span>
                        </div>
                      );
                    })}
                  </div>
                </div>
              </div>
            ) : (
              <div className="rounded border border-[#222834] bg-[#0B0E13] p-6 text-center">
                <p className="text-xs font-medium text-slate-300">
                  Ejecuta una prueba antes y después de activar la Prioridad de Red para
                  ver cómo baja tu Jitter (estabilidad de ping).
                </p>
              </div>
            )}
          </div>

          <div className="border-t border-[#1E242E] pt-3 font-mono text-[11px] text-slate-500">
            Nota: Sin Root no es posible editar parámetros TCP del kernel, pero cortar el tráfico en segundo plano elimina los picos por descargas ocultas.
          </div>
        </div>
      </div>
    </div>
  );
};
