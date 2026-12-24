import React, { useEffect, useRef } from "react";
import { CheckCircle2, Download, X } from "lucide-react";
import type { CleanupResult } from "../types/optimizer";

interface ShareResultModalProps {
  result: CleanupResult;
  deviceName: string;
  onClose: () => void;
}

export const ShareResultModal: React.FC<ShareResultModalProps> = ({
  result,
  deviceName,
  onClose,
}) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [onClose]);

  const gainedGb = (result.ramGainedMb / 1024).toFixed(2);
  const gainedDisplay =
    result.ramGainedMb >= 1024
      ? `+${gainedGb} GB`
      : `+${Math.round(result.ramGainedMb)} MB`;

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const w = 720;
    const h = 860;
    canvas.width = w;
    canvas.height = h;

    // Precision dark surface
    ctx.fillStyle = "#0A0C10";
    ctx.fillRect(0, 0, w, h);

    // Subtle grid border frame
    ctx.strokeStyle = "#222834";
    ctx.lineWidth = 2;
    ctx.strokeRect(24, 24, w - 48, h - 48);

    ctx.fillStyle = "#10B981";
    ctx.font = "bold 20px 'JetBrains Mono', monospace";
    ctx.fillText("DROIDPULSE // HARDWARE BENCHMARK", 54, 78);

    ctx.fillStyle = "#FFFFFF";
    ctx.font = "bold 38px 'IBM Plex Sans', sans-serif";
    ctx.fillText(deviceName, 54, 134);

    ctx.fillStyle = "#94A3B8";
    ctx.font = "20px 'IBM Plex Sans', sans-serif";
    ctx.fillText("Optimización segura por ADB (Sin Root)", 54, 170);

    // Main Metric Box
    ctx.fillStyle = "#11151C";
    ctx.strokeStyle = "#10B981";
    ctx.lineWidth = 2;
    ctx.fillRect(54, 218, 612, 230);
    ctx.strokeRect(54, 218, 612, 230);

    ctx.fillStyle = "#10B981";
    ctx.font = "bold 18px 'JetBrains Mono', monospace";
    ctx.fillText("MEMORIA RAM LIBERADA", 86, 266);

    ctx.fillStyle = "#FFFFFF";
    ctx.font = "bold 88px 'JetBrains Mono', monospace";
    ctx.fillText(gainedDisplay, 86, 366);

    ctx.fillStyle = "#CBD5E1";
    ctx.font = "20px 'JetBrains Mono', monospace";
    ctx.fillText(
      `ANTES: ${Math.round(result.ramBeforeMb)} MB   ->   AHORA: ${Math.round(
        result.ramAfterMb
      )} MB LIBRES`,
      86,
      416
    );

    // Two bottom telemetry blocks
    drawMetricBox(
      ctx,
      54,
      476,
      294,
      190,
      "APPS ELIMINADAS",
      `${result.removed.length}`,
      "Con respaldo reversible",
      "#38BDF8"
    );
    drawMetricBox(
      ctx,
      372,
      476,
      294,
      190,
      "TEMPERATURA",
      `${result.tempAfterC} °C`,
      `Antes: ${result.tempBeforeC} °C`,
      "#10B981"
    );

    ctx.fillStyle = "#E2E8F0";
    ctx.font = "bold 22px 'IBM Plex Sans', sans-serif";
    ctx.fillText("Listo para Free Fire, COD Mobile y PUBG", 54, 748);
    ctx.fillStyle = "#64748B";
    ctx.font = "18px 'JetBrains Mono', monospace";
    ctx.fillText("github.com/jose-seminario/droidpulse-optimizer", 54, 786);
  }, [result, deviceName, gainedDisplay]);

  const handleDownload = () => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const url = canvas.toDataURL("image/png");
    const a = document.createElement("a");
    a.href = url;
    a.download = `droidpulse-resultado-${Date.now()}.png`;
    a.click();
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-4">
      <div
        role="dialog"
        aria-modal="true"
        className="relative w-full max-w-lg rounded-md border border-[#2A3241] bg-[#11151C] p-5 shadow-2xl"
      >
        <button
          onClick={onClose}
          aria-label="Cerrar"
          className="btn-tactile absolute right-4 top-4 rounded border border-[#252C38] bg-[#0B0E13] p-1.5 text-slate-400 hover:text-white"
        >
          <X className="h-4 w-4" />
        </button>

        <div className="mb-4 flex items-center gap-2.5">
          <CheckCircle2 className="h-5 w-5 text-emerald-400" />
          <div>
            <h2 className="text-base font-bold text-white">
              Limpieza completada
            </h2>
            <p className="text-xs text-slate-400 tabular-nums">
              {gainedDisplay} de RAM libre • {result.removed.length} apps limpiadas
              {result.failed.length > 0 ? ` • ${result.failed.length} fallaron` : ""}
            </p>
          </div>
        </div>

        {result.failed.length > 0 && (
          <div className="mb-3 rounded border border-amber-500/35 bg-amber-500/10 p-2.5 text-[11px] text-amber-200">
            <p className="font-semibold">No se pudieron modificar:</p>
            <ul className="mt-1 max-h-20 list-disc overflow-y-auto pl-4 font-mono">
              {result.failed.map((f, idx) => (
                <li key={idx}>{f}</li>
              ))}
            </ul>
          </div>
        )}

        <div className="overflow-hidden rounded border border-[#222834] bg-[#0A0C10]">
          <canvas
            ref={canvasRef}
            className="mx-auto max-h-[360px] w-auto object-contain"
          />
        </div>

        <button
          onClick={handleDownload}
          className="btn-tactile mt-4 inline-flex w-full items-center justify-center gap-2 rounded bg-emerald-500 px-4 py-2.5 text-xs font-bold text-slate-950 hover:bg-emerald-400"
        >
          <Download className="h-4 w-4" />
          Descargar imagen PNG para TikTok / WhatsApp
        </button>
      </div>
    </div>
  );
};

function drawMetricBox(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  title: string,
  value: string,
  sub: string,
  accent: string
) {
  ctx.fillStyle = "#11151C";
  ctx.strokeStyle = "#222834";
  ctx.lineWidth = 2;
  ctx.fillRect(x, y, w, h);
  ctx.strokeRect(x, y, w, h);

  ctx.fillStyle = accent;
  ctx.font = "bold 16px 'JetBrains Mono', monospace";
  ctx.fillText(title, x + 22, y + 42);

  ctx.fillStyle = "#FFFFFF";
  ctx.font = "bold 54px 'JetBrains Mono', monospace";
  ctx.fillText(value, x + 22, y + 114);

  ctx.fillStyle = "#94A3B8";
  ctx.font = "17px 'IBM Plex Sans', sans-serif";
  ctx.fillText(sub, x + 22, y + 154);
}
