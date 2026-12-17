use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::process::Command;
use tauri::{AppHandle, Manager};

#[cfg(target_os = "windows")]
use std::os::windows::process::CommandExt;

#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x0800_0000;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectionState {
    pub status: String, // "disconnected" | "unauthorized" | "offline" | "ready" | "no_adb"
    pub serial: Option<String>,
    pub brand: Option<String>,
    pub model: Option<String>,
    pub android_version: Option<String>,
    pub is_wireless: bool,
    pub xiaomi_security_missing: bool,
    pub lock_warnings: Vec<String>,
    pub message: String,
}

pub fn resolve_adb_path(app: &AppHandle) -> PathBuf {
    #[cfg(target_os = "windows")]
    let candidates = [
        "resources/adb/adb.exe",
        "adb/adb.exe",
        "adb.exe",
        "resources/adb/adb",
    ];
    #[cfg(not(target_os = "windows"))]
    let candidates = ["resources/adb/adb", "adb/adb", "adb", "resources/adb/adb.exe"];

    for rel in candidates {
        if let Ok(path) = app
            .path()
            .resolve(rel, tauri::path::BaseDirectory::Resource)
        {
            if path.exists() {
                return path;
            }
        }
    }

    PathBuf::from("adb")
}

pub fn run_adb_raw(app: &AppHandle, args: &[&str]) -> Result<String, String> {
    let adb_path = resolve_adb_path(app);
    let mut cmd = Command::new(&adb_path);
    cmd.args(args);

    #[cfg(target_os = "windows")]
    {
        cmd.creation_flags(CREATE_NO_WINDOW);
    }

    let output = cmd.output().map_err(|e| {
        if e.kind() == std::io::ErrorKind::NotFound {
            "ADB_NOT_FOUND: No se encontró adb.exe empaquetado ni en el sistema.".to_string()
        } else {
            format!("Error ejecutando ADB: {}", e)
        }
    })?;

    let stdout = String::from_utf8_lossy(&output.stdout).trim().to_string();
    let stderr = String::from_utf8_lossy(&output.stderr).trim().to_string();

    if output.status.success() {
        Ok(stdout)
    } else if !stderr.is_empty() {
        Err(stderr)
    } else if !stdout.is_empty() {
        Err(stdout)
    } else {
        Err(format!("ADB falló con código {:?}", output.status.code()))
    }
}

pub fn run_adb_device(app: &AppHandle, serial: &str, args: &[&str]) -> Result<String, String> {
    let mut full_args = Vec::with_capacity(args.len() + 2);
    full_args.push("-s");
    full_args.push(serial);
    full_args.extend_from_slice(args);
    run_adb_raw(app, &full_args)
}

pub fn run_shell(app: &AppHandle, serial: &str, shell_cmd: &str) -> Result<String, String> {
    run_adb_device(app, serial, &["shell", shell_cmd])
}

fn get_prop(app: &AppHandle, serial: &str, prop: &str) -> String {
    run_adb_device(app, serial, &["shell", "getprop", prop])
        .unwrap_or_default()
        .trim()
        .to_string()
}

