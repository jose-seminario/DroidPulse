export interface BrandGuide {
  id: "xiaomi" | "samsung" | "motorola" | "generic";
  name: string;
  badge: string;
  steps: string[];
  extraTip: string;
}

export const BRAND_GUIDES: BrandGuide[] = [
  {
    id: "xiaomi",
    name: "Xiaomi / Redmi / POCO",
    badge: "MIUI / HyperOS",
    steps: [
      "Ve a Ajustes → Sobre el teléfono y toca 7 veces en 'Versión de MIUI / HyperOS'.",
      "Entra a Ajustes adicionales → Opciones de desarrollador.",
      "Activa 'Depuración USB' y también 'Depuración USB (Ajustes de seguridad)'.",
      "Conecta el cable y acepta el aviso en la pantalla del celular.",
    ],
    extraTip:
      "Xiaomi pide el segundo interruptor ('Ajustes de seguridad') para permitir el Modo Juego y ahorro de RAM.",
  },
  {
    id: "samsung",
    name: "Samsung Galaxy",
    badge: "One UI",
    steps: [
      "Ve a Ajustes → Acerca del teléfono → Información de software.",
      "Toca 7 veces en 'Número de compilación' hasta ver 'Se activó el modo desarrollador'.",
      "Regresa a Ajustes → Opciones de desarrollador y activa 'Depuración USB'.",
      "Conecta el cable y marca 'Permitir siempre desde esta computadora'.",
    ],
    extraTip:
      "Si Samsung solo carga, baja la barra de notificaciones y cambia USB a 'Transferencia de archivos'.",
  },
  {
    id: "motorola",
    name: "Motorola",
    badge: "Android Puro / MyUX",
    steps: [
      "Abre Configuración → Acerca del teléfono y toca 7 veces 'Número de compilación'.",
      "Entra a Sistema → Opciones para desarrolladores.",
      "Activa 'Depuración por USB' y conecta el cable.",
      "Acepta la ventana emergente de autorización.",
    ],
    extraTip:
      "En Motorola puedes activar también 'Depuración inalámbrica' para usarlo sin cable la próxima vez.",
  },
  {
    id: "generic",
    name: "Otro Android (Realme, Honor, Vivo)",
    badge: "Android 9 - 15",
    steps: [
      "Abre Ajustes → Acerca del dispositivo y toca 7 veces en 'Número de compilación'.",
      "Busca 'Opciones de desarrollador' dentro de Sistema o Ajustes adicionales.",
      "Activa 'Depuración USB' (y 'Desactivar monitoreo de permisos' si aparece).",
      "Conecta el cable y acepta la huella RSA en pantalla.",
    ],
    extraTip:
      "Nunca actives 'Permitir solo carga' al conectar el cable a la PC.",
  },
];

export const REMOTE_RULES_URL =
  "https://raw.githubusercontent.com/jose-seminario/droidpulse-optimizer/main/src-tauri/resources/bloatware_db.json";
