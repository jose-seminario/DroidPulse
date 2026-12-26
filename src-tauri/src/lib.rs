mod adb;
mod network;
mod optimizer;
mod safety;
mod telemetry;

use adb::{check_connection_status, wireless_connect, wireless_pair, ConnectionState};
use network::{
    apply_network_boost, get_network_status, measure_ping, reset_network_settings,
    NetworkBoostResult, NetworkStatus, PingReport,
};
use optimizer::{
    activate_game_turbo, apply_cleanup, boost_ram_and_processes, deactivate_game_turbo,
    enable_app, list_backups, list_disabled_apps, restore_backup, simulate_cleanup,
    uninstall_risky_app, BackupSnapshot, CleanupResult, GameTurboResult, RamBoostResult,
    SimulationEstimate,
};
use telemetry::{
    generate_radiography, save_remote_database, scan_security_risks, RadiographyReport,
    SecurityFinding,
};

async fn run_blocking<T, F>(f: F) -> Result<T, String>
where
    T: Send + 'static,
    F: FnOnce() -> Result<T, String> + Send + 'static,
{
    tauri::async_runtime::spawn_blocking(f)
        .await
        .map_err(|e| format!("Error interno de tarea: {}", e))?
}

#[tauri::command]
async fn cmd_check_connection(
    app: tauri::AppHandle,
    force: Option<bool>,
) -> Result<ConnectionState, String> {
    let f = force.unwrap_or(false);
    run_blocking(move || Ok(check_connection_status(&app, f))).await
}

#[tauri::command]
async fn cmd_wireless_pair(
    app: tauri::AppHandle,
    address: String,
    code: String,
) -> Result<String, String> {
    run_blocking(move || wireless_pair(&app, &address, &code)).await
}

#[tauri::command]
async fn cmd_wireless_connect(app: tauri::AppHandle, address: String) -> Result<String, String> {
    run_blocking(move || wireless_connect(&app, &address)).await
}

#[tauri::command]
async fn cmd_get_radiography(app: tauri::AppHandle) -> Result<RadiographyReport, String> {
    run_blocking(move || {
        let conn = check_connection_status(&app, false);
        if conn.status != "ready" {
            return Err(conn.message);
        }
        let serial = conn
            .serial
            .ok_or("No se encontró serial del dispositivo.")?;
        generate_radiography(
            &app,
            &serial,
            conn.brand.unwrap_or_else(|| "Android".into()),
            conn.model.unwrap_or_else(|| "Dispositivo".into()),
            conn.android_version.unwrap_or_else(|| "?".into()),
            conn.lock_warnings,
        )
    })
    .await
}

#[tauri::command]
async fn cmd_scan_security(
    app: tauri::AppHandle,
    serial: String,
) -> Result<Vec<SecurityFinding>, String> {
    run_blocking(move || scan_security_risks(&app, &serial)).await
}

#[tauri::command]
async fn cmd_simulate_cleanup(
    app: tauri::AppHandle,
    serial: String,
    packages: Vec<String>,
) -> Result<SimulationEstimate, String> {
    run_blocking(move || simulate_cleanup(&app, &serial, packages)).await
}

#[tauri::command]
async fn cmd_apply_cleanup(
    app: tauri::AppHandle,
    serial: String,
    packages: Vec<String>,
) -> Result<CleanupResult, String> {
    run_blocking(move || apply_cleanup(&app, &serial, packages)).await
}

#[tauri::command]
async fn cmd_list_backups(
    app: tauri::AppHandle,
    serial: String,
) -> Result<Vec<BackupSnapshot>, String> {
    run_blocking(move || list_backups(&app, &serial)).await
}

#[tauri::command]
async fn cmd_restore_backup(
    app: tauri::AppHandle,
    serial: String,
    backup_id: String,
) -> Result<String, String> {
    run_blocking(move || restore_backup(&app, &serial, &backup_id)).await
}

