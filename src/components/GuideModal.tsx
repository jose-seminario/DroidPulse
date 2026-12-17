import React, { useEffect } from "react";
import {
  Activity,
  BookOpen,
  Gauge,
  Globe,
  RotateCcw,
  ShieldAlert,
  ShieldCheck,
  TrafficCone,
  Usb,
  X,
} from "lucide-react";

interface GuideModalProps {
  onClose: () => void;
}

const SECTIONS = [
  {
    icon: <Activity className="h-4 w-4 text-emerald-400" />,
    title: "Radiografía",
    desc: "Lee RAM libre, almacenamiento, temperatura en tiempo real, juegos detectados y qué apps están consumiendo memoria. Incluye botón directo para liberar RAM.",
  },
  {
    icon: <TrafficCone className="h-4 w-4 text-emerald-400" />,
    title: "Semáforo Estricto",
    desc: "Verde: basura segura (1 clic). Amarillo: apps opcionales que tú eliges (en Modo Avanzado). Rojo: sistema vital bloqueado en Rust para no dañar tu teléfono.",
  },
  {
    icon: <Globe className="h-4 w-4 text-sky-400" />,
    title: "Red y Ping",
    desc: "Bloquea tráfico de fondo (netpolicy) dejando libre a tu juego, cambia tu DNS privado (Cloudflare/AdGuard/Google) y mide Ping y Jitter desde el celular.",
  },
  {
    icon: <Gauge className="h-4 w-4 text-emerald-400" />,
    title: "Modo Juego Turbo",
    desc: "Reduce temporalmente la resolución al 75% para aliviar la GPU, pre-compila el juego, pausa apps pesadas y vuelve a la normalidad con 1 clic.",
  },
  {
    icon: <ShieldAlert className="h-4 w-4 text-amber-400" />,
    title: "Escáner de Seguridad",
    desc: "Detecta APKs instalados fuera de Play Store con permisos sensibles (Accesibilidad, leer SMS o superponerse en pantalla).",
  },
];

export const GuideModal: React.FC<GuideModalProps> = ({ onClose }) => {
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [onClose]);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-4">
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby="guide-title"
        className="relative max-h-[90vh] w-full max-w-2xl overflow-y-auto rounded-md border border-[#2A3241] bg-[#11151C] p-5 shadow-2xl"
      >
        <button
          onClick={onClose}
          aria-label="Cerrar guía"
          className="btn-tactile absolute right-4 top-4 rounded border border-[#252C38] bg-[#0B0E13] p-1.5 text-slate-400 hover:text-white"
        >
          <X className="h-4 w-4" />
        </button>

        {/* Header */}
        <div className="flex items-center gap-2.5 border-b border-[#222834] pb-3.5 pr-10">
          <div className="flex h-8 w-8 items-center justify-center rounded border border-amber-500/40 bg-amber-500/10 text-amber-400">
            <BookOpen className="h-4 w-4" />
          </div>
          <div>
            <h2 id="guide-title" className="text-base font-bold text-white">
              Guía Rápida — Cómo usar DroidPulse
            </h2>
            <p className="text-xs text-slate-400">
              Lectura de 20 segundos antes de empezar. Sin Root y 100% reversible.
            </p>
          </div>
        </div>

        <div className="mt-4 space-y-4">
          {/* Step 1: First-time setup */}
          <section className="rounded border border-[#222834] bg-[#0B0E13] p-3.5">
            <div className="mb-2 flex items-center gap-2">
              <Usb className="h-4 w-4 text-sky-400" />
              <h3 className="text-xs font-bold uppercase tracking-wider text-sky-300">
                1. Antes de conectar (solo la primera vez)
              </h3>
            </div>
            <ol className="space-y-1.5 text-xs text-slate-300">
              <li>
                <strong className="text-white">1.</strong> En tu celular activa{" "}
                <strong>Opciones de desarrollador → Depuración USB</strong>{" "}
                (en Xiaomi activa también <em>Ajustes de seguridad</em>).
              </li>
              <li>
                <strong className="text-white">2.</strong> Conecta el cable en modo{" "}
                <strong>Transferencia de archivos</strong> (o usa{" "}
                <em>Sin Cable / Wireless Debugging</em> por Wi-Fi).
              </li>
              <li>
                <strong className="text-white">3.</strong> Acepta el aviso{" "}
                <strong>"¿Permitir depuración USB?"</strong> en la pantalla del teléfono. ¡Listo!
              </li>
            </ol>
          </section>

          {/* Step 2: What each module does */}
          <section>
            <h3 className="mb-2 font-mono text-[11px] font-semibold uppercase tracking-wider text-slate-400">
              2. Qué hace cada herramienta
            </h3>
            <div className="divide-y divide-[#1E242E] rounded border border-[#222834] bg-[#0B0E13]">
              {SECTIONS.map((item) => (
                <div key={item.title} className="flex items-start gap-3 px-3.5 py-2.5">
                  <div className="mt-0.5 shrink-0">{item.icon}</div>
                  <div>
                    <p className="text-xs font-bold text-white">{item.title}</p>
                    <p className="mt-0.5 text-xs leading-relaxed text-slate-400">
                      {item.desc}
                    </p>
                  </div>
                </div>
              ))}
            </div>
          </section>

          {/* Step 3: Safety net */}
          <section className="flex flex-col gap-2 rounded border border-emerald-500/30 bg-emerald-500/5 p-3.5 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex items-start gap-2.5">
              <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-emerald-400" />
              <div>
                <p className="text-xs font-bold text-emerald-300">
                  Respaldo automático + Botón "Me arrepentí"
                </p>
                <p className="mt-0.5 text-xs text-slate-300">
                  Antes de aplicar cambios se guarda un respaldo en tu PC. Puedes simular primero o presionar{" "}
                  <span className="inline-flex items-center gap-1 font-semibold text-rose-300">
                    <RotateCcw className="h-3 w-3" /> Me arrepentí
                  </span>{" "}
                  para restaurar apps, pantalla y red al instante.
                </p>
              </div>
            </div>
            <button
              onClick={onClose}
              className="btn-tactile shrink-0 rounded bg-emerald-500 px-4 py-2 text-xs font-bold text-slate-950 hover:bg-emerald-400"
            >
              Entendido
            </button>
          </section>
        </div>
      </div>
    </div>
  );
};
