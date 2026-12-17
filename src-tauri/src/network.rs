use crate::adb::run_shell;
use crate::safety::is_valid_package_name;
use serde::{Deserialize, Serialize};
use tauri::AppHandle;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkStatus {
    pub private_dns_mode: String,
    pub private_dns_host: String,
    pub restrict_background: bool,
    pub wifi_sleep_policy: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PingReport {
    pub target_host: String,
    pub min_ms: f64,
    pub avg_ms: f64,
    pub max_ms: f64,
    pub jitter_ms: f64,
    pub packet_loss_pct: f64,
    pub samples: Vec<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkBoostResult {
    pub status: NetworkStatus,
    pub whitelisted_game: Option<String>,
    pub message: String,
}

pub fn get_network_status(app: &AppHandle, serial: &str) -> NetworkStatus {
    let private_dns_mode = run_shell(app, serial, "settings get global private_dns_mode")
        .unwrap_or_else(|_| "opportunistic".into());
    let private_dns_host = run_shell(app, serial, "settings get global private_dns_specifier")
        .unwrap_or_default();
    let restrict_raw = run_shell(app, serial, "cmd netpolicy get restrict-background")
        .unwrap_or_default();
    let wifi_sleep_policy = run_shell(app, serial, "settings get global wifi_sleep_policy")
        .unwrap_or_else(|_| "0".into());

    NetworkStatus {
        private_dns_mode: clean_setting(&private_dns_mode, "opportunistic"),
        private_dns_host: clean_setting(&private_dns_host, ""),
        restrict_background: restrict_raw.to_lowercase().contains("enabled"),
        wifi_sleep_policy: clean_setting(&wifi_sleep_policy, "0"),
    }
}

pub fn measure_ping(app: &AppHandle, serial: &str, target_host: &str) -> Result<PingReport, String> {
    let host = target_host.trim();
    if host.is_empty()
        || !host
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-')
    {
        return Err("Host inválido para prueba de ping.".into());
    }

    let out = run_shell(app, serial, &format!("ping -c 6 -W 2 {}", host))?;
    let mut samples = Vec::new();
    let mut packet_loss_pct = 0.0;

    for line in out.lines() {
        if let Some(idx) = line.find("time=") {
            let after = &line[idx + 5..];
            if let Some(num_str) = after.split_whitespace().next() {
                if let Ok(ms) = num_str.parse::<f64>() {
                    samples.push((ms * 10.0).round() / 10.0);
                }
            }
        }
        if line.contains("packet loss") {
            for token in line.split_whitespace() {
                if let Some(pct) = token.strip_suffix('%') {
                    if let Ok(val) = pct.parse::<f64>() {
                        packet_loss_pct = val;
                    }
                }
            }
        }
    }

    if samples.is_empty() {
        return Err(format!(
            "No hubo respuesta de {} (verifica que el teléfono tenga Wi-Fi o datos).",
            host
        ));
    }

    let min_ms = samples.iter().copied().fold(f64::INFINITY, f64::min);
    let max_ms = samples.iter().copied().fold(f64::NEG_INFINITY, f64::max);
    let avg_ms = ((samples.iter().sum::<f64>() / samples.len() as f64) * 10.0).round() / 10.0;

    let jitter_ms = if samples.len() > 1 {
        let diffs: f64 = samples.windows(2).map(|w| (w[1] - w[0]).abs()).sum();
        ((diffs / (samples.len() - 1) as f64) * 10.0).round() / 10.0
    } else {
        0.0
    };

    Ok(PingReport {
        target_host: host.to_string(),
        min_ms,
        avg_ms,
        max_ms,
        jitter_ms,
        packet_loss_pct,
        samples,
    })
}

pub fn apply_network_boost(
    app: &AppHandle,
    serial: &str,
    dns_preset: &str,
    game_package: Option<String>,
    restrict_background: bool,
    keep_wifi_awake: bool,
) -> Result<NetworkBoostResult, String> {
    match dns_preset {
        "cloudflare" => {
            let _ = run_shell(app, serial, "settings put global private_dns_mode hostname");
            let _ = run_shell(
                app,
                serial,
                "settings put global private_dns_specifier 1dot1dot1dot1.cloudflare-dns.com",
            );
        }
        "adguard" => {
            let _ = run_shell(app, serial, "settings put global private_dns_mode hostname");
            let _ = run_shell(
                app,
                serial,
                "settings put global private_dns_specifier dns.adguard-dns.com",
            );
        }
        "google" => {
            let _ = run_shell(app, serial, "settings put global private_dns_mode hostname");
            let _ = run_shell(
                app,
                serial,
                "settings put global private_dns_specifier dns.google",
            );
        }
        _ => {
            let _ = run_shell(
                app,
                serial,
                "settings put global private_dns_mode opportunistic",
            );
        }
    }

    if keep_wifi_awake {
        let _ = run_shell(app, serial, "settings put global wifi_sleep_policy 2");
    } else {
        let _ = run_shell(app, serial, "settings put global wifi_sleep_policy 0");
    }

    let mut whitelisted_game = None;
    if restrict_background {
        let _ = run_shell(app, serial, "cmd netpolicy set restrict-background true");
        if let Some(pkg) = game_package
            .as_ref()
            .filter(|p| is_valid_package_name(p))
        {
            let mut found_uid: Option<String> = None;

            if let Ok(uid_out) =
                run_shell(app, serial, &format!("pm list packages -U {}", pkg))
            {
                let prefix = format!("package:{} ", pkg);
                for line in uid_out.lines() {
                    if line.trim().starts_with(&prefix) {
                        for token in line.split_whitespace() {
                            if let Some(uid) = token.strip_prefix("uid:") {
                                if uid.chars().all(|c| c.is_ascii_digit()) {
                                    found_uid = Some(uid.to_string());
                                    break;
                                }
                            }
                        }
                    }
                }
            }

            if found_uid.is_none() {
                if let Ok(dump_uid) =
                    run_shell(app, serial, &format!("dumpsys package {} | grep userId=", pkg))
                {
                    for token in dump_uid.split_whitespace() {
                        if let Some(uid) = token.strip_prefix("userId=") {
                            let clean = uid.trim_end_matches(|c: char| !c.is_ascii_digit());
                            if !clean.is_empty() && clean.chars().all(|c| c.is_ascii_digit()) {
                                found_uid = Some(clean.to_string());
                                break;
                            }
                        }
                    }
                }
            }

            if let Some(uid) = found_uid {
                let _ = run_shell(
                    app,
                    serial,
                    &format!("cmd netpolicy add restrict-background-whitelist {}", uid),
                );
                whitelisted_game = Some(pkg.clone());
            }
        }
    } else {
        let _ = run_shell(app, serial, "cmd netpolicy set restrict-background false");
    }

    let status = get_network_status(app, serial);
    Ok(NetworkBoostResult {
        status,
        whitelisted_game,
        message: "Perfil de red gamer aplicado.".into(),
    })
}

pub fn reset_network_settings(app: &AppHandle, serial: &str) -> Result<NetworkStatus, String> {
    let _ = run_shell(
        app,
        serial,
        "settings put global private_dns_mode opportunistic",
    );
    let _ = run_shell(app, serial, "cmd netpolicy set restrict-background false");
    let _ = run_shell(app, serial, "settings put global wifi_sleep_policy 0");
    Ok(get_network_status(app, serial))
}

fn clean_setting(raw: &str, fallback: &str) -> String {
    let t = raw.trim();
    if t.is_empty() || t == "null" {
        fallback.to_string()
    } else {
        t.to_string()
    }
}
