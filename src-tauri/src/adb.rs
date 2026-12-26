use crate::safety::{is_valid_endpoint, is_valid_serial};
use serde::{Deserialize, Serialize};
use std::io::Read;
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};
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

static CACHED_READY_STATE: OnceLock<Mutex<Option<ConnectionState>>> = OnceLock::new();

fn state_cache() -> &'static Mutex<Option<ConnectionState>> {
    CACHED_READY_STATE.get_or_init(|| Mutex::new(None))
}

pub fn invalidate_connection_cache() {
    if let Ok(mut guard) = state_cache().lock() {
        *guard = None;
    }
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

pub fn run_adb_raw_with_status(app: &AppHandle, args: &[&str]) -> Result<(String, String, bool), String> {
    let adb_path = resolve_adb_path(app);
    let mut cmd = Command::new(&adb_path);
    cmd.args(args)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());

    #[cfg(target_os = "windows")]
    {
        cmd.creation_flags(CREATE_NO_WINDOW);
    }

    let mut child = cmd.spawn().map_err(|e| {
        if e.kind() == std::io::ErrorKind::NotFound {
            "ADB_NOT_FOUND: No se encontró adb.exe empaquetado ni en el sistema.".to_string()
        } else {
            format!("Error ejecutando ADB: {}", e)
        }
    })?;

    let mut out_pipe = child.stdout.take();
    let mut err_pipe = child.stderr.take();

    let out_thread = std::thread::spawn(move || {
        let mut buf = Vec::new();
        if let Some(ref mut p) = out_pipe {
            let _ = p.read_to_end(&mut buf);
        }
        buf
    });

    let err_thread = std::thread::spawn(move || {
        let mut buf = Vec::new();
        if let Some(ref mut p) = err_pipe {
            let _ = p.read_to_end(&mut buf);
        }
        buf
    });

    let timeout = if args.iter().any(|a| a.contains("ping") || a.contains("compile")) {
        Duration::from_secs(30)
    } else {
        Duration::from_secs(20)
    };
    let start = Instant::now();

    let status = loop {
        match child.try_wait() {
            Ok(Some(st)) => break st,
            Ok(None) => {
                if start.elapsed() >= timeout {
                    let _ = child.kill();
                    let _ = child.wait();
                    return Err(
                        "ADB_TIMEOUT: El dispositivo tardó demasiado en responder. Revisa la pantalla del celular o reconecta el cable."
                            .into(),
                    );
                }
                std::thread::sleep(Duration::from_millis(35));
            }
            Err(e) => return Err(format!("Error esperando ADB: {}", e)),
        }
    };

    let out_bytes = out_thread.join().unwrap_or_default();
    let err_bytes = err_thread.join().unwrap_or_default();
    let stdout = String::from_utf8_lossy(&out_bytes).trim().to_string();
    let stderr = String::from_utf8_lossy(&err_bytes).trim().to_string();
    Ok((stdout, stderr, status.success()))
}

pub fn run_adb_raw(app: &AppHandle, args: &[&str]) -> Result<String, String> {
    let (stdout, stderr, ok) = run_adb_raw_with_status(app, args)?;
    if ok {
        Ok(stdout)
    } else if !stderr.is_empty() {
        Err(stderr)
    } else if !stdout.is_empty() {
        Err(stdout)
    } else {
        Err("ADB devolvió un error sin detalle.".into())
    }
}

pub fn run_adb_device(app: &AppHandle, serial: &str, args: &[&str]) -> Result<String, String> {
    if !is_valid_serial(serial) {
        return Err("Serial de dispositivo inválido.".into());
    }
    let mut full_args = Vec::with_capacity(args.len() + 2);
    full_args.push("-s");
    full_args.push(serial);
    full_args.extend_from_slice(args);
    run_adb_raw(app, &full_args)
}

pub fn run_adb_device_with_status(
    app: &AppHandle,
    serial: &str,
    args: &[&str],
) -> Result<(String, String, bool), String> {
    if !is_valid_serial(serial) {
        return Err("Serial de dispositivo inválido.".into());
    }
    let mut full_args = Vec::with_capacity(args.len() + 2);
    full_args.push("-s");
    full_args.push(serial);
    full_args.extend_from_slice(args);
    run_adb_raw_with_status(app, &full_args)
}

pub fn run_shell(app: &AppHandle, serial: &str, shell_cmd: &str) -> Result<String, String> {
    run_adb_device(app, serial, &["shell", shell_cmd])
}

pub fn run_shell_args(app: &AppHandle, serial: &str, args: &[&str]) -> Result<String, String> {
    let mut full_args = Vec::with_capacity(args.len() + 1);
    full_args.push("shell");
    full_args.extend_from_slice(args);
    run_adb_device(app, serial, &full_args)
}

fn get_prop(app: &AppHandle, serial: &str, prop: &str) -> String {
    run_shell_args(app, serial, &["getprop", prop])
        .unwrap_or_default()
        .trim()
        .to_string()
}

pub fn parse_adb_devices_output(devices_out: &str) -> Option<(String, String)> {
    let mut fallback: Option<(String, String)> = None;
    for line in devices_out.lines().skip(1) {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('*') {
            continue;
        }
        let parts: Vec<&str> = trimmed.split_whitespace().collect();
        if parts.len() >= 2 {
            let serial = parts[0].to_string();
            let state = parts[1].to_string();
            if state == "device" {
                return Some((serial, state));
            }
            if fallback.is_none() {
                fallback = Some((serial, state));
            }
        }
    }
    fallback
}

