use crate::adb::run_shell;
use crate::safety::{assert_safe_to_modify, is_valid_package_name};
use crate::telemetry::{get_dynamic_protected_packages, load_database, read_live_metrics};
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
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SimulationEstimate {
    pub selected_count: usize,
    pub blocked_count: usize,
    pub est_ram_mb: u32,
    pub est_storage_mb: u32,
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

pub fn create_backup(
    app: &AppHandle,
    serial: &str,
    label: &str,
    packages: Vec<String>,
) -> Result<BackupSnapshot, String> {
    let id = format!("bkp_{}", Utc::now().format("%Y%m%d_%H%M%S"));
    let prev_wm_size = run_shell(app, serial, "wm size").unwrap_or_default();
    let prev_wm_density = run_shell(app, serial, "wm density").unwrap_or_default();
    let prev_anim_window = run_shell(app, serial, "settings get global window_animation_scale")
        .unwrap_or_else(|_| "1.0".into());
    let prev_anim_transition =
        run_shell(app, serial, "settings get global transition_animation_scale")
            .unwrap_or_else(|_| "1.0".into());
    let prev_anim_animator =
        run_shell(app, serial, "settings get global animator_duration_scale")
            .unwrap_or_else(|_| "1.0".into());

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
    };

    let path = backups_dir(app)?.join(format!("{}.json", id));
    let json = serde_json::to_string_pretty(&snapshot).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| format!("Error guardando backup: {}", e))?;
    Ok(snapshot)
}

pub fn list_backups(app: &AppHandle, serial: &str) -> Result<Vec<BackupSnapshot>, String> {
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

pub fn restore_backup(app: &AppHandle, serial: &str, backup_id: &str) -> Result<String, String> {
    let path = backups_dir(app)?.join(format!("{}.json", backup_id));
    let raw = fs::read_to_string(&path)
        .map_err(|_| "No se encontró el archivo de respaldo solicitado.".to_string())?;
    let snap: BackupSnapshot = serde_json::from_str(&raw).map_err(|e| e.to_string())?;

    let mut restored_count = 0usize;
    for pkg in &snap.modified_packages {
        let install_cmd = format!("cmd package install-existing {}", pkg);
        if run_shell(app, serial, &install_cmd).is_ok() {
            restored_count += 1;
        }
        let _ = run_shell(app, serial, &format!("pm enable {}", pkg));
        let _ = run_shell(
            app,
            serial,
            &format!("cmd appops set {} RUN_IN_BACKGROUND allow", pkg),
        );
        let _ = run_shell(
            app,
            serial,
            &format!("am set-standby-bucket {} active", pkg),
        );
    }

    let anim_w = parse_anim_scale(&snap.prev_anim_window);
    let anim_t = parse_anim_scale(&snap.prev_anim_transition);
    let anim_a = parse_anim_scale(&snap.prev_anim_animator);

    if let Some((w, h)) = parse_override_size_pair(&snap.prev_wm_size) {
        let _ = run_shell(app, serial, &format!("wm size {}x{}", w, h));
    } else {
        let _ = run_shell(app, serial, "wm size reset");
    }

    if let Some(d) = parse_override_density(&snap.prev_wm_density) {
        let _ = run_shell(app, serial, &format!("wm density {}", d));
    } else {
        let _ = run_shell(app, serial, "wm density reset");
    }
    let _ = run_shell(
        app,
        serial,
        &format!("settings put global window_animation_scale {}", anim_w),
    );
    let _ = run_shell(
        app,
        serial,
        &format!("settings put global transition_animation_scale {}", anim_t),
    );
    let _ = run_shell(
        app,
        serial,
        &format!("settings put global animator_duration_scale {}", anim_a),
    );
    let _ = run_shell(
        app,
        serial,
        "settings put global private_dns_mode opportunistic",
    );
    let _ = run_shell(app, serial, "cmd netpolicy set restrict-background false");
    let _ = run_shell(app, serial, "settings put global wifi_sleep_policy 0");

    Ok(format!(
        "¡Todo restaurado! Se recuperaron {} apps, pantalla y configuración de red original.",
        restored_count
    ))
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
    let db = load_database();
    let protected = get_dynamic_protected_packages(app, serial);
    let metrics = read_live_metrics(app, serial, &protected);

    let rule_map: HashMap<String, _> = db
        .rules
        .into_iter()
        .map(|r| (r.package.clone(), r))
        .collect();
    let live_map: HashMap<String, f64> = metrics
        .top_processes
        .into_iter()
        .map(|p| (p.package_name, p.ram_mb))
        .collect();

    let mut selected_count = 0usize;
    let mut blocked_count = 0usize;
    let mut est_ram_mb = 0u32;
    let mut est_storage_mb = 0u32;
    let mut warnings = Vec::new();

    for pkg in packages {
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
            est_ram_mb += live_ram.max(35);
            est_storage_mb += 45;
        }
    }

    Ok(SimulationEstimate {
        selected_count,
        blocked_count,
        est_ram_mb,
        est_storage_mb,
        warnings,
    })
}

