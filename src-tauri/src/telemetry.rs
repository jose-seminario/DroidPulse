use crate::adb::run_shell;
use crate::safety::{is_hard_protected, is_valid_package_name, SafetyLevel};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use tauri::AppHandle;

const BUNDLED_DB_JSON: &str = include_str!("../resources/bloatware_db.json");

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

pub fn load_database() -> BloatDatabase {
    serde_json::from_str(BUNDLED_DB_JSON).unwrap_or(BloatDatabase {
        version: "1.0.0".into(),
        rules: vec![],
        games: vec![],
    })
}

pub fn get_dynamic_protected_packages(app: &AppHandle, serial: &str) -> HashSet<String> {
    let mut set = HashSet::new();

    // Protect current keyboard (IME)
    if let Ok(ime) = run_shell(app, serial, "settings get secure default_input_method") {
        if let Some(pkg) = ime.trim().split('/').next() {
            if pkg.contains('.') {
                set.insert(pkg.to_string());
            }
        }
    }

    // Protect active launcher
    if let Ok(home) = run_shell(
        app,
        serial,
        "cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN",
    ) {
        for line in home.lines() {
            if let Some(pkg) = line.trim().split('/').next() {
                if pkg.contains('.') && !pkg.starts_with("priority") {
                    set.insert(pkg.to_string());
                }
            }
        }
    }

    set
}

pub fn read_live_metrics(
    app: &AppHandle,
    serial: &str,
    protected: &HashSet<String>,
) -> LiveMetrics {
    let mut ram_total_mb = 0.0;
    let mut ram_available_mb = 0.0;
    let mut zram_total_mb = 0.0;

    if let Ok(meminfo) = run_shell(app, serial, "cat /proc/meminfo") {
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
    }
    let ram_used_mb = (ram_total_mb - ram_available_mb).max(0.0);

    let mut storage_total_gb = 0.0;
    let mut storage_free_gb = 0.0;
    if let Ok(df_out) = run_shell(app, serial, "df -k /data") {
        let tokens: Vec<&str> = df_out.lines().skip(1).flat_map(|l| l.split_whitespace()).collect();
        // Expect at least: [Filesystem, 1K-blocks, Used, Available, Use%, Mounted]
        if tokens.len() >= 4 {
            if let (Ok(total_kb), Ok(avail_kb)) =
                (tokens[1].parse::<f64>(), tokens[3].parse::<f64>())
            {
                storage_total_gb = ((total_kb / 1_048_576.0) * 10.0).round() / 10.0;
                storage_free_gb = ((avail_kb / 1_048_576.0) * 10.0).round() / 10.0;
            }
        }
    }

    let mut battery_level = 0;
    let mut temperature_c = 0.0;
    if let Ok(batt_out) = run_shell(app, serial, "dumpsys battery") {
        for line in batt_out.lines() {
            let trimmed = line.trim();
            if let Some(val) = trimmed.strip_prefix("level:") {
                battery_level = val.trim().parse().unwrap_or(0);
            } else if let Some(val) = trimmed.strip_prefix("temperature:") {
                let raw: f64 = val.trim().parse().unwrap_or(0.0);
                temperature_c = (raw / 10.0 * 10.0).round() / 10.0;
            }
        }
    }

    let mut process_map: HashMap<String, f64> = HashMap::new();
    if let Ok(ps_out) = run_shell(app, serial, "ps -A -o RSS,NAME") {
        for line in ps_out.lines().skip(1) {
            let parts: Vec<&str> = line.split_whitespace().collect();
            if parts.len() >= 2 {
                if let Ok(rss_kb) = parts[0].parse::<f64>() {
                    let name = parts[1].split(':').next().unwrap_or(parts[1]);
                    if name.contains('.') && rss_kb > 10240.0 {
                        let mb = (rss_kb / 1024.0 * 10.0).round() / 10.0;
                        let entry = process_map.entry(name.to_string()).or_insert(0.0);
                        *entry += mb;
                    }
                }
            }
        }
    }

    let mut top_processes: Vec<ProcessMetric> = process_map
        .into_iter()
        .map(|(pkg, ram)| ProcessMetric {
            is_protected: is_hard_protected(&pkg, protected).is_some(),
            package_name: pkg,
            ram_mb: (ram * 10.0).round() / 10.0,
        })
        .collect();

    top_processes.sort_by(|a, b| {
        b.ram_mb
            .partial_cmp(&a.ram_mb)
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    top_processes.truncate(12);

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
    }
}

pub fn generate_radiography(
    app: &AppHandle,
    serial: &str,
    brand: String,
    model: String,
    android_version: String,
    lock_warnings: Vec<String>,
) -> Result<RadiographyReport, String> {
    let db = load_database();
    let protected = get_dynamic_protected_packages(app, serial);
    let metrics = read_live_metrics(app, serial, &protected);

    let live_ram_lookup: HashMap<String, f64> = metrics
        .top_processes
        .iter()
        .map(|p| (p.package_name.clone(), p.ram_mb))
        .collect();

    let sys_raw = run_shell(app, serial, "pm list packages -s").unwrap_or_default();
    let sys_set: HashSet<String> = sys_raw
        .lines()
        .filter_map(|l| l.strip_prefix("package:"))
        .map(|s| s.trim().to_string())
        .collect();

    let all_raw = run_shell(app, serial, "pm list packages -e")?;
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
                reason: "Regla verificada por marca/modelo".into(),
                est_ram_mb: rule.est_ram_mb,
                est_storage_mb: rule.est_storage_mb,
                live_ram_mb,
                is_system,
            });
        } else if !is_system && !games.iter().any(|g| &g.package == pkg) {
            // User-installed apps go into Yellow ("Tú decides / Congelar en modo juego")
            yellow_count += 1;
            apps.push(ClassifiedApp {
                package: pkg.clone(),
                label: pretty_name(pkg),
                description: "App de usuario. Recomendado congelar en segundo plano al jugar.".into(),
                level: SafetyLevel::Yellow,
                reason: "Instalada por usuario".into(),
                est_ram_mb: live_ram_mb.round() as u32,
                est_storage_mb: 45,
                live_ram_mb,
                is_system: false,
            });
        }
    }

    // Sort: Green first, then Yellow, then Red
    apps.sort_by_key(|a| match a.level {
        SafetyLevel::Green => 0,
        SafetyLevel::Yellow => 1,
        SafetyLevel::Orange => 2,
        SafetyLevel::Red => 3,
    });

    Ok(RadiographyReport {
        serial: serial.to_string(),
        brand,
        model,
        android_version,
        metrics,
        apps,
        games,
        green_count,
        yellow_count,
        red_count,
        lock_warnings,
        db_version: db.version,
    })
}

