use crate::adb::run_shell_args;
use crate::safety::{
    assert_safe_to_modify, is_valid_backup_id, is_valid_package_name, is_valid_serial,
};
use crate::telemetry::{get_dynamic_protected_packages, load_database, read_live_metrics_with_map};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::PathBuf;
use tauri::{AppHandle, Manager};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupSnapshot {
    pub id: String,
    pub serial: String,
    pub label: String,
    pub created_at: String,
    pub modified_packages: Vec<String>,
    pub prev_wm_size: String,
    pub prev_wm_density: String,
    pub prev_anim_window: String,
    pub prev_anim_transition: String,
    pub prev_anim_animator: String,
    #[serde(default)]
    pub restore_display: Option<bool>,
    #[serde(default)]
    pub restore_network: Option<bool>,
    #[serde(default)]
    pub prev_private_dns_mode: Option<String>,
    #[serde(default)]
    pub prev_private_dns_host: Option<String>,
    #[serde(default)]
    pub prev_restrict_background: Option<bool>,
    #[serde(default)]
    pub prev_wifi_sleep_policy: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SimulationEstimate {
    pub selected_count: usize,
    pub blocked_count: usize,
    pub est_ram_mb: u32,
    pub est_storage_mb: u32,
    pub unknown_estimate_count: usize,
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CleanupResult {
    pub backup_id: String,
    pub removed: Vec<String>,
    pub failed: Vec<String>,
    pub ram_before_mb: f64,
    pub ram_after_mb: f64,
    pub ram_gained_mb: f64,
    pub storage_before_gb: f64,
    pub storage_after_gb: f64,
    pub temp_before_c: f64,
    pub temp_after_c: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RamBoostResult {
    pub ram_before_mb: f64,
    pub ram_after_mb: f64,
    pub ram_gained_mb: f64,
    pub paused_apps: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GameTurboResult {
    pub active: bool,
    pub game_package: String,
    pub applied_resolution: String,
    pub compiled_game: bool,
    pub paused_apps: Vec<String>,
    pub backup_id: String,
    pub warnings: Vec<String>,
}

fn backups_dir(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo ubicar carpeta de datos: {}", e))?
        .join("backups");
    fs::create_dir_all(&dir).map_err(|e| format!("Error creando carpeta backups: {}", e))?;
    Ok(dir)
}

fn dedup_packages(packages: Vec<String>) -> Vec<String> {
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for pkg in packages {
        if seen.insert(pkg.clone()) {
            out.push(pkg);
        }
    }
    out
}

pub fn create_backup(
    app: &AppHandle,
    serial: &str,
    label: &str,
    packages: Vec<String>,
    restore_display: bool,
    restore_network: bool,
) -> Result<BackupSnapshot, String> {
    let id = format!("bkp_{}", Utc::now().format("%Y%m%d_%H%M%S_%3f"));
    let prev_wm_size = if restore_display {
        run_shell_args(app, serial, &["wm", "size"]).unwrap_or_default()
    } else {
        String::new()
    };
    let prev_wm_density = if restore_display {
        run_shell_args(app, serial, &["wm", "density"]).unwrap_or_default()
    } else {
        String::new()
    };
    let prev_anim_window = if restore_display {
        run_shell_args(
            app,
            serial,
            &["settings", "get", "global", "window_animation_scale"],
        )
        .unwrap_or_else(|_| "1.0".into())
    } else {
        "1.0".into()
    };
    let prev_anim_transition = if restore_display {
        run_shell_args(
            app,
            serial,
            &["settings", "get", "global", "transition_animation_scale"],
        )
        .unwrap_or_else(|_| "1.0".into())
    } else {
        "1.0".into()
    };
    let prev_anim_animator = if restore_display {
        run_shell_args(
            app,
            serial,
            &["settings", "get", "global", "animator_duration_scale"],
        )
        .unwrap_or_else(|_| "1.0".into())
    } else {
        "1.0".into()
    };

    let (prev_private_dns_mode, prev_private_dns_host, prev_restrict_background, prev_wifi_sleep_policy) =
        if restore_network {
            let mode = run_shell_args(
                app,
                serial,
                &["settings", "get", "global", "private_dns_mode"],
            )
            .ok();
            let host = run_shell_args(
                app,
                serial,
                &["settings", "get", "global", "private_dns_specifier"],
            )
            .ok();
            let restrict = run_shell_args(
                app,
                serial,
                &["cmd", "netpolicy", "get", "restrict-background"],
            )
            .ok()
            .map(|r| r.to_lowercase().contains("enabled"));
            let wifi = run_shell_args(
                app,
                serial,
                &["settings", "get", "global", "wifi_sleep_policy"],
            )
            .ok();
            (mode, host, restrict, wifi)
        } else {
            (None, None, None, None)
        };

    let snapshot = BackupSnapshot {
        id: id.clone(),
        serial: serial.to_string(),
        label: label.to_string(),
        created_at: Utc::now().to_rfc3339(),
        modified_packages: packages,
        prev_wm_size,
        prev_wm_density,
        prev_anim_window,
        prev_anim_transition,
        prev_anim_animator,
        restore_display: Some(restore_display),
        restore_network: Some(restore_network),
        prev_private_dns_mode,
        prev_private_dns_host,
        prev_restrict_background,
        prev_wifi_sleep_policy,
    };

    let path = backups_dir(app)?.join(format!("{}.json", id));
    let json = serde_json::to_string_pretty(&snapshot).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| format!("Error guardando backup: {}", e))?;
    Ok(snapshot)
}

pub fn list_backups(app: &AppHandle, serial: &str) -> Result<Vec<BackupSnapshot>, String> {
    if !is_valid_serial(serial) {
        return Err("Serial de dispositivo inválido.".into());
    }
    let dir = backups_dir(app)?;
    let mut list = Vec::new();
    for entry in fs::read_dir(dir).map_err(|e| e.to_string())? {
        let Ok(entry) = entry else { continue };
        let path = entry.path();
        if path.extension().and_then(|s| s.to_str()) == Some("json") {
            if let Ok(raw) = fs::read_to_string(&path) {
                if let Ok(snap) = serde_json::from_str::<BackupSnapshot>(&raw) {
                    if snap.serial == serial {
                        list.push(snap);
                    }
                }
            }
        }
    }
    list.sort_by(|a, b| b.created_at.cmp(&a.created_at));
    Ok(list)
}

fn load_backup_verified(
    app: &AppHandle,
    serial: &str,
    backup_id: &str,
) -> Result<BackupSnapshot, String> {
    if !is_valid_serial(serial) {
        return Err("Serial de dispositivo inválido.".into());
    }
    if !is_valid_backup_id(backup_id) {
        return Err("ID de respaldo inválido.".into());
    }
    let path = backups_dir(app)?.join(format!("{}.json", backup_id));
    let raw = fs::read_to_string(&path)
        .map_err(|_| "No se encontró el archivo de respaldo solicitado.".to_string())?;
    let snap: BackupSnapshot = serde_json::from_str(&raw).map_err(|e| e.to_string())?;
    if snap.serial != serial {
        return Err("Este respaldo pertenece a otro dispositivo.".into());
    }
    Ok(snap)
}

fn restore_display_from_snapshot(app: &AppHandle, serial: &str, snap: &BackupSnapshot) {
    let anim_w = parse_anim_scale(&snap.prev_anim_window);
    let anim_t = parse_anim_scale(&snap.prev_anim_transition);
    let anim_a = parse_anim_scale(&snap.prev_anim_animator);

    if let Some((w, h)) = parse_override_size_pair(&snap.prev_wm_size) {
        let dim = format!("{}x{}", w, h);
        let _ = run_shell_args(app, serial, &["wm", "size", &dim]);
    } else {
        let _ = run_shell_args(app, serial, &["wm", "size", "reset"]);
    }

    if let Some(d) = parse_override_density(&snap.prev_wm_density) {
        let ds = d.to_string();
        let _ = run_shell_args(app, serial, &["wm", "density", &ds]);
    } else {
        let _ = run_shell_args(app, serial, &["wm", "density", "reset"]);
    }

    let _ = run_shell_args(
        app,
        serial,
        &["settings", "put", "global", "window_animation_scale", &anim_w],
    );
    let _ = run_shell_args(
        app,
        serial,
        &[
            "settings",
            "put",
            "global",
            "transition_animation_scale",
            &anim_t,
        ],
    );
    let _ = run_shell_args(
        app,
        serial,
        &[
            "settings",
            "put",
            "global",
            "animator_duration_scale",
            &anim_a,
        ],
    );
}

pub fn restore_backup(app: &AppHandle, serial: &str, backup_id: &str) -> Result<String, String> {
    let snap = load_backup_verified(app, serial, backup_id)?;

    let mut restored_count = 0usize;
    let mut failed_pkgs = Vec::new();
    for pkg in &snap.modified_packages {
        if !is_valid_package_name(pkg) {
            failed_pkgs.push(format!("{} (nombre inválido)", pkg));
            continue;
        }
        let mut ok_any = false;
        if let Ok(out) = run_shell_args(app, serial, &["cmd", "package", "install-existing", pkg]) {
            let lower = out.to_lowercase();
            if lower.contains("installed") && !lower.contains("doesn't exist") {
                ok_any = true;
            }
        }
        if let Ok(out) = run_shell_args(app, serial, &["pm", "enable", pkg]) {
            if out.to_lowercase().contains("enabled") {
                ok_any = true;
            }
        }
        let _ = run_shell_args(
            app,
            serial,
            &["cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"],
        );
        let _ = run_shell_args(
            app,
            serial,
            &["cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow"],
        );
        let _ = run_shell_args(app, serial, &["am", "set-standby-bucket", pkg, "active"]);
        if ok_any {
            restored_count += 1;
        } else {
            failed_pkgs.push(pkg.clone());
        }
    }

    // Only restore display/network if this snapshot actually recorded them.
    let should_restore_display = snap.restore_display.unwrap_or(true);
    if should_restore_display {
        restore_display_from_snapshot(app, serial, &snap);
    }

    if snap.restore_network.unwrap_or(false) {
        if let Some(mode) = snap.prev_private_dns_mode.as_deref() {
            let clean = mode.trim();
            let val = if clean.is_empty() || clean == "null" {
                "opportunistic"
            } else {
                clean
            };
            let _ = run_shell_args(
                app,
                serial,
                &["settings", "put", "global", "private_dns_mode", val],
            );
        }
        if let Some(host) = snap.prev_private_dns_host.as_deref() {
            let clean = host.trim();
            if clean.is_empty() || clean == "null" {
                let _ = run_shell_args(
                    app,
                    serial,
                    &["settings", "delete", "global", "private_dns_specifier"],
                );
            } else {
                let _ = run_shell_args(
                    app,
                    serial,
                    &["settings", "put", "global", "private_dns_specifier", clean],
                );
            }
        }
        if let Some(restrict) = snap.prev_restrict_background {
            let val = if restrict { "true" } else { "false" };
            let _ = run_shell_args(
                app,
                serial,
                &["cmd", "netpolicy", "set", "restrict-background", val],
            );
        }
        if let Some(wifi) = snap.prev_wifi_sleep_policy.as_deref() {
            let clean = wifi.trim();
            let val = if clean == "0" || clean == "1" || clean == "2" {
                clean
            } else {
                "0"
            };
            let _ = run_shell_args(
                app,
                serial,
                &["settings", "put", "global", "wifi_sleep_policy", val],
            );
        }
    }

    if failed_pkgs.is_empty() {
        Ok(format!(
            "Restaurado: {} app(s) recuperadas{}.",
            restored_count,
            if should_restore_display {
                " y ajustes de pantalla originales"
            } else {
                ""
            }
        ))
    } else {
        Ok(format!(
            "Restauradas {} app(s). No se pudieron restaurar: {}.",
            restored_count,
            failed_pkgs.join(", ")
        ))
    }
}

pub fn list_disabled_apps(app: &AppHandle, serial: &str) -> Result<Vec<String>, String> {
    let raw = run_shell_args(app, serial, &["pm", "list", "packages", "-d"])?;
    let mut list: Vec<String> = raw
        .lines()
        .filter_map(|l| l.strip_prefix("package:"))
        .map(|s| s.trim().to_string())
        .filter(|p| is_valid_package_name(p))
        .collect();
    list.sort();
    Ok(list)
}

pub fn enable_app(app: &AppHandle, serial: &str, package: &str) -> Result<String, String> {
    if !is_valid_package_name(package) {
        return Err(format!("Nombre de paquete inválido: {}", package));
    }
    let out = run_shell_args(app, serial, &["pm", "enable", package])?;
    let _ = run_shell_args(
        app,
        serial,
        &["cmd", "appops", "set", package, "RUN_IN_BACKGROUND", "allow"],
    );
    let _ = run_shell_args(
        app,
        serial,
        &["am", "set-standby-bucket", package, "active"],
    );
    if out.to_lowercase().contains("enabled") {
        Ok(format!("App {} reactivada.", package))
    } else {
        Err(format!("No se pudo reactivar {}: {}", package, out))
    }
}

fn parse_anim_scale(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.parse::<f32>().is_ok() {
        trimmed.to_string()
    } else {
        "1.0".to_string()
    }
}

pub fn simulate_cleanup(
    app: &AppHandle,
    serial: &str,
    packages: Vec<String>,
) -> Result<SimulationEstimate, String> {
    let db = load_database(Some(app));
    let protected = get_dynamic_protected_packages(app, serial);
    let (_metrics, live_map) = read_live_metrics_with_map(app, serial, &protected);

    let rule_map: HashMap<String, _> = db
        .rules
        .into_iter()
        .map(|r| (r.package.clone(), r))
        .collect();

    let mut selected_count = 0usize;
    let mut blocked_count = 0usize;
    let mut est_ram_mb = 0u32;
    let mut est_storage_mb = 0u32;
    let mut unknown_estimate_count = 0usize;
    let mut warnings = Vec::new();

    for pkg in dedup_packages(packages) {
        if let Err(err) = assert_safe_to_modify(&pkg, &protected) {
            blocked_count += 1;
            warnings.push(err);
            continue;
        }
        selected_count += 1;
        let live_ram = live_map.get(&pkg).copied().unwrap_or(0.0).round() as u32;
        if let Some(rule) = rule_map.get(&pkg) {
            est_ram_mb += rule.est_ram_mb.max(live_ram);
            est_storage_mb += rule.est_storage_mb;
        } else {
            // Do not invent fake RAM/storage estimates for apps not in the catalog.
            est_ram_mb += live_ram;
            if live_ram == 0 {
                unknown_estimate_count += 1;
            }
        }
    }

    Ok(SimulationEstimate {
        selected_count,
        blocked_count,
        est_ram_mb,
        est_storage_mb,
        unknown_estimate_count,
        warnings,
    })
}

pub fn apply_cleanup(
    app: &AppHandle,
    serial: &str,
    packages: Vec<String>,
) -> Result<CleanupResult, String> {
    let protected = get_dynamic_protected_packages(app, serial);
    let (before, _) = read_live_metrics_with_map(app, serial, &protected);

    let mut safe_targets = Vec::new();
    let mut failed = Vec::new();
    for pkg in dedup_packages(packages) {
        if let Err(err) = assert_safe_to_modify(&pkg, &protected) {
            failed.push(err);
        } else {
            safe_targets.push(pkg);
        }
    }

    let backup = create_backup(
        app,
        serial,
        "Respaldo automático antes de limpieza",
        safe_targets.clone(),
        false,
        false,
    )?;

    let third_party_raw =
        run_shell_args(app, serial, &["pm", "list", "packages", "-3"]).unwrap_or_default();
    let third_party_set: HashSet<String> = third_party_raw
        .lines()
        .filter_map(|l| l.strip_prefix("package:"))
        .map(|s| s.trim().to_string())
        .collect();

    let mut removed = Vec::new();
    for pkg in &safe_targets {
        // User-installed apps are disabled (100% reversible via pm enable).
        // System bloatware uses pm uninstall -k --user 0 (reversible via install-existing).
        let res = if third_party_set.contains(pkg) {
            run_shell_args(app, serial, &["pm", "disable-user", "--user", "0", pkg])
        } else {
            run_shell_args(app, serial, &["pm", "uninstall", "-k", "--user", "0", pkg])
        };
        match res {
            Ok(out)
                if out.to_lowercase().contains("success")
                    || out.to_lowercase().contains("disabled") =>
            {
                removed.push(pkg.clone());
            }
            Ok(out) => failed.push(format!("{}: {}", pkg, out)),
            Err(err) => failed.push(format!("{}: {}", pkg, err)),
        }
    }

    let _ = run_shell_args(app, serial, &["pm", "trim-caches", "512M"]);
    let (after, _) = read_live_metrics_with_map(app, serial, &protected);

    Ok(CleanupResult {
        backup_id: backup.id,
        removed,
        failed,
        ram_before_mb: before.ram_available_mb,
        ram_after_mb: after.ram_available_mb,
        ram_gained_mb: (after.ram_available_mb - before.ram_available_mb).max(0.0),
        storage_before_gb: before.storage_free_gb,
        storage_after_gb: after.storage_free_gb,
        temp_before_c: before.temperature_c,
        temp_after_c: after.temperature_c,
    })
}

pub fn uninstall_risky_app(app: &AppHandle, serial: &str, package: &str) -> Result<String, String> {
    let protected = get_dynamic_protected_packages(app, serial);
    assert_safe_to_modify(package, &protected)?;
    let out = run_shell_args(app, serial, &["pm", "uninstall", package])?;
    if out.to_lowercase().contains("success") {
        Ok(out)
    } else {
        Err(format!("No se pudo desinstalar {}: {}", package, out))
    }
}

pub fn boost_ram_and_processes(
    app: &AppHandle,
    serial: &str,
    target_packages: Vec<String>,
) -> Result<RamBoostResult, String> {
    let protected = get_dynamic_protected_packages(app, serial);
    let (before, _) = read_live_metrics_with_map(app, serial, &protected);

    let _ = run_shell_args(app, serial, &["pm", "trim-caches", "512M"]);

    let mut paused_apps = Vec::new();
    for pkg in dedup_packages(target_packages) {
        if assert_safe_to_modify(&pkg, &protected).is_ok() {
            if run_shell_args(app, serial, &["am", "force-stop", &pkg]).is_ok() {
                paused_apps.push(pkg);
            }
        }
    }

    let (after, _) = read_live_metrics_with_map(app, serial, &protected);
    Ok(RamBoostResult {
        ram_before_mb: before.ram_available_mb,
        ram_after_mb: after.ram_available_mb,
        ram_gained_mb: (after.ram_available_mb - before.ram_available_mb).max(0.0),
        paused_apps,
    })
}

fn parse_size_line(line: &str) -> Option<(u32, u32)> {
    if let Some(dim) = line.split(':').nth(1) {
        let mut parts = dim.trim().split('x');
        if let (Some(w), Some(h)) = (parts.next(), parts.next()) {
            if let (Ok(wi), Ok(hi)) = (w.trim().parse::<u32>(), h.trim().parse::<u32>()) {
                return Some((wi, hi));
            }
        }
    }
    None
}

fn parse_size_pair(raw: &str) -> Option<(u32, u32)> {
    for line in raw.lines() {
        if line.contains("Physical size") {
            if let Some(pair) = parse_size_line(line) {
                return Some(pair);
            }
        }
    }
    for line in raw.lines() {
        if let Some(pair) = parse_size_line(line) {
            return Some(pair);
        }
    }
    None
}

fn parse_override_size_pair(raw: &str) -> Option<(u32, u32)> {
    for line in raw.lines() {
        if line.contains("Override size") {
            if let Some(pair) = parse_size_line(line) {
                return Some(pair);
            }
        }
    }
    None
}

fn parse_density(raw: &str) -> Option<u32> {
    for line in raw.lines() {
        if line.contains("Physical density") {
            if let Some(val) = line.split(':').nth(1) {
                if let Ok(d) = val.trim().parse::<u32>() {
                    return Some(d);
                }
            }
        }
    }
    for line in raw.lines() {
        if let Some(val) = line.split(':').nth(1) {
            if let Ok(d) = val.trim().parse::<u32>() {
                return Some(d);
            }
        }
    }
    None
}

fn parse_override_density(raw: &str) -> Option<u32> {
    for line in raw.lines() {
        if line.contains("Override density") {
            if let Some(val) = line.split(':').nth(1) {
                if let Ok(d) = val.trim().parse::<u32>() {
                    return Some(d);
                }
            }
        }
    }
    None
}

fn downscale_factors(pct: u32) -> (&'static str, &'static str) {
    if pct >= 90 {
        ("0.9", "0.9")
    } else if pct >= 80 {
        ("0.85", "0.8")
    } else if pct >= 72 {
        ("0.75", "0.7")
    } else if pct >= 68 {
        ("0.7", "0.7")
    } else {
        ("0.65", "0.6")
    }
}

fn align_resolution_safe(w: u32, h: u32, pct: u32) -> (u32, u32) {
    let nw = (((w * pct) / 100) & !7).max(320);
    let nh = (((h * pct) / 100) & !7).max(320);
    (nw, nh)
}

fn try_per_game_downscale(app: &AppHandle, serial: &str, game_pkg: &str, pct: u32) -> bool {
    if game_pkg.is_empty() || !is_valid_package_name(game_pkg) {
        return false;
    }
    let sdk: u32 = run_shell_args(app, serial, &["getprop", "ro.build.version.sdk"])
        .unwrap_or_default()
        .trim()
        .parse()
        .unwrap_or(0);
    if sdk < 31 {
        return false;
    }
    let (primary, fallback) = downscale_factors(pct);
    let overlay_cfg = format!(
        "mode=2,downscaleFactor={0}:mode=3,downscaleFactor={0}",
        primary
    );
    let ov_ok = run_shell_args(
        app,
        serial,
        &["device_config", "put", "game_overlay", game_pkg, &overlay_cfg],
    )
    .is_ok();

    let mut cmd_ok = false;
    if let Ok(out) = run_shell_args(app, serial, &["cmd", "game", "downscale", primary, game_pkg]) {
        let low = out.to_lowercase();
        if !low.contains("error") && !low.contains("unknown") {
            cmd_ok = true;
        }
    }
    if !cmd_ok {
        if let Ok(out) =
            run_shell_args(app, serial, &["cmd", "game", "downscale", fallback, game_pkg])
        {
            let low = out.to_lowercase();
            if !low.contains("error") && !low.contains("unknown") {
                cmd_ok = true;
            }
        }
    }

    let mode_ok = run_shell_args(app, serial, &["cmd", "game", "mode", "performance", game_pkg])
        .is_ok()
        || run_shell_args(app, serial, &["cmd", "game", "mode", "2", game_pkg]).is_ok();

    cmd_ok || (ov_ok && mode_ok)
}

fn reset_per_game_downscale(app: &AppHandle, serial: &str, game_pkg: &str) {
    if game_pkg.is_empty() || !is_valid_package_name(game_pkg) {
        return;
    }
    let _ = run_shell_args(app, serial, &["cmd", "game", "downscale", "disable", game_pkg]);
    let _ = run_shell_args(app, serial, &["cmd", "game", "mode", "standard", game_pkg]);
    let _ = run_shell_args(app, serial, &["cmd", "game", "mode", "1", game_pkg]);
    let _ = run_shell_args(app, serial, &["device_config", "delete", "game_overlay", game_pkg]);
    let minus_pkg = format!("-{}", game_pkg);
    let _ = run_shell_args(app, serial, &["dumpsys", "deviceidle", "whitelist", &minus_pkg]);
}

pub fn activate_game_turbo(
    app: &AppHandle,
    serial: &str,
    game_package: String,
    scale_percent: u32,
    pause_packages: Vec<String>,
    allow_global_fallback: bool,
) -> Result<GameTurboResult, String> {
    let protected: HashSet<String> = get_dynamic_protected_packages(app, serial);

    let mut safe_pause = Vec::new();
    for pkg in dedup_packages(pause_packages) {
        if pkg != game_package && assert_safe_to_modify(&pkg, &protected).is_ok() {
            safe_pause.push(pkg);
        }
    }

    let backup_label = if game_package.is_empty() {
        "Respaldo Modo Juego".to_string()
    } else {
        format!("Respaldo Modo Juego ({})", game_package)
    };
    let backup = create_backup(
        app,
        serial,
        &backup_label,
        safe_pause.clone(),
        allow_global_fallback,
        false,
    )?;

    let mut warnings = Vec::new();

    // Prefer Android 12+ per-game downscaling (never resizes SystemUI or lockscreen).
    // Global `wm size` fallback is disabled unless explicitly enabled so existing custom DPIs stay safe.
    let mut applied_resolution = "Nativa (sin cambios)".to_string();
    let clamped_pct = scale_percent.clamp(60, 100);
    if clamped_pct < 100 {
        if try_per_game_downscale(app, serial, &game_package, clamped_pct) {
            applied_resolution = format!("{}% (solo dentro del juego • pantalla intacta)", clamped_pct);
        } else if allow_global_fallback {
            let size_out = run_shell_args(app, serial, &["wm", "size"]).unwrap_or_default();
            let density_out = run_shell_args(app, serial, &["wm", "density"]).unwrap_or_default();
            if let (Some((w, h)), Some(dens)) =
                (parse_size_pair(&size_out), parse_density(&density_out))
            {
                let (new_w, new_h) = align_resolution_safe(w, h, clamped_pct);
                if w <= 720 || new_w < 540 {
                    warnings.push(
                        "Pantalla nativa <=720p: se mantuvo resolución nativa para proteger el sistema."
                            .into(),
                    );
                } else {
                    let new_d = ((dens * clamped_pct) / 100).max(180);
                    let dim = format!("{}x{}", new_w, new_h);
                    match run_shell_args(app, serial, &["wm", "size", &dim]) {
                        Ok(_) => {
                            let ds = new_d.to_string();
                            if let Err(e) = run_shell_args(app, serial, &["wm", "density", &ds]) {
                                warnings.push(format!("No se pudo ajustar DPI: {}", e));
                            }
                            applied_resolution = format!("{} ({}%)", dim, clamped_pct);
                        }
                        Err(e) => warnings.push(format!("No se pudo escalar resolución: {}", e)),
                    }
                }
            } else {
                warnings.push("No se pudo leer la resolución física del equipo.".into());
            }
        } else {
            applied_resolution = "Nativa (Android <12: pantalla protegida sin cambios globales)".into();
            warnings.push(
                "Tu dispositivo no soporta escalado por juego (Android 12+); se mantendrá tu resolución y DPI intactos."
                    .into(),
            );
        }
    } else if !game_package.is_empty() {
        reset_per_game_downscale(app, serial, &game_package);
    }

    // Speed up system animations
    for (key, val) in [
        ("window_animation_scale", "0.0"),
        ("transition_animation_scale", "0.0"),
        ("animator_duration_scale", "0.5"),
    ] {
        if let Err(e) = run_shell_args(app, serial, &["settings", "put", "global", key, val]) {
            warnings.push(format!("Animación ({}): {}", key, e));
        }
    }

    // Pause heavy background apps safely (without `am kill-all` which can kill helper daemons)
    let mut paused_apps = Vec::new();
    for pkg in &safe_pause {
        let op_ok = run_shell_args(
            app,
            serial,
            &["cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "ignore"],
        )
        .is_ok();
        let _ = run_shell_args(
            app,
            serial,
            &["cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "ignore"],
        );
        let _ = run_shell_args(app, serial, &["am", "set-standby-bucket", pkg, "restricted"]);
        let _ = run_shell_args(app, serial, &["am", "force-stop", pkg]);
        if op_ok {
            paused_apps.push(pkg.clone());
        }
    }

    let _ = run_shell_args(app, serial, &["pm", "trim-caches", "999G"]);

    // Give exclusive priority & pre-compile selected game for smoother frametimes
    let compiled_game = if !game_package.is_empty() && is_valid_package_name(&game_package) {
        let _ = run_shell_args(
            app,
            serial,
            &["cmd", "appops", "set", &game_package, "RUN_IN_BACKGROUND", "allow"],
        );
        let _ = run_shell_args(
            app,
            serial,
            &["cmd", "appops", "set", &game_package, "RUN_ANY_IN_BACKGROUND", "allow"],
        );
        let _ = run_shell_args(app, serial, &["am", "set-standby-bucket", &game_package, "active"]);
        let plus_pkg = format!("+{}", game_package);
        let _ = run_shell_args(app, serial, &["dumpsys", "deviceidle", "whitelist", &plus_pkg]);
        match run_shell_args(
            app,
            serial,
            &["cmd", "package", "compile", "-m", "speed", &game_package],
        ) {
            Ok(out) => out.to_lowercase().contains("success") || out.is_empty(),
            Err(e) => {
                warnings.push(format!("No se pudo pre-compilar {}: {}", game_package, e));
                false
            }
        }
    } else {
        false
    };

    Ok(GameTurboResult {
        active: true,
        game_package,
        applied_resolution,
        compiled_game,
        paused_apps,
        backup_id: backup.id,
        warnings,
    })
}

pub fn deactivate_game_turbo(
    app: &AppHandle,
    serial: &str,
    paused_apps: Vec<String>,
    backup_id: Option<String>,
) -> Result<String, String> {
    let mut game_from_label: Option<String> = None;
    if let Some(id) = backup_id.as_deref() {
        if let Ok(snap) = load_backup_verified(app, serial, id) {
            if snap.restore_display.unwrap_or(false) {
                restore_display_from_snapshot(app, serial, &snap);
            } else {
                for key in [
                    "window_animation_scale",
                    "transition_animation_scale",
                    "animator_duration_scale",
                ] {
                    let _ = run_shell_args(app, serial, &["settings", "put", "global", key, "1.0"]);
                }
            }
            if let Some(start) = snap.label.find('(') {
                if let Some(end) = snap.label[start + 1..].find(')') {
                    let g = &snap.label[start + 1..start + 1 + end];
                    if is_valid_package_name(g) {
                        game_from_label = Some(g.to_string());
                    }
                }
            }
        } else {
            let _ = run_shell_args(app, serial, &["wm", "size", "reset"]);
            let _ = run_shell_args(app, serial, &["wm", "density", "reset"]);
            for key in [
                "window_animation_scale",
                "transition_animation_scale",
                "animator_duration_scale",
            ] {
                let _ = run_shell_args(app, serial, &["settings", "put", "global", key, "1.0"]);
            }
        }
    } else {
        let _ = run_shell_args(app, serial, &["wm", "size", "reset"]);
        let _ = run_shell_args(app, serial, &["wm", "density", "reset"]);
        for key in [
            "window_animation_scale",
            "transition_animation_scale",
            "animator_duration_scale",
        ] {
            let _ = run_shell_args(app, serial, &["settings", "put", "global", key, "1.0"]);
        }
    }

    if let Some(game_pkg) = game_from_label.as_deref() {
        reset_per_game_downscale(app, serial, game_pkg);
    }

    for pkg in dedup_packages(paused_apps) {
        if is_valid_package_name(&pkg) {
            let _ = run_shell_args(
                app,
                serial,
                &["cmd", "appops", "set", &pkg, "RUN_IN_BACKGROUND", "allow"],
            );
            let _ = run_shell_args(
                app,
                serial,
                &["cmd", "appops", "set", &pkg, "RUN_ANY_IN_BACKGROUND", "allow"],
            );
            let _ = run_shell_args(app, serial, &["am", "set-standby-bucket", &pkg, "active"]);
        }
    }

    Ok("Pantalla, animaciones y apps en segundo plano restauradas.".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_physical_and_override_display_metrics() {
        let wm_size = "Physical size: 1080x2400\nOverride size: 810x1800\n";
        assert_eq!(parse_size_pair(wm_size), Some((1080, 2400)));
        assert_eq!(parse_override_size_pair(wm_size), Some((810, 1800)));

        let wm_density = "Physical density: 440\nOverride density: 330\n";
        assert_eq!(parse_density(wm_density), Some(440));
        assert_eq!(parse_override_density(wm_density), Some(330));
    }

    #[test]
    fn parses_legacy_backup_without_network_fields() {
        let legacy = r#"{
            "id": "bkp_20261224_100000",
            "serial": "ABC123",
            "label": "Legacy",
            "createdAt": "2026-12-24T10:00:00Z",
            "modifiedPackages": ["com.miui.msa.global"],
            "prevWmSize": "Physical size: 1080x2400",
            "prevWmDensity": "Physical density: 440",
            "prevAnimWindow": "1.0",
            "prevAnimTransition": "1.0",
            "prevAnimAnimator": "1.0"
        }"#;
        let snap: BackupSnapshot = serde_json::from_str(legacy).unwrap();
        assert_eq!(snap.restore_network, None);
        assert_eq!(snap.restore_display, None);
    }

    #[test]
    fn deduplicates_packages_preserving_order() {
        let res = dedup_packages(vec!["a.b".into(), "c.d".into(), "a.b".into()]);
        assert_eq!(res, vec!["a.b", "c.d"]);
    }

    #[test]
    fn aligns_resolution_to_multiples_of_eight_and_maps_factors() {
        assert_eq!(align_resolution_safe(1080, 2400, 75), (808, 1800));
        assert_eq!(downscale_factors(75), ("0.75", "0.7"));
        assert_eq!(downscale_factors(85), ("0.85", "0.8"));
        assert_eq!(downscale_factors(65), ("0.65", "0.6"));
    }
}