pub fn check_connection_status(app: &AppHandle, force_recheck: bool) -> ConnectionState {
    let devices_out = match run_adb_raw(app, &["devices"]) {
        Ok(out) => out,
        Err(err) if err.starts_with("ADB_NOT_FOUND") => {
            invalidate_connection_cache();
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
            invalidate_connection_cache();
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

    let Some((serial, state)) = parse_adb_devices_output(&devices_out) else {
        invalidate_connection_cache();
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

    let is_wireless = serial.contains(':') || serial.contains("_adb-tls-connect");

    if state == "unauthorized" {
        invalidate_connection_cache();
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
        invalidate_connection_cache();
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

    // Return cached metadata when polling the same connected device so we do NOT spam
    // getprop/dumpsys/settings-put every 2 seconds on the phone (especially on Xiaomi).
    if !force_recheck {
        if let Ok(guard) = state_cache().lock() {
            if let Some(cached) = guard.as_ref() {
                if cached.status == "ready" && cached.serial.as_deref() == Some(serial.as_str()) {
                    return cached.clone();
                }
            }
        }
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
    if let Ok(dpm) = run_shell(app, &serial, "dumpsys device_policy") {
        if dpm
            .lines()
            .any(|l| l.to_lowercase().contains("device owner") && l.contains("ComponentInfo"))
        {
            lock_warnings
                .push("Bloqueo empresarial/MDM (Device Owner) activo en este equipo.".into());
        }
    }

    // Check Xiaomi extra security permission ONCE per connection (or on explicit recheck)
    let mut xiaomi_security_missing = false;
    if brand_lower.contains("xiaomi")
        || brand_lower.contains("redmi")
        || brand_lower.contains("poco")
    {
        let current_scale = run_shell_args(
            app,
            &serial,
            &["settings", "get", "global", "window_animation_scale"],
        )
        .unwrap_or_else(|_| "1.0".into());
        let val = if current_scale.trim().parse::<f32>().is_ok() {
            current_scale.trim()
        } else {
            "1.0"
        };
        let test_write = run_shell_args(
            app,
            &serial,
            &["settings", "put", "global", "window_animation_scale", val],
        );
        if test_write.is_err() {
            xiaomi_security_missing = true;
            lock_warnings.push(
                "Xiaomi detectado: activa 'Depuración USB (Ajustes de seguridad)' en Opciones de desarrollador para usar Modo Juego y Red."
                    .into(),
            );
        }
    }

    let ready = ConnectionState {
        status: "ready".into(),
        serial: Some(serial),
        brand: Some(if brand_raw.is_empty() {
            "Android".into()
        } else {
            brand_raw
        }),
        model: Some(if model.is_empty() {
            "Dispositivo".into()
        } else {
            model
        }),
        android_version: Some(if android_version.is_empty() {
            "?".into()
        } else {
            android_version
        }),
        is_wireless,
        xiaomi_security_missing,
        lock_warnings,
        message: "TELÉFONO LISTO".into(),
    };

    if let Ok(mut guard) = state_cache().lock() {
        *guard = Some(ready.clone());
    }

    ready
}

pub fn wireless_pair(app: &AppHandle, address: &str, code: &str) -> Result<String, String> {
    let addr = address.trim();
    let pin = code.trim();
    let valid_pin = pin.len() >= 4 && pin.len() <= 8 && pin.chars().all(|c| c.is_ascii_digit());
    if !is_valid_endpoint(addr) || !valid_pin {
        return Err(
            "Ingresa IP:Puerto válido (ej. 192.168.1.50:37123) y el código numérico de 6 dígitos."
                .into(),
        );
    }
    let out = run_adb_raw(app, &["pair", addr, pin])?;
    if out.to_lowercase().contains("failed") || out.to_lowercase().contains("error") {
        Err(out)
    } else {
        Ok(out)
    }
}

pub fn wireless_connect(app: &AppHandle, address: &str) -> Result<String, String> {
    let addr = address.trim();
    if !is_valid_endpoint(addr) {
        return Err("Ingresa IP:Puerto válido (ej. 192.168.1.50:41234).".into());
    }
    invalidate_connection_cache();
    let out = run_adb_raw(app, &["connect", addr])?;
    let lower = out.to_lowercase();
    if lower.contains("failed") || lower.contains("cannot") || lower.contains("refused") {
        Err(out)
    } else {
        Ok(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_adb_devices_preferring_ready() {
        let out = "List of devices attached\n* daemon started successfully\n12345\tunauthorized\nR58N9999\tdevice\n";
        assert_eq!(
            parse_adb_devices_output(out),
            Some(("R58N9999".into(), "device".into()))
        );
    }

    #[test]
    fn parses_adb_devices_unauthorized_fallback() {
        let out = "List of devices attached\n12345\tunauthorized\n";
        assert_eq!(
            parse_adb_devices_output(out),
            Some(("12345".into(), "unauthorized".into()))
        );
    }

    #[test]
    fn parses_adb_devices_empty() {
        let out = "List of devices attached\n\n";
        assert_eq!(parse_adb_devices_output(out), None);
    }
}