pub fn scan_security_risks(app: &AppHandle, serial: &str) -> Result<Vec<SecurityFinding>, String> {
    let raw = run_shell(app, serial, "pm list packages -3 -i")?;
    let enabled_acc = run_shell(app, serial, "settings get secure enabled_accessibility_services")
        .unwrap_or_default();
    let mut findings = Vec::new();

    for line in raw.lines().take(35) {
        // Format: package:com.example.app  installer=com.android.vending
        let trimmed = line.trim();
        let Some(rest) = trimmed.strip_prefix("package:") else {
            continue;
        };
        let mut parts = rest.split_whitespace();
        let Some(pkg) = parts.next() else {
            continue;
        };
        if !is_valid_package_name(pkg) {
            continue;
        }
        let installer = parts
            .find(|p| p.starts_with("installer="))
            .and_then(|p| p.strip_prefix("installer="))
            .unwrap_or("desconocido")
            .to_string();

        let is_sideloaded = installer != "com.android.vending" && installer != "null";
        let dump_cmd = format!(
            "dumpsys package {} | grep -E 'granted=true'",
            pkg
        );
        let perm_dump = run_shell(app, serial, &dump_cmd).unwrap_or_default();
        let overlay_op = run_shell(app, serial, &format!("cmd appops get {} SYSTEM_ALERT_WINDOW", pkg))
            .unwrap_or_default();
        let install_op = run_shell(
            app,
            serial,
            &format!("cmd appops get {} REQUEST_INSTALL_PACKAGES", pkg),
        )
        .unwrap_or_default();

        let watched = [
            ("android.permission.SYSTEM_ALERT_WINDOW", "Dibujar sobre otras apps"),
            ("android.permission.BIND_ACCESSIBILITY_SERVICE", "Control de Accesibilidad"),
            ("android.permission.READ_SMS", "Leer tus SMS / códigos"),
            ("android.permission.RECEIVE_SMS", "Interceptar SMS"),
            ("android.permission.REQUEST_INSTALL_PACKAGES", "Instalar otras apps"),
            ("android.permission.READ_CALL_LOG", "Leer historial de llamadas"),
        ];

        let mut dangerous_permissions = Vec::new();
        for (perm, friendly) in watched {
            let granted = match perm {
                "android.permission.SYSTEM_ALERT_WINDOW" => {
                    overlay_op.contains("allow")
                        || (perm_dump.contains(perm) && perm_dump.contains("granted=true"))
                }
                "android.permission.REQUEST_INSTALL_PACKAGES" => {
                    install_op.contains("allow")
                        || (perm_dump.contains(perm) && perm_dump.contains("granted=true"))
                }
                "android.permission.BIND_ACCESSIBILITY_SERVICE" => enabled_acc.contains(pkg),
                _ => perm_dump.contains(perm),
            };
            if granted {
                dangerous_permissions.push(friendly.to_string());
            }
        }

        if !dangerous_permissions.is_empty() && (is_sideloaded || dangerous_permissions.len() >= 2) {
            let risk_level = if is_sideloaded && dangerous_permissions.len() >= 2 {
                "high".to_string()
            } else {
                "medium".to_string()
            };
            let summary = if is_sideloaded {
                format!(
                    "Instalada fuera de Play Store (origen: {}) con permisos sensibles.",
                    installer
                )
            } else {
                "Acumula múltiples permisos de alto privilegio en segundo plano.".to_string()
            };

            findings.push(SecurityFinding {
                package: pkg.to_string(),
                installer,
                is_sideloaded,
                risk_level,
                dangerous_permissions,
                summary,
            });
        }
    }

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
