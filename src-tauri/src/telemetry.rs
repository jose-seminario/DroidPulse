use crate::adb::{run_shell, run_shell_args};
use crate::safety::{is_hard_protected, is_valid_package_name, SafetyLevel};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::PathBuf;
use tauri::{AppHandle, Manager};

const BUNDLED_DB_JSON: &str = include_str!("../resources/bloatware_db.json");

const KNOWN_STORES: &[&str] = &[
    "com.android.vending",
    "com.sec.android.app.samsungapps",
    "com.xiaomi.mipicks",
    "com.huawei.appmarket",
    "com.heytap.market",
    "com.oppo.market",
    "com.bbk.appstore",
    "com.amazon.venezia",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BloatRule {
    pub package: String,
    pub label: String,
    pub brand: String,
    pub level: SafetyLevel,
    pub description: String,
    pub est_ram_mb: u32,
    pub est_storage_mb: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct KnownGame {
    pub package: String,
    pub name: String,
    pub icon: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BloatDatabase {
    pub version: String,
    pub rules: Vec<BloatRule>,
    pub games: Vec<KnownGame>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProcessMetric {
    pub package_name: String,
    pub ram_mb: f64,
    pub is_protected: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClassifiedApp {
    pub package: String,
    pub label: String,
    pub description: String,
    pub level: SafetyLevel,
    pub reason: String,
    pub est_ram_mb: u32,
    pub est_storage_mb: u32,
    pub live_ram_mb: f64,
    pub is_system: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledGame {
    pub package: String,
    pub name: String,
    pub icon: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LiveMetrics {
    pub ram_total_mb: f64,
    pub ram_available_mb: f64,
    pub ram_used_mb: f64,
    pub zram_total_mb: f64,
    pub storage_total_gb: f64,
    pub storage_free_gb: f64,
    pub battery_level: u32,
    pub temperature_c: f64,
    pub top_processes: Vec<ProcessMetric>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RadiographyReport {
    pub serial: String,
    pub brand: String,
    pub model: String,
    pub android_version: String,
    pub metrics: LiveMetrics,
    pub apps: Vec<ClassifiedApp>,
    pub games: Vec<InstalledGame>,
    pub user_packages: Vec<String>,
    pub green_count: usize,
    pub yellow_count: usize,
    pub red_count: usize,
    pub lock_warnings: Vec<String>,
    pub db_version: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SecurityFinding {
    pub package: String,
    pub installer: String,
    pub is_sideloaded: bool,
    pub risk_level: String, // "high" | "medium"
    pub dangerous_permissions: Vec<String>,
    pub summary: String,
}

fn database_cache_path(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo ubicar carpeta de datos: {}", e))?;
    fs::create_dir_all(&dir).map_err(|e| format!("Error creando carpeta de datos: {}", e))?;
    Ok(dir.join("bloatware_db.json"))
}

pub fn load_database(app: Option<&AppHandle>) -> BloatDatabase {
    if let Some(handle) = app {
        if let Ok(path) = database_cache_path(handle) {
            if let Ok(raw) = fs::read_to_string(&path) {
                if let Ok(db) = serde_json::from_str::<BloatDatabase>(&raw) {
                    if !db.version.trim().is_empty() && !db.rules.is_empty() {
                        return db;
                    }
                }
            }
        }
    }

    serde_json::from_str(BUNDLED_DB_JSON).unwrap_or(BloatDatabase {
        version: "1.0.0".into(),
        rules: vec![],
        games: vec![],
    })
}

pub fn save_remote_database(app: &AppHandle, raw_json: &str) -> Result<String, String> {
    let db: BloatDatabase = serde_json::from_str(raw_json)
        .map_err(|e| format!("El catálogo remoto tiene formato inválido: {}", e))?;

    if db.version.trim().is_empty() || db.rules.is_empty() {
        return Err("El catálogo remoto está vacío o sin versión.".into());
    }
    if db.rules.iter().any(|r| !is_valid_package_name(&r.package)) {
        return Err("El catálogo remoto contiene un nombre de paquete inválido.".into());
    }
    if db.games.iter().any(|g| !is_valid_package_name(&g.package)) {
        return Err("El catálogo remoto contiene un paquete de juego inválido.".into());
    }

    let path = database_cache_path(app)?;
    let tmp = path.with_extension("json.tmp");
    let pretty = serde_json::to_string_pretty(&db).map_err(|e| e.to_string())?;
    fs::write(&tmp, pretty).map_err(|e| format!("Error guardando catálogo: {}", e))?;
    fs::rename(&tmp, &path).map_err(|e| format!("Error activando catálogo: {}", e))?;
    Ok(db.version)
}

pub fn get_dynamic_protected_packages(app: &AppHandle, serial: &str) -> HashSet<String> {
    let mut set = HashSet::new();

    // Protect current keyboard (IME)
    if let Ok(ime) = run_shell_args(
        app,
        serial,
        &["settings", "get", "secure", "default_input_method"],
    ) {
        if let Some(pkg) = ime.trim().split('/').next() {
            if is_valid_package_name(pkg) {
                set.insert(pkg.to_string());
            }
        }
    }

    // Protect active launcher
    if let Ok(home) = run_shell_args(
        app,
        serial,
        &[
            "cmd",
            "package",
            "resolve-activity",
            "--brief",
            "-c",
            "android.intent.category.HOME",
            "-a",
            "android.intent.action.MAIN",
        ],
    ) {
        for line in home.lines() {
            if let Some(pkg) = line.trim().split('/').next() {
                if is_valid_package_name(pkg) && !pkg.starts_with("priority") {
                    set.insert(pkg.to_string());
                }
            }
        }
    }

    set
}

pub fn parse_meminfo(meminfo: &str) -> (f64, f64, f64) {
    let mut ram_total_mb = 0.0;
    let mut ram_available_mb = 0.0;
    let mut zram_total_mb = 0.0;
    for line in meminfo.lines() {
        let parts: Vec<&str> = line.split_whitespace().collect();
        if parts.len() >= 2 {
            let kb: f64 = parts[1].parse().unwrap_or(0.0);
            if line.starts_with("MemTotal:") {
                ram_total_mb = (kb / 1024.0).round();
            } else if line.starts_with("MemAvailable:") {
                ram_available_mb = (kb / 1024.0).round();
            } else if line.starts_with("SwapTotal:") {
                zram_total_mb = (kb / 1024.0).round();
            }
        }
    }
    (ram_total_mb, ram_available_mb, zram_total_mb)
}

pub fn parse_df_data(df_out: &str) -> (f64, f64) {
    let tokens: Vec<&str> = df_out
        .lines()
        .skip(1)
        .flat_map(|l| l.split_whitespace())
        .collect();
    if tokens.len() >= 4 {
        if let (Ok(total_kb), Ok(avail_kb)) = (tokens[1].parse::<f64>(), tokens[3].parse::<f64>()) {
            let total_gb = ((total_kb / 1_048_576.0) * 10.0).round() / 10.0;
            let free_gb = ((avail_kb / 1_048_576.0) * 10.0).round() / 10.0;
            return (total_gb, free_gb);
        }
    }
    (0.0, 0.0)
}

pub fn parse_battery(batt_out: &str) -> (u32, f64) {
    let mut battery_level = 0;
    let mut temperature_c = 0.0;
    for line in batt_out.lines() {
        let trimmed = line.trim();
        if let Some(val) = trimmed.strip_prefix("level:") {
            battery_level = val.trim().parse().unwrap_or(0);
        } else if let Some(val) = trimmed.strip_prefix("temperature:") {
            let raw: f64 = val.trim().parse().unwrap_or(0.0);
            temperature_c = (raw / 10.0 * 10.0).round() / 10.0;
        }
    }
    (battery_level, temperature_c)
}

pub fn parse_ps_rss(ps_out: &str) -> HashMap<String, f64> {
    let mut process_map: HashMap<String, f64> = HashMap::new();
    for line in ps_out.lines().skip(1) {
        let parts: Vec<&str> = line.split_whitespace().collect();
        if parts.len() >= 2 {
            if let Ok(rss_kb) = parts[0].parse::<f64>() {
                let name = parts[1].split(':').next().unwrap_or(parts[1]);
                if name.contains('.') && rss_kb > 1024.0 {
                    let mb = rss_kb / 1024.0;
                    *process_map.entry(name.to_string()).or_insert(0.0) += mb;
                }
            }
        }
    }
    for val in process_map.values_mut() {
        *val = (*val * 10.0).round() / 10.0;
    }
    process_map
}

pub fn parse_dumpsys_meminfo_pss(stdout: &str) -> HashMap<String, f64> {
    let mut map: HashMap<String, f64> = HashMap::new();
    let mut in_section = false;
    for line in stdout.lines() {
        if line.contains("Total PSS by process") {
            in_section = true;
            continue;
        }
        if in_section && line.trim().is_empty() && !map.is_empty() {
            break;
        }
        if !in_section {
            continue;
        }
        let Some((left, right)) = line.split_once(':') else {
            continue;
        };
        let digits: String = left.chars().filter(|c| c.is_ascii_digit()).collect();
        let Ok(kb) = digits.parse::<f64>() else {
            continue;
        };
        let Some(raw_name) = right.trim().split_whitespace().next() else {
            continue;
        };
        let pkg = raw_name.split(':').next().unwrap_or(raw_name);
        if pkg.contains('.') && kb > 1024.0 {
            *map.entry(pkg.to_string()).or_insert(0.0) += kb / 1024.0;
        }
    }
    for val in map.values_mut() {
        *val = (*val * 10.0).round() / 10.0;
    }
    map
}

pub fn read_live_metrics_with_map(
    app: &AppHandle,
    serial: &str,
    protected: &HashSet<String>,
) -> (LiveMetrics, HashMap<String, f64>) {
    let meminfo = run_shell_args(app, serial, &["cat", "/proc/meminfo"]).unwrap_or_default();
    let (ram_total_mb, ram_available_mb, zram_total_mb) = parse_meminfo(&meminfo);
    let ram_used_mb = (ram_total_mb - ram_available_mb).max(0.0);

    let df_out = run_shell_args(app, serial, &["df", "-k", "/data"]).unwrap_or_default();
    let (storage_total_gb, storage_free_gb) = parse_df_data(&df_out);

    let batt_out = run_shell_args(app, serial, &["dumpsys", "battery"]).unwrap_or_default();
    let (battery_level, temperature_c) = parse_battery(&batt_out);

    let ps_out =
        run_shell_args(app, serial, &["ps", "-A", "-o", "RSS,NAME"]).unwrap_or_default();
    let mut process_map = parse_ps_rss(&ps_out);
    if process_map.is_empty() {
        let mem_pss = run_shell(app, serial, "dumpsys meminfo | head -n 90").unwrap_or_default();
        process_map = parse_dumpsys_meminfo_pss(&mem_pss);
    }

    let mut top_processes: Vec<ProcessMetric> = process_map
        .iter()
        .filter(|(_, ram)| **ram >= 10.0)
        .map(|(pkg, ram)| ProcessMetric {
            is_protected: is_hard_protected(pkg, protected).is_some(),
            package_name: pkg.clone(),
            ram_mb: *ram,
        })
        .collect();

    top_processes.sort_by(|a, b| {
        b.ram_mb
            .partial_cmp(&a.ram_mb)
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    top_processes.truncate(15);

    (
        LiveMetrics {
            ram_total_mb,
            ram_available_mb,
            ram_used_mb,
            zram_total_mb,
            storage_total_gb,
            storage_free_gb,
            battery_level,
            temperature_c,
            top_processes,
        },
        process_map,
    )
}

pub fn generate_radiography(
    app: &AppHandle,
    serial: &str,
    brand: String,
    model: String,
    android_version: String,
    lock_warnings: Vec<String>,
) -> Result<RadiographyReport, String> {
    let db = load_database(Some(app));
    let protected = get_dynamic_protected_packages(app, serial);
    let (metrics, live_ram_lookup) = read_live_metrics_with_map(app, serial, &protected);

    let sys_raw =
        run_shell_args(app, serial, &["pm", "list", "packages", "-s"]).unwrap_or_default();
    let sys_set: HashSet<String> = sys_raw
        .lines()
        .filter_map(|l| l.strip_prefix("package:"))
        .map(|s| s.trim().to_string())
        .collect();

    let all_raw = run_shell_args(app, serial, &["pm", "list", "packages", "-e"])?;
    let installed_pkgs: HashSet<String> = all_raw
        .lines()
        .filter_map(|l| l.strip_prefix("package:"))
        .map(|s| s.trim().to_string())
        .collect();

    let rule_map: HashMap<String, &BloatRule> =
        db.rules.iter().map(|r| (r.package.clone(), r)).collect();

    let mut games = Vec::new();
    for g in &db.games {
        if installed_pkgs.contains(&g.package) {
            games.push(InstalledGame {
                package: g.package.clone(),
                name: g.name.clone(),
                icon: g.icon.clone(),
            });
        }
    }

    let mut user_packages: Vec<String> = installed_pkgs
        .iter()
        .filter(|pkg| !sys_set.contains(*pkg) && is_hard_protected(pkg, &protected).is_none())
        .cloned()
        .collect();
    user_packages.sort();

    let mut apps = Vec::new();
    let mut green_count = 0usize;
    let mut yellow_count = 0usize;
    let mut red_count = 0usize;

    for pkg in &installed_pkgs {
        let is_system = sys_set.contains(pkg);
        let live_ram_mb = *live_ram_lookup.get(pkg).unwrap_or(&0.0);

        if let Some(red_reason) = is_hard_protected(pkg, &protected) {
            red_count += 1;
            apps.push(ClassifiedApp {
                package: pkg.clone(),
                label: pretty_name(pkg),
                description: red_reason.to_string(),
                level: SafetyLevel::Red,
                reason: red_reason.to_string(),
                est_ram_mb: 0,
                est_storage_mb: 0,
                live_ram_mb,
                is_system,
            });
            continue;
        }

        if let Some(rule) = rule_map.get(pkg) {
            match rule.level {
                SafetyLevel::Green => green_count += 1,
                SafetyLevel::Yellow | SafetyLevel::Orange => yellow_count += 1,
                SafetyLevel::Red => red_count += 1,
            }
            apps.push(ClassifiedApp {
                package: pkg.clone(),
                label: rule.label.clone(),
                description: rule.description.clone(),
                level: rule.level.clone(),
                reason: "Regla verificada del catálogo".into(),
                est_ram_mb: rule.est_ram_mb,
                est_storage_mb: rule.est_storage_mb,
                live_ram_mb,
                is_system,
            });
        } else if !is_system && !games.iter().any(|g| &g.package == pkg) {
            // Only report real measured RAM (never invent storage or RAM numbers).
            yellow_count += 1;
            apps.push(ClassifiedApp {
                package: pkg.clone(),
                label: pretty_name(pkg),
                description:
                    "App instalada por el usuario. Puedes pausarla en Modo Juego o deshabilitarla."
                        .into(),
                level: SafetyLevel::Yellow,
                reason: "Instalada por usuario".into(),
                est_ram_mb: live_ram_mb.round() as u32,
                est_storage_mb: 0,
                live_ram_mb,
                is_system: false,
            });
        }
    }

    // Sort: Green first, then Yellow (highest live RAM first), then Red
    apps.sort_by(|a, b| {
        let rank = |lvl: &SafetyLevel| match lvl {
            SafetyLevel::Green => 0,
            SafetyLevel::Yellow => 1,
            SafetyLevel::Orange => 2,
            SafetyLevel::Red => 3,
        };
        rank(&a.level).cmp(&rank(&b.level)).then_with(|| {
            b.live_ram_mb
                .partial_cmp(&a.live_ram_mb)
                .unwrap_or(std::cmp::Ordering::Equal)
        })
    });

    Ok(RadiographyReport {
        serial: serial.to_string(),
        brand,
        model,
        android_version,
        metrics,
        apps,
        games,
        user_packages,
        green_count,
        yellow_count,
        red_count,
        lock_warnings,
        db_version: db.version,
    })
}

pub fn parse_package_installer_line(line: &str) -> Option<(String, String, bool)> {
    let trimmed = line.trim();
    let rest = trimmed.strip_prefix("package:")?;
    let mut parts = rest.split_whitespace();
    let pkg = parts.next()?;
    if !is_valid_package_name(pkg) {
        return None;
    }
    let raw_installer = parts
        .find(|p| p.starts_with("installer="))
        .and_then(|p| p.strip_prefix("installer="))
        .unwrap_or("null");

    let is_known_store = KNOWN_STORES.contains(&raw_installer);
    let is_sideloaded = !is_known_store;
    let display_installer = if raw_installer == "null" || raw_installer.is_empty() {
        "Sin tienda (APK manual / adb)".to_string()
    } else {
        raw_installer.to_string()
    };

    Some((pkg.to_string(), display_installer, is_sideloaded))
}

pub fn has_granted_permission(perm_dump: &str, perm: &str) -> bool {
    let needle = format!("{}: granted=true", perm);
    perm_dump.lines().any(|line| line.contains(&needle))
}

pub fn has_appops_allow(raw: &str) -> bool {
    raw.lines().any(|line| {
        let low = line.trim().to_lowercase();
        if low.contains("disallow") || low.contains("not allowed") {
            return false;
        }
        low == "allow"
            || low.contains(": allow")
            || low.contains("=allow")
            || low.ends_with(" allow")
            || low.contains(" allow;")
    })
}

pub fn scan_security_risks(app: &AppHandle, serial: &str) -> Result<Vec<SecurityFinding>, String> {
    let raw = run_shell_args(app, serial, &["pm", "list", "packages", "-3", "-i"])?;
    let enabled_acc = run_shell_args(
        app,
        serial,
        &[
            "settings",
            "get",
            "secure",
            "enabled_accessibility_services",
        ],
    )
    .unwrap_or_default();

    let targets: Vec<(String, String, bool)> = raw
        .lines()
        .filter_map(parse_package_installer_line)
        .collect();

    let mut findings = Vec::new();
    let watched = [
        ("android.permission.SYSTEM_ALERT_WINDOW", "Dibujar sobre otras apps"),
        ("android.permission.BIND_ACCESSIBILITY_SERVICE", "Control de Accesibilidad"),
        ("android.permission.READ_SMS", "Leer tus SMS / códigos"),
        ("android.permission.RECEIVE_SMS", "Interceptar SMS"),
        ("android.permission.REQUEST_INSTALL_PACKAGES", "Instalar otras apps"),
        ("android.permission.READ_CALL_LOG", "Leer historial de llamadas"),
    ];

    // Batch 12 packages per adb shell invocation for ~10x faster scanning on real phones.
    for chunk in targets.chunks(12) {
        let mut script = String::new();
        for (pkg, _, _) in chunk {
            script.push_str(&format!(
                "echo '===DP_PKG:{0}==='; dumpsys package {0} | grep -E 'granted=true'; echo '===DP_OVERLAY==='; cmd appops get {0} SYSTEM_ALERT_WINDOW; echo '===DP_INSTALL==='; cmd appops get {0} REQUEST_INSTALL_PACKAGES; ",
                pkg
            ));
        }
        let combined = run_shell(app, serial, &script).unwrap_or_default();

        for (pkg, installer, is_sideloaded) in chunk {
            let marker = format!("===DP_PKG:{}===", pkg);
            let pkg_block = combined
                .split_once(&marker)
                .map(|(_, after)| after.split_once("===DP_PKG:").map(|(b, _)| b).unwrap_or(after))
                .unwrap_or("");

            let (perm_dump, rest) = pkg_block
                .split_once("===DP_OVERLAY===")
                .unwrap_or((pkg_block, ""));
            let (overlay_op, install_op) = rest.split_once("===DP_INSTALL===").unwrap_or((rest, ""));

            let mut dangerous_permissions = Vec::new();
            for (perm, friendly) in watched {
                let granted = match perm {
                    "android.permission.SYSTEM_ALERT_WINDOW" => {
                        has_appops_allow(overlay_op) || has_granted_permission(perm_dump, perm)
                    }
                    "android.permission.REQUEST_INSTALL_PACKAGES" => {
                        has_appops_allow(install_op) || has_granted_permission(perm_dump, perm)
                    }
                    "android.permission.BIND_ACCESSIBILITY_SERVICE" => enabled_acc
                        .split(':')
                        .any(|entry| entry.trim().starts_with(&format!("{}/", pkg))),
                    _ => has_granted_permission(perm_dump, perm),
                };
                if granted {
                    dangerous_permissions.push(friendly.to_string());
                }
            }

            if !dangerous_permissions.is_empty()
                && (*is_sideloaded || dangerous_permissions.len() >= 2)
            {
                let risk_level = if *is_sideloaded && dangerous_permissions.len() >= 2 {
                    "high".to_string()
                } else {
                    "medium".to_string()
                };
                let summary = if *is_sideloaded {
                    format!(
                        "Origen fuera de tienda oficial ({}) con permisos sensibles activos.",
                        installer
                    )
                } else {
                    "Acumula múltiples permisos de alto privilegio en segundo plano.".to_string()
                };

                findings.push(SecurityFinding {
                    package: pkg.clone(),
                    installer: installer.clone(),
                    is_sideloaded: *is_sideloaded,
                    risk_level,
                    dangerous_permissions,
                    summary,
                });
            }
        }
    }

    findings.sort_by(|a, b| {
        let rank = |lvl: &str| if lvl == "high" { 0 } else { 1 };
        rank(&a.risk_level).cmp(&rank(&b.risk_level))
    });

    Ok(findings)
}

fn pretty_name(pkg: &str) -> String {
    let last = pkg.split('.').last().unwrap_or(pkg);
    let mut chars = last.chars();
    match chars.next() {
        Some(first) => first.to_uppercase().collect::<String>() + chars.as_str(),
        None => pkg.to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_meminfo_and_df_and_battery() {
        let mem = "MemTotal:       3912000 kB\nMemAvailable:   1234000 kB\nSwapTotal:      2097152 kB\n";
        assert_eq!(parse_meminfo(mem), (3820.0, 1205.0, 2048.0));

        let df = "Filesystem     1K-blocks    Used Available Use% Mounted on\n/dev/block/dm-5 50331648 40000000 10331648 80% /data\n";
        assert_eq!(parse_df_data(df), (48.0, 9.9));

        let batt = "Current Battery Service state:\n  level: 74\n  temperature: 382\n";
        assert_eq!(parse_battery(batt), (74, 38.2));
    }

    #[test]
    fn parses_wrapped_df_and_ps() {
        let df_wrapped = "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/bootdevice/by-name/userdata\n 60000000 50000000 10000000 84% /data\n";
        assert_eq!(parse_df_data(df_wrapped), (57.2, 9.5));

        let ps = "RSS NAME\n204800 com.facebook.katana\n102400 com.facebook.katana:mqtt\n512 kworker\n";
        let map = parse_ps_rss(ps);
        assert_eq!(map.get("com.facebook.katana"), Some(&300.0));
        assert!(!map.contains_key("kworker"));
    }

    #[test]
    fn flags_null_installer_as_sideloaded() {
        let (_, inst, sideloaded) =
            parse_package_installer_line("package:com.evil.app  installer=null").unwrap();
        assert!(sideloaded);
        assert!(inst.contains("Sin tienda"));

        let (_, _, sideloaded_play) =
            parse_package_installer_line("package:com.ok.app  installer=com.android.vending")
                .unwrap();
        assert!(!sideloaded_play);

        let (_, _, sideloaded_wa) =
            parse_package_installer_line("package:com.apk.wa  installer=com.whatsapp").unwrap();
        assert!(sideloaded_wa);
    }

    #[test]
    fn matches_exact_granted_permissions() {
        let dump = "      android.permission.READ_SMS: granted=true, flags=[ USER_SET ]\n      android.permission.READ_SMS_OTHER: granted=true\n      android.permission.RECEIVE_SMS: granted=false\n";
        assert!(has_granted_permission(dump, "android.permission.READ_SMS"));
        assert!(!has_granted_permission(dump, "android.permission.RECEIVE_SMS"));
        assert!(!has_granted_permission(dump, "android.permission.READ_CALL_LOG"));
    }

    #[test]
    fn parses_dumpsys_meminfo_fallback_and_appops_allow() {
        let mem = "Total PSS by process:\n    214,512K: com.facebook.katana (pid 4120)\n    102,400K: com.zhiliaoapp.musically:push (pid 5221)\n      512K: kworker\n";
        let map = parse_dumpsys_meminfo_pss(mem);
        assert!(map.contains_key("com.facebook.katana"));
        assert!(map.contains_key("com.zhiliaoapp.musically"));
        assert!(!map.contains_key("kworker"));

        assert!(has_appops_allow("SYSTEM_ALERT_WINDOW: allow"));
        assert!(has_appops_allow("Uid mode: allow;"));
        assert!(!has_appops_allow("SYSTEM_ALERT_WINDOW: disallow"));
        assert!(!has_appops_allow("not allowed"));
        assert!(!has_appops_allow("No operations."));
    }
}
