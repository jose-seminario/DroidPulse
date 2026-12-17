import React from "react";
import { AlertTriangle, Search, ShieldAlert, ShieldCheck, Trash2 } from "lucide-react";
import type { SecurityFinding } from "../types/optimizer";

interface SecurityScannerProps {
  findings: SecurityFinding[];
  scanning: boolean;
  onScan: () => void;
  onRemoveRiskyApp: (pkg: string) => void;
}

export const SecurityScanner: React.FC<SecurityScannerProps> = ({
  findings,
  scanning,
  onScan,
  onRemoveRiskyApp,
}) => {
  return (
    <div className="space-y-4">
      <div className="flex flex-col justify-between gap-3 rounded-md border border-[#222834] bg-[#11151C] p-4 sm:flex-row sm:items-center">
        <div>
          <h2 className="flex items-center gap-2 text-base font-bold text-white">
            <ShieldAlert className="h-4 w-4 text-amber-400" />
            Escáner de Permisos Peligrosos
          </h2>
          <p className="mt-0.5 text-xs text-slate-400">
            Revisa APKs instalados fuera de Play Store y permisos críticos (Accesibilidad, leer SMS, dibujar en pantalla).
          </p>
        </div>
        <button
          onClick={onScan}
          disabled={scanning}
          className="btn-tactile inline-flex shrink-0 items-center gap-1.5 rounded border border-[#2C3444] bg-[#0B0E13] px-3.5 py-2 text-xs font-semibold text-slate-200 hover:border-amber-500/50 hover:text-white disabled:opacity-50"
        >
          <Search className={`h-3.5 w-3.5 ${scanning ? "animate-spin" : ""}`} />
          {scanning ? "Analizando..." : "Re-escanear equipo"}
        </button>
      </div>

      {findings.length === 0 ? (
        <div className="flex flex-col items-center justify-center rounded-md border border-[#222834] bg-[#11151C] p-10 text-center">
          <ShieldCheck className="h-8 w-8 text-emerald-400" />
          <p className="mt-3 text-sm font-bold text-white">
            Sin alertas de seguridad
          </p>
          <p className="mt-1 max-w-md text-xs text-slate-400">
            Las apps instaladas no presentan combinaciones de permisos invasivos fuera de Play Store.
          </p>
        </div>
      ) : (
        <div className="grid gap-3 md:grid-cols-2">
          {findings.map((f) => (
            <div
              key={f.package}
              className="flex flex-col justify-between rounded-md border border-rose-500/35 bg-[#11151C] p-4"
            >
              <div>
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <span
                      className={`inline-block rounded px-1.5 py-0.5 font-mono text-[10px] font-bold uppercase ${
                        f.riskLevel === "high"
                          ? "bg-rose-500/20 text-rose-300"
                          : "bg-amber-500/20 text-amber-300"
                      }`}
                    >
                      {f.riskLevel === "high" ? "Riesgo alto" : "Precaución"}
                    </span>
                    <p className="mt-1.5 truncate font-mono text-xs font-bold text-white">
                      {f.package}
                    </p>
                    <p className="text-[11px] text-slate-400">
                      Origen: <span className="text-slate-200">{f.installer}</span>
                    </p>
                  </div>

                  <button
                    onClick={() => onRemoveRiskyApp(f.package)}
                    className="btn-tactile inline-flex shrink-0 items-center gap-1 rounded bg-rose-500 px-2.5 py-1.5 text-xs font-bold text-white hover:bg-rose-400"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                    Desinstalar
                  </button>
                </div>

                <p className="mt-2.5 text-xs leading-relaxed text-slate-300">
                  {f.summary}
                </p>
              </div>

              <div className="mt-3 flex flex-wrap gap-1.5 border-t border-[#1E242E] pt-3">
                {f.dangerousPermissions.map((p) => (
                  <span
                    key={p}
                    className="inline-flex items-center gap-1 rounded border border-[#252C38] bg-[#0B0E13] px-2 py-0.5 text-[11px] font-medium text-rose-300"
                  >
                    <AlertTriangle className="h-3 w-3" />
                    {p}
                  </span>
                ))}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
};
