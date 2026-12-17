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
    list_backups, restore_backup, simulate_cleanup, uninstall_risky_app, BackupSnapshot,
    CleanupResult, GameTurboResult, RamBoostResult, SimulationEstimate,
};
use telemetry::{generate_radiography, scan_security_risks, RadiographyReport, SecurityFinding};

#[tauri::command]
fn cmd_check_connection(app: tauri::AppHandle) -> ConnectionState {
    check_connection_status(&app)
}

#[tauri::command]
fn cmd_wireless_pair(
    app: tauri::AppHandle,
    address: String,
    code: String,
) -> Result<String, String> {
    wireless_pair(&app, &address, &code)
}

#[tauri::command]
fn cmd_wireless_connect(app: tauri::AppHandle, address: String) -> Result<String, String> {
    wireless_connect(&app, &address)
}

#[tauri::command]
fn cmd_get_radiography(app: tauri::AppHandle) -> Result<RadiographyReport, String> {
    let conn = check_connection_status(&app);
    if conn.status != "ready" {
        return Err(conn.message);
    }
    let serial = conn.serial.ok_or("No se encontró serial del dispositivo.")?;
    generate_radiography(
        &app,
        &serial,
        conn.brand.unwrap_or_else(|| "Android".into()),
        conn.model.unwrap_or_else(|| "Dispositivo".into()),
        conn.android_version.unwrap_or_else(|| "?".into()),
        conn.lock_warnings,
    )
}

#[tauri::command]
fn cmd_scan_security(app: tauri::AppHandle, serial: String) -> Result<Vec<SecurityFinding>, String> {
    scan_security_risks(&app, &serial)
}

#[tauri::command]
fn cmd_simulate_cleanup(
    app: tauri::AppHandle,
    serial: String,
    packages: Vec<String>,
) -> Result<SimulationEstimate, String> {
    simulate_cleanup(&app, &serial, packages)
}

#[tauri::command]
fn cmd_apply_cleanup(
    app: tauri::AppHandle,
    serial: String,
    packages: Vec<String>,
) -> Result<CleanupResult, String> {
    apply_cleanup(&app, &serial, packages)
}

#[tauri::command]
fn cmd_list_backups(app: tauri::AppHandle, serial: String) -> Result<Vec<BackupSnapshot>, String> {
    list_backups(&app, &serial)
}

#[tauri::command]
fn cmd_restore_backup(
    app: tauri::AppHandle,
    serial: String,
    backup_id: String,
) -> Result<String, String> {
    restore_backup(&app, &serial, &backup_id)
}

#[tauri::command]
fn cmd_boost_ram(
    app: tauri::AppHandle,
    serial: String,
    target_packages: Vec<String>,
) -> Result<RamBoostResult, String> {
    boost_ram_and_processes(&app, &serial, target_packages)
}

#[tauri::command]
fn cmd_activate_game_turbo(
    app: tauri::AppHandle,
    serial: String,
    game_package: String,
    scale_percent: u32,
    pause_packages: Vec<String>,
) -> Result<GameTurboResult, String> {
    activate_game_turbo(&app, &serial, game_package, scale_percent, pause_packages)
}

#[tauri::command]
fn cmd_deactivate_game_turbo(
    app: tauri::AppHandle,
    serial: String,
    paused_apps: Vec<String>,
) -> Result<String, String> {
    deactivate_game_turbo(&app, &serial, paused_apps)
}

#[tauri::command]
fn cmd_get_network_status(app: tauri::AppHandle, serial: String) -> NetworkStatus {
    get_network_status(&app, &serial)
}

#[tauri::command]
fn cmd_measure_ping(
    app: tauri::AppHandle,
    serial: String,
    target_host: String,
) -> Result<PingReport, String> {
    measure_ping(&app, &serial, &target_host)
}

#[tauri::command]
fn cmd_apply_network_boost(
    app: tauri::AppHandle,
    serial: String,
    dns_preset: String,
    game_package: Option<String>,
    restrict_background: bool,
    keep_wifi_awake: bool,
) -> Result<NetworkBoostResult, String> {
    apply_network_boost(
        &app,
        &serial,
        &dns_preset,
        game_package,
        restrict_background,
        keep_wifi_awake,
    )
}

#[tauri::command]
fn cmd_reset_network(app: tauri::AppHandle, serial: String) -> Result<NetworkStatus, String> {
    reset_network_settings(&app, &serial)
}

#[tauri::command]
fn cmd_uninstall_risky_app(
    app: tauri::AppHandle,
    serial: String,
    package: String,
) -> Result<String, String> {
    uninstall_risky_app(&app, &serial, &package)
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
            cmd_boost_ram,
            cmd_activate_game_turbo,
            cmd_deactivate_game_turbo,
            cmd_get_network_status,
            cmd_measure_ping,
            cmd_apply_network_boost,
            cmd_reset_network,
            cmd_uninstall_risky_app
        ])
        .run(tauri::generate_context!())
        .expect("error al iniciar DroidPulse Optimizer");
}
