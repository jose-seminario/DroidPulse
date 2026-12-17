import React from "react";
import type { MascotMood } from "../types/optimizer";

interface MascotGuideProps {
  mood: MascotMood;
  message: string;
}

const MOOD_META: Record<MascotMood, { color: string; status: string }> = {
  waiting: { color: "#38bdf8", status: "EN ESPERA" },
  guiding: { color: "#f59e0b", status: "ACCIÓN REQUERIDA" },
  ready: { color: "#10b981", status: "LISTO" },
  scanning: { color: "#38bdf8", status: "ANALIZANDO" },
  cleaning: { color: "#10b981", status: "LIMPIEZA" },
  network: { color: "#38bdf8", status: "RED Y PING" },
  turbo: { color: "#10b981", status: "MODO JUEGO" },
  celebrating: { color: "#10b981", status: "COMPLETADO" },
  alert: { color: "#ef4444", status: "ALERTA" },
};

export const MascotGuide: React.FC<MascotGuideProps> = ({ mood, message }) => {
  const meta = MOOD_META[mood];

  return (
    <div className="flex items-center gap-3.5 rounded-md border border-[#222834] bg-[#11151C] px-4 py-2.5">
      <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded border border-[#252C38] bg-[#0B0E13]">
        <svg viewBox="0 0 36 36" className="h-6 w-6" aria-hidden="true">
          <line
            x1="18"
            y1="3"
            x2="18"
            y2="8"
            stroke={meta.color}
            strokeWidth="2"
            strokeLinecap="round"
          />
          <circle cx="18" cy="3" r="1.8" fill={meta.color} />
          <rect
            x="6"
            y="8"
            width="24"
            height="21"
            rx="4"
            fill="#141923"
            stroke={meta.color}
            strokeWidth="1.75"
          />
          <rect x="10" y="13" width="16" height="8" rx="2" fill="#090C10" />
          <circle cx="14.5" cy="17" r="1.7" fill={meta.color} />
          <circle cx="21.5" cy="17" r="1.7" fill={meta.color} />
          <line
            x1="14"
            y1="24.5"
            x2="22"
            y2="24.5"
            stroke="#64748b"
            strokeWidth="1.6"
            strokeLinecap="round"
          />
        </svg>
      </div>

      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2">
          <span className="font-mono text-[11px] font-semibold uppercase tracking-wider text-slate-400">
            PulsoBot
          </span>
          <span
            className="inline-flex items-center gap-1.5 rounded px-1.5 py-0.5 font-mono text-[10px] font-semibold uppercase tracking-wide"
            style={{
              backgroundColor: `${meta.color}18`,
              color: meta.color,
            }}
          >
            <span
              className="h-1.5 w-1.5 rounded-full"
              style={{ backgroundColor: meta.color }}
            />
            {meta.status}
          </span>
        </div>
        <p className="mt-0.5 text-[13px] font-medium text-slate-200">{message}</p>
      </div>
    </div>
  );
};