pub fn check_connection_status(app: &AppHandle) -> ConnectionState {
    let devices_out = match run_adb_raw(app, &["devices"]) {
        Ok(out) => out,
        Err(err) if err.starts_with("ADB_NOT_FOUND") => {
            return ConnectionState {
                status: "no_adb".into(),
                serial: None,
                brand: None,
                model: None,
                android_version: None,
                is_wireless: false,
                xiaomi_security_missing: false,
                lock_warnings: vec![],
                message: "No se encontró adb.exe en los recursos de la app.".into(),
            };
        }
        Err(err) => {
            return ConnectionState {
                status: "disconnected".into(),
                serial: None,
                brand: None,
                model: None,
                android_version: None,
                is_wireless: false,
                xiaomi_security_missing: false,
                lock_warnings: vec![],
                message: format!("Esperando servicio ADB ({})", err),
            };
        }
    };

    let mut found: Option<(String, String)> = None;
    for line in devices_out.lines().skip(1) {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let parts: Vec<&str> = trimmed.split_whitespace().collect();
        if parts.len() >= 2 {
            let serial = parts[0].to_string();
            let state = parts[1].to_string();
            if state == "device" {
                found = Some((serial, state));
                break;
            }
            if found.is_none() {
                found = Some((serial, state));
            }
        }
    }

    let Some((serial, state)) = found else {
        return ConnectionState {
            status: "disconnected".into(),
            serial: None,
            brand: None,
            model: None,
            android_version: None,
            is_wireless: false,
            xiaomi_security_missing: false,
            lock_warnings: vec![],
            message: "Conecta tu celular con el cable USB o usa Depuración Inalámbrica.".into(),
        };
    };

    let is_wireless = serial.contains(':');

    if state == "unauthorized" {
        return ConnectionState {
            status: "unauthorized".into(),
            serial: Some(serial),
            brand: None,
            model: None,
            android_version: None,
            is_wireless,
            xiaomi_security_missing: false,
            lock_warnings: vec![],
            message: "Mira la pantalla de tu celular y acepta '¿Permitir depuración USB?'.".into(),
        };
    }

    if state != "device" {
        return ConnectionState {
            status: "offline".into(),
            serial: Some(serial),
            brand: None,
            model: None,
            android_version: None,
            is_wireless,
            xiaomi_security_missing: false,
            lock_warnings: vec![],
            message: "El teléfono aparece desconectado o cargando. Cambia el modo USB a 'Transferencia de archivos'.".into(),
        };
    }

    let brand_raw = get_prop(app, &serial, "ro.product.brand");
    let model = get_prop(app, &serial, "ro.product.model");
    let android_version = get_prop(app, &serial, "ro.build.version.release");
    let brand_lower = brand_raw.to_lowercase();

    let mut lock_warnings = Vec::new();
    let carrier = get_prop(app, &serial, "ro.boot.carrier");
    if !carrier.is_empty() && carrier != "retla" && carrier != "open" && carrier != "reteu" {
        lock_warnings.push(format!(
            "Operadora detectada ({}) — Algunas apps de operadora pueden restaurarse tras actualizar.",
            carrier
        ));
    }

    // Check Device Owner / MDM lock
    if let Ok(dpm) = run_shell(app, &serial, "dumpsys device_policy | grep -i 'Device Owner'") {
        if dpm.contains("ComponentInfo") {
            lock_warnings.push("Bloqueo empresarial/MDM (Device Owner) activo en este equipo.".into());
        }
    }

    // Check Xiaomi extra security permission for modifying settings via ADB
    let mut xiaomi_security_missing = false;
    if brand_lower.contains("xiaomi")
        || brand_lower.contains("redmi")
        || brand_lower.contains("poco")
    {
        let current_scale = run_shell(
            app,
            &serial,
            "settings get global window_animation_scale",
        )
        .unwrap_or_else(|_| "1.0".into());
        let val = if current_scale.trim().parse::<f32>().is_ok() {
            current_scale.trim()
        } else {
            "1.0"
        };
        // Non-destructive no-op write to detect missing "USB debugging (Security settings)"
        let test_write = run_shell(
            app,
            &serial,
            &format!("settings put global window_animation_scale {}", val),
        );
        if test_write.is_err() {
            xiaomi_security_missing = true;
            lock_warnings.push(
                "Xiaomi detectado: activa 'Depuración USB (Ajustes de seguridad)' en Opciones de desarrollador para usar Modo Juego y Red."
                    .into(),
            );
        }
    }

    ConnectionState {
        status: "ready".into(),
        serial: Some(serial),
        brand: Some(brand_raw),
        model: Some(if model.is_empty() {
            "Android".into()
        } else {
            model
        }),
        android_version: Some(android_version),
        is_wireless,
        xiaomi_security_missing,
        lock_warnings,
        message: "TELÉFONO LISTO".into(),
    }
}

pub fn wireless_pair(app: &AppHandle, address: &str, code: &str) -> Result<String, String> {
    let addr = address.trim();
    let pin = code.trim();
    let valid_addr = addr.contains(':')
        && addr
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == ':');
    let valid_pin = pin.len() >= 4 && pin.len() <= 8 && pin.chars().all(|c| c.is_ascii_digit());
    if !valid_addr || !valid_pin {
        return Err("Ingresa IP:Puerto válido (ej. 192.168.1.50:37123) y el código numérico de 6 dígitos.".into());
    }
    run_adb_raw(app, &["pair", addr, pin])
}

pub fn wireless_connect(app: &AppHandle, address: &str) -> Result<String, String> {
    let addr = address.trim();
    let valid_addr = addr.contains(':')
        && addr
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == ':');
    if !valid_addr {
        return Err("Ingresa IP:Puerto válido (ej. 192.168.1.50:41234).".into());
    }
    let out = run_adb_raw(app, &["connect", addr])?;
    if out.to_lowercase().contains("failed") || out.to_lowercase().contains("cannot") {
        Err(out)
    } else {
        Ok(out)
    }
}
