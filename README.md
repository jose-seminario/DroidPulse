# ⚡ DroidPulse Optimizer

Optimizador gamer e inteligente para celulares Android (gama baja/media) desde Windows PC **sin Root**, construido con **Rust + Tauri v2 + React**.

## Características principales
- **Detección automática (USB + Wireless Debugging):** Conecta el cable o vincula por Wi-Fi y detecta marca/modelo con guías paso a paso.
- **Radiografía en vivo:** Muestra RAM libre, almacenamiento, temperatura, avisos de operadora/MDM y juegos instalados.
- **Semáforo Estricto (protegido desde Rust):**
  - 🟢 **Basura segura:** limpieza en 1 clic.
  - 🟡 **Tú decides:** switches individuales con explicación clara.
  - 🔴 **Protegidas:** bloqueadas en backend para evitar daños al sistema.
- **Seguridad total:** Simulador antes de limpiar, respaldo JSON automático y botón **"Me arrepentí"** siempre visible.
- **Modo Juego Turbo:** Reduce resolución proporcionalmente, pre-compila el juego (`cmd package compile -m speed`), pausa apps pesadas y restaura todo en 1 clic.
- **Escáner de Seguridad:** Detecta apps externas con permisos invasivos (Accesibilidad, Overlay, SMS).
- **Tarjeta de resultados:** Genera una imagen PNG lista para compartir en TikTok o WhatsApp.

## Compilación automática en la nube
Al hacer push a GitHub, el workflow `.github/workflows/build.yml` descarga automáticamente `adb.exe` oficial, verifica el código Rust (`cargo check`) y genera un único instalador `.exe` en **Actions → Artifacts**.

## Descargas
Descarga el último instalador para Windows desde [GitHub Releases](https://github.com/jose-seminario/droidpulse-optimizer/releases).

Free code signing provided by [SignPath.io](https://signpath.io), certificate by [SignPath Foundation](https://signpath.org).

## Licencia
Este proyecto está licenciado bajo la [Licencia MIT](LICENSE).