#[tauri::command]
async fn cmd_list_disabled_apps(
    app: tauri::AppHandle,
    serial: String,
) -> Result<Vec<String>, String> {
    run_blocking(move || list_disabled_apps(&app, &serial)).await
}

#[tauri::command]
async fn cmd_enable_app(
    app: tauri::AppHandle,
    serial: String,
    package: String,
) -> Result<String, String> {
    run_blocking(move || enable_app(&app, &serial, &package)).await
}

#[tauri::command]
async fn cmd_boost_ram(
    app: tauri::AppHandle,
    serial: String,
    target_packages: Vec<String>,
) -> Result<RamBoostResult, String> {
    run_blocking(move || boost_ram_and_processes(&app, &serial, target_packages)).await
}

#[tauri::command]
async fn cmd_activate_game_turbo(
    app: tauri::AppHandle,
    serial: String,
    game_package: String,
    scale_percent: u32,
    pause_packages: Vec<String>,
    allow_global_fallback: Option<bool>,
) -> Result<GameTurboResult, String> {
    let allow_global = allow_global_fallback.unwrap_or(false);
    run_blocking(move || {
        activate_game_turbo(
            &app,
            &serial,
            game_package,
            scale_percent,
            pause_packages,
            allow_global,
        )
    })
    .await
}

#[tauri::command]
async fn cmd_deactivate_game_turbo(
    app: tauri::AppHandle,
    serial: String,
    paused_apps: Vec<String>,
    backup_id: Option<String>,
) -> Result<String, String> {
    run_blocking(move || deactivate_game_turbo(&app, &serial, paused_apps, backup_id)).await
}

#[tauri::command]
async fn cmd_get_network_status(
    app: tauri::AppHandle,
    serial: String,
) -> Result<NetworkStatus, String> {
    run_blocking(move || Ok(get_network_status(&app, &serial))).await
}

#[tauri::command]
async fn cmd_measure_ping(
    app: tauri::AppHandle,
    serial: String,
    target_host: String,
) -> Result<PingReport, String> {
    run_blocking(move || measure_ping(&app, &serial, &target_host)).await
}

#[tauri::command]
async fn cmd_apply_network_boost(
    app: tauri::AppHandle,
    serial: String,
    dns_preset: String,
    game_package: Option<String>,
    restrict_background: bool,
    keep_wifi_awake: bool,
) -> Result<NetworkBoostResult, String> {
    run_blocking(move || {
        apply_network_boost(
            &app,
            &serial,
            &dns_preset,
            game_package,
            restrict_background,
            keep_wifi_awake,
        )
    })
    .await
}

#[tauri::command]
async fn cmd_reset_network(app: tauri::AppHandle, serial: String) -> Result<NetworkStatus, String> {
    run_blocking(move || reset_network_settings(&app, &serial)).await
}

#[tauri::command]
async fn cmd_uninstall_risky_app(
    app: tauri::AppHandle,
    serial: String,
    package: String,
) -> Result<String, String> {
    run_blocking(move || uninstall_risky_app(&app, &serial, &package)).await
}

#[tauri::command]
async fn cmd_save_remote_rules(app: tauri::AppHandle, raw_json: String) -> Result<String, String> {
    run_blocking(move || save_remote_database(&app, &raw_json)).await
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![
            cmd_check_connection,
            cmd_wireless_pair,
            cmd_wireless_connect,
            cmd_get_radiography,
            cmd_scan_security,
            cmd_simulate_cleanup,
            cmd_apply_cleanup,
            cmd_list_backups,
            cmd_restore_backup,
            cmd_list_disabled_apps,
            cmd_enable_app,
            cmd_boost_ram,
            cmd_activate_game_turbo,
            cmd_deactivate_game_turbo,
            cmd_get_network_status,
            cmd_measure_ping,
            cmd_apply_network_boost,
            cmd_reset_network,
            cmd_uninstall_risky_app,
            cmd_save_remote_rules
        ])
        .run(tauri::generate_context!())
        .expect("error al iniciar DroidPulse Optimizer");
}