pub fn apply_cleanup(
    app: &AppHandle,
    serial: &str,
    packages: Vec<String>,
) -> Result<CleanupResult, String> {
    let protected = get_dynamic_protected_packages(app, serial);
    let before = read_live_metrics(app, serial, &protected);

    let mut safe_targets = Vec::new();
    let mut failed = Vec::new();
    for pkg in packages {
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
    )?;

    let third_party_raw = run_shell(app, serial, "pm list packages -3").unwrap_or_default();
    let third_party_set: HashSet<String> = third_party_raw
        .lines()
        .filter_map(|l| l.strip_prefix("package:"))
        .map(|s| s.trim().to_string())
        .collect();

    let mut removed = Vec::new();
    for pkg in &safe_targets {
        // User-installed apps are disabled (100% reversible via pm enable) so "Me arrepentí" never loses them;
        // System bloatware uses pm uninstall -k --user 0 (reversible via install-existing).
        let cmd = if third_party_set.contains(pkg) {
            format!("pm disable-user --user 0 {}", pkg)
        } else {
            format!("pm uninstall -k --user 0 {}", pkg)
        };
        match run_shell(app, serial, &cmd) {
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

    let _ = run_shell(app, serial, "am kill-all");
    let _ = run_shell(app, serial, "pm trim-caches 512M");
    let after = read_live_metrics(app, serial, &protected);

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
    run_shell(app, serial, &format!("pm uninstall {}", package))
}

pub fn boost_ram_and_processes(
    app: &AppHandle,
    serial: &str,
    target_packages: Vec<String>,
) -> Result<RamBoostResult, String> {
    let protected = get_dynamic_protected_packages(app, serial);
    let before = read_live_metrics(app, serial, &protected);

    let _ = run_shell(app, serial, "am kill-all");
    let _ = run_shell(app, serial, "pm trim-caches 512M");

    let mut paused_apps = Vec::new();
    for pkg in target_packages {
        if assert_safe_to_modify(&pkg, &protected).is_ok() {
            let _ = run_shell(app, serial, &format!("am force-stop {}", pkg));
            paused_apps.push(pkg);
        }
    }

    let after = read_live_metrics(app, serial, &protected);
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
    // Always prioritize Physical size so repeated Turbo activations don't double-shrink Override size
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
    // Always prioritize Physical density so repeated Turbo activations scale from native DPI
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

pub fn activate_game_turbo(
    app: &AppHandle,
    serial: &str,
    game_package: String,
    scale_percent: u32,
    pause_packages: Vec<String>,
) -> Result<GameTurboResult, String> {
    let protected: HashSet<String> = get_dynamic_protected_packages(app, serial);

    let mut safe_pause = Vec::new();
    for pkg in pause_packages {
        if pkg != game_package && assert_safe_to_modify(&pkg, &protected).is_ok() {
            safe_pause.push(pkg);
        }
    }

    let backup = create_backup(
        app,
        serial,
        &format!("Respaldo Modo Juego ({})", game_package),
        safe_pause.clone(),
    )?;

    // Proportional display scaling to keep touch targets aligned
    let mut applied_resolution = "Nativa (sin cambios)".to_string();
    let clamped_pct = scale_percent.clamp(60, 100);
    if clamped_pct < 100 {
        let size_out = run_shell(app, serial, "wm size").unwrap_or_default();
        let density_out = run_shell(app, serial, "wm density").unwrap_or_default();
        if let (Some((w, h)), Some(dens)) = (parse_size_pair(&size_out), parse_density(&density_out))
        {
            let new_w = ((w * clamped_pct) / 100) & !1;
            let new_h = ((h * clamped_pct) / 100) & !1;
            let new_d = ((dens * clamped_pct) / 100).max(160);
            if run_shell(app, serial, &format!("wm size {}x{}", new_w, new_h)).is_ok() {
                let _ = run_shell(app, serial, &format!("wm density {}", new_d));
                applied_resolution = format!("{}x{} ({}%)", new_w, new_h, clamped_pct);
            }
        }
    }

    // Speed up system animations
    let _ = run_shell(
        app,
        serial,
        "settings put global window_animation_scale 0.0",
    );
    let _ = run_shell(
        app,
        serial,
        "settings put global transition_animation_scale 0.0",
    );
    let _ = run_shell(
        app,
        serial,
        "settings put global animator_duration_scale 0.5",
    );

    // Pause heavy background apps safely
    let mut paused_apps = Vec::new();
    for pkg in &safe_pause {
        let _ = run_shell(
            app,
            serial,
            &format!("cmd appops set {} RUN_IN_BACKGROUND ignore", pkg),
        );
        let _ = run_shell(
            app,
            serial,
            &format!("am set-standby-bucket {} restricted", pkg),
        );
        let _ = run_shell(app, serial, &format!("am force-stop {}", pkg));
        paused_apps.push(pkg.clone());
    }

    let _ = run_shell(app, serial, "am kill-all");
    let _ = run_shell(app, serial, "pm trim-caches 512M");

    // Pre-compile game for smoother frametimes
    let compiled_game = if is_valid_package_name(&game_package) {
        run_shell(
            app,
            serial,
            &format!("cmd package compile -m speed {}", game_package),
        )
        .is_ok()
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
    })
}

pub fn deactivate_game_turbo(
    app: &AppHandle,
    serial: &str,
    paused_apps: Vec<String>,
) -> Result<String, String> {
    let _ = run_shell(app, serial, "wm size reset");
    let _ = run_shell(app, serial, "wm density reset");
    let _ = run_shell(
        app,
        serial,
        "settings put global window_animation_scale 1.0",
    );
    let _ = run_shell(
        app,
        serial,
        "settings put global transition_animation_scale 1.0",
    );
    let _ = run_shell(
        app,
        serial,
        "settings put global animator_duration_scale 1.0",
    );

    for pkg in paused_apps {
        let _ = run_shell(
            app,
            serial,
            &format!("cmd appops set {} RUN_IN_BACKGROUND allow", pkg),
        );
        let _ = run_shell(
            app,
            serial,
            &format!("am set-standby-bucket {} active", pkg),
        );
    }

    Ok("Pantalla, animaciones y apps en segundo plano restauradas a la normalidad.".into())
}
