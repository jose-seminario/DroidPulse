import React, { useState } from "react";
import {
  Usb,
  Wifi,
  CheckCircle2,
  AlertTriangle,
  Play,
  ChevronRight,
  ShieldAlert,
  Smartphone,
  BookOpen,
} from "lucide-react";
import { BRAND_GUIDES, type BrandGuide } from "../data/bloatwareDb";
import type { ConnectionState } from "../types/optimizer";
import { MascotGuide } from "./MascotGuide";
import { bridge } from "../services/bridge";

interface ConnectionScreenProps {
  connection: ConnectionState;
  onStartDemo: () => void;
  onForceRefresh: () => void;
  onOpenGuide: () => void;
}

export const ConnectionScreen: React.FC<ConnectionScreenProps> = ({
  connection,
  onStartDemo,
  onForceRefresh,
  onOpenGuide,
}) => {
  const [selectedBrand, setSelectedBrand] = useState<BrandGuide["id"]>("xiaomi");
  const [modeTab, setModeTab] = useState<"usb" | "wireless">("usb");

  const [pairAddr, setPairAddr] = useState("");
  const [pairCode, setPairCode] = useState("");
  const [connectAddr, setConnectAddr] = useState("");
  const [wirelessMsg, setWirelessMsg] = useState<string | null>(null);
  const [wirelessBusy, setWirelessBusy] = useState(false);

  const guide =
    BRAND_GUIDES.find((g) => g.id === selectedBrand) ?? BRAND_GUIDES[0];

  const mascotMood =
    connection.status === "unauthorized"
      ? "guiding"
      : connection.status === "no_adb"
      ? "alert"
      : "waiting";

  const mascotText =
    connection.status === "unauthorized"
      ? "Mira la pantalla de tu celular y presiona 'Permitir' en el aviso de Depuración USB."
      : connection.status === "offline"
      ? "Cable detectado en modo carga. Cambia la notificación USB a 'Transferencia de archivos'."
      : "Conecta el celular por cable USB o Depuración Inalámbrica. Entrará automáticamente al detectarse.";

  const handlePair = async () => {
    setWirelessBusy(true);
    setWirelessMsg(null);
    try {
      const res = await bridge.wirelessPair(pairAddr, pairCode);
      setWirelessMsg(res);
    } catch (e) {
      setWirelessMsg(String(e));
    } finally {
      setWirelessBusy(false);
    }
  };

  const handleConnect = async () => {
    setWirelessBusy(true);
    setWirelessMsg(null);
    try {
      const res = await bridge.wirelessConnect(connectAddr);
      setWirelessMsg(res);
      onForceRefresh();
    } catch (e) {
      setWirelessMsg(String(e));
    } finally {
      setWirelessBusy(false);
    }
  };

  return (
    <div className="mx-auto flex min-h-screen max-w-5xl flex-col justify-center gap-5 px-6 py-8">
      {/* Top Bar */}
      <div className="flex flex-col justify-between gap-4 border-b border-[#222834] pb-5 sm:flex-row sm:items-end">
        <div className="flex items-start gap-3">
          <div className="mt-1 flex h-9 w-9 items-center justify-center rounded border border-emerald-500/40 bg-emerald-500/10 text-emerald-400">
            <Smartphone className="h-5 w-5" strokeWidth={1.75} />
          </div>
          <div>
            <h1 className="text-2xl font-bold tracking-tight text-white">
              DroidPulse Optimizer
            </h1>
            <p className="mt-0.5 text-sm text-slate-400">
              Diagnóstico ADB, limpieza segura y ajuste gamer para Android sin Root.
            </p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <button
            onClick={onOpenGuide}
            className="guide-heartbeat btn-tactile inline-flex items-center gap-2 rounded border border-amber-400/70 bg-amber-400 px-4 py-2.5 text-xs font-extrabold uppercase tracking-wider text-slate-950 hover:bg-amber-300"
          >
            <span className="h-2 w-2 rounded-full bg-slate-950" />
            <BookOpen className="h-3.5 w-3.5" />
            GUÍA
          </button>

          <button
            onClick={onStartDemo}
            className="btn-tactile inline-flex items-center gap-2 rounded border border-[#2C3444] bg-[#141923] px-4 py-2.5 text-xs font-semibold text-slate-200 hover:border-emerald-500/50 hover:text-white"
          >
            <Play className="h-3.5 w-3.5 text-emerald-400" />
            Abrir vista previa (Modo Demo)
          </button>
        </div>
      </div>

      <MascotGuide mood={mascotMood} message={mascotText} />

      {/* Live ADB Status Strip */}
      <div
        className={`flex items-center justify-between rounded-md border px-4 py-3 ${
          connection.status === "unauthorized"
            ? "border-amber-500/40 bg-amber-500/5"
            : connection.status === "no_adb"
            ? "border-rose-500/40 bg-rose-500/5"
            : "border-[#222834] bg-[#11151C]"
        }`}
      >
        <div className="flex items-center gap-3">
          {connection.status === "unauthorized" ? (
            <AlertTriangle className="h-4 w-4 shrink-0 text-amber-400" />
          ) : connection.status === "no_adb" ? (
            <ShieldAlert className="h-4 w-4 shrink-0 text-rose-400" />
          ) : (
            <span className="h-2 w-2 shrink-0 rounded-full bg-sky-400" />
          )}
          <div>
            <p className="text-sm font-semibold text-slate-100">
              {connection.message}
            </p>
            <p className="text-xs text-slate-500">
              Detección continua activa cada 1.8 s.
            </p>
          </div>
        </div>
        <span className="hidden rounded border border-[#222834] bg-[#0B0E13] px-2.5 py-1 font-mono text-[11px] uppercase text-slate-400 sm:inline-block">
          {connection.status}
        </span>
      </div>

      {/* Main Connection Panel */}
      <div className="rounded-md border border-[#222834] bg-[#11151C] p-5">
        <div className="mb-5 flex flex-wrap items-center justify-between gap-3 border-b border-[#222834] pb-4">
          <div className="inline-flex rounded border border-[#222834] bg-[#0A0C10] p-0.5">
            <button
              onClick={() => setModeTab("usb")}
              className={`btn-tactile flex items-center gap-2 rounded-sm px-3.5 py-1.5 text-xs font-semibold ${
                modeTab === "usb"
                  ? "bg-[#1B222E] text-white"
                  : "text-slate-400 hover:text-slate-200"
              }`}
            >
              <Usb className="h-3.5 w-3.5 text-emerald-400" />
              Cable USB
            </button>
            <button
              onClick={() => setModeTab("wireless")}
              className={`btn-tactile flex items-center gap-2 rounded-sm px-3.5 py-1.5 text-xs font-semibold ${
                modeTab === "wireless"
                  ? "bg-[#1B222E] text-white"
                  : "text-slate-400 hover:text-slate-200"
              }`}
            >
              <Wifi className="h-3.5 w-3.5 text-sky-400" />
              Sin Cable (Wireless Debugging)
            </button>
          </div>

          {modeTab === "usb" && (
            <div className="flex flex-wrap gap-1.5">
              {BRAND_GUIDES.map((b) => (
                <button
                  key={b.id}
                  onClick={() => setSelectedBrand(b.id)}
                  className={`btn-tactile rounded border px-2.5 py-1 text-xs font-medium ${
                    selectedBrand === b.id
                      ? "border-emerald-500/50 bg-emerald-500/10 text-emerald-300"
                      : "border-[#222834] bg-[#0B0E13] text-slate-400 hover:text-slate-200"
                  }`}
                >
                  {b.name}
                </button>
              ))}
            </div>
          )}
        </div>

        {modeTab === "usb" ? (
          <div className="grid gap-5 md:grid-cols-3">
            <div className="space-y-2.5 md:col-span-2">
              <div className="flex items-center gap-2">
                <h2 className="text-base font-bold text-white">{guide.name}</h2>
                <span className="rounded border border-[#222834] bg-[#0B0E13] px-2 py-0.5 font-mono text-[11px] text-slate-400">
                  {guide.badge}
                </span>
              </div>

              <div className="divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
                {guide.steps.map((step, i) => (
                  <div key={i} className="flex items-start gap-3 px-3.5 py-3">
                    <span className="mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded bg-[#181E29] font-mono text-[11px] font-bold text-emerald-400">
                      {i + 1}
                    </span>
                    <p className="text-[13px] leading-relaxed text-slate-300">
                      {step}
                    </p>
                  </div>
                ))}
              </div>
            </div>

            <div className="flex flex-col justify-between rounded border border-[#222834] bg-[#0B0E13] p-4">
              <div>
                <span className="font-mono text-[10px] font-semibold uppercase tracking-wider text-amber-400">
                  Nota técnica
                </span>
                <p className="mt-2 text-[13px] leading-relaxed text-slate-300">
                  {guide.extraTip}
                </p>
              </div>
              <div className="mt-5 border-t border-[#1E242E] pt-3">
                <div className="flex items-center gap-2 text-xs font-semibold text-emerald-400">
                  <CheckCircle2 className="h-3.5 w-3.5" />
                  Respaldo automático antes de editar
                </div>
                <p className="mt-1 text-xs text-slate-500">
                  No requiere Root ni altera la garantía del fabricante.
                </p>
              </div>
            </div>
          </div>
        ) : (
          <div className="grid gap-4 md:grid-cols-2">
            <div className="space-y-3 rounded border border-[#222834] bg-[#0B0E13] p-4">
              <h3 className="text-xs font-bold uppercase tracking-wider text-sky-400">
                1. Emparejar dispositivo (Android 11+)
              </h3>
              <p className="text-xs text-slate-400">
                Abre <strong>Opciones de desarrollador → Depuración inalámbrica → Vincular con código</strong>.
              </p>
              <input
                type="text"
                value={pairAddr}
                onChange={(e) => setPairAddr(e.target.value)}
                placeholder="IP:Puerto (ej. 192.168.1.45:37123)"
                className="w-full rounded border border-[#252C38] bg-[#11151C] px-3 py-2 font-mono text-xs text-white placeholder:text-slate-600 focus:border-sky-500 focus:outline-none"
              />
              <input
                type="text"
                value={pairCode}
                onChange={(e) => setPairCode(e.target.value)}
                placeholder="Código de 6 dígitos (ej. 482910)"
                className="w-full rounded border border-[#252C38] bg-[#11151C] px-3 py-2 font-mono text-xs text-white placeholder:text-slate-600 focus:border-sky-500 focus:outline-none"
              />
              <button
                onClick={handlePair}
                disabled={wirelessBusy}
                className="btn-tactile inline-flex w-full items-center justify-center gap-1.5 rounded bg-sky-500 px-3 py-2 text-xs font-bold text-slate-950 hover:bg-sky-400 disabled:opacity-50"
              >
                Emparejar <ChevronRight className="h-3.5 w-3.5" />
              </button>
            </div>

            <div className="space-y-3 rounded border border-[#222834] bg-[#0B0E13] p-4">
              <h3 className="text-xs font-bold uppercase tracking-wider text-emerald-400">
                2. Conectar por Wi-Fi
              </h3>
              <p className="text-xs text-slate-400">
                Introduce la <strong>IP y puerto principal</strong> que figura en la pantalla de Depuración inalámbrica.
              </p>
              <input
                type="text"
                value={connectAddr}
                onChange={(e) => setConnectAddr(e.target.value)}
                placeholder="IP:Puerto (ej. 192.168.1.45:41890)"
                className="w-full rounded border border-[#252C38] bg-[#11151C] px-3 py-2 font-mono text-xs text-white placeholder:text-slate-600 focus:border-emerald-500 focus:outline-none"
              />
              <button
                onClick={handleConnect}
                disabled={wirelessBusy}
                className="btn-tactile inline-flex w-full items-center justify-center gap-1.5 rounded bg-emerald-500 px-3 py-2 text-xs font-bold text-slate-950 hover:bg-emerald-400 disabled:opacity-50"
              >
                Conectar <Wifi className="h-3.5 w-3.5" />
              </button>
              {wirelessMsg && (
                <p className="rounded border border-[#222834] bg-[#11151C] p-2.5 font-mono text-[11px] text-slate-300">
                  {wirelessMsg}
                </p>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
