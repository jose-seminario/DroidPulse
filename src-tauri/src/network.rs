use crate::adb::{run_adb_device_with_status, run_shell_args};
use crate::safety::{is_valid_host, is_valid_package_name};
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
    pub warnings: Vec<String>,
    pub message: String,
}

pub fn get_network_status(app: &AppHandle, serial: &str) -> NetworkStatus {
    let private_dns_mode = run_shell_args(
        app,
        serial,
        &["settings", "get", "global", "private_dns_mode"],
    )
    .unwrap_or_else(|_| "opportunistic".into());
    let private_dns_host = run_shell_args(
        app,
        serial,
        &["settings", "get", "global", "private_dns_specifier"],
    )
    .unwrap_or_default();
    let restrict_raw = run_shell_args(
        app,
        serial,
        &["cmd", "netpolicy", "get", "restrict-background"],
    )
    .unwrap_or_default();
    let wifi_sleep_policy = run_shell_args(
        app,
        serial,
        &["settings", "get", "global", "wifi_sleep_policy"],
    )
    .unwrap_or_else(|_| "0".into());

    NetworkStatus {
        private_dns_mode: clean_setting(&private_dns_mode, "opportunistic"),
        private_dns_host: clean_setting(&private_dns_host, ""),
        restrict_background: restrict_raw.to_lowercase().contains("enabled"),
        wifi_sleep_policy: clean_setting(&wifi_sleep_policy, "0"),
    }
}

pub fn parse_ping_output(host: &str, out: &str) -> Result<PingReport, String> {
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
            "No hubo respuesta de {} ({}% pérdida de paquetes). Verifica el Wi-Fi o datos del teléfono.",
            host, packet_loss_pct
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

pub fn measure_ping(app: &AppHandle, serial: &str, target_host: &str) -> Result<PingReport, String> {
    let host = target_host.trim();
    if !is_valid_host(host) {
        return Err("Host inválido para prueba de ping.".into());
    }

    // Use allow-exit status so partial or 100% packet loss output is still parsed honestly.
    let (stdout, stderr, _ok) =
        run_adb_device_with_status(app, serial, &["shell", "ping", "-c", "6", "-W", "2", host])?;

    if stdout.is_empty() {
        return Err(if !stderr.is_empty() {
            stderr
        } else {
            format!("Sin salida de ping para {}.", host)
        });
    }

    parse_ping_output(host, &stdout)
}

fn resolve_package_uid(app: &AppHandle, serial: &str, pkg: &str) -> Option<String> {
    if let Ok(uid_out) = run_shell_args(app, serial, &["pm", "list", "packages", "-U", pkg]) {
        let prefix = format!("package:{} ", pkg);
        for line in uid_out.lines() {
            if line.trim().starts_with(&prefix) {
                for token in line.split_whitespace() {
                    if let Some(uid) = token.strip_prefix("uid:") {
                        if !uid.is_empty() && uid.chars().all(|c| c.is_ascii_digit()) {
                            return Some(uid.to_string());
                        }
                    }
                }
            }
        }
    }

    if let Ok(dump_uid) = run_shell_args(app, serial, &["dumpsys", "package", pkg]) {
        for token in dump_uid.split_whitespace() {
            if let Some(uid) = token.strip_prefix("userId=").or_else(|| token.strip_prefix("appId=")) {
                let clean = uid.trim_end_matches(|c: char| !c.is_ascii_digit());
                if !clean.is_empty() && clean.chars().all(|c| c.is_ascii_digit()) {
                    return Some(clean.to_string());
                }
            }
        }
    }

    None
}

pub fn apply_network_boost(
    app: &AppHandle,
    serial: &str,
    dns_preset: &str,
    game_package: Option<String>,
    restrict_background: bool,
    keep_wifi_awake: bool,
) -> Result<NetworkBoostResult, String> {
    let mut warnings = Vec::new();
    let mut succeeded = 0usize;

    match dns_preset {
        "cloudflare" | "adguard" | "google" => {
            let host = match dns_preset {
                "cloudflare" => "1dot1dot1dot1.cloudflare-dns.com",
                "adguard" => "dns.adguard-dns.com",
                _ => "dns.google",
            };
            match run_shell_args(
                app,
                serial,
                &["settings", "put", "global", "private_dns_mode", "hostname"],
            ) {
                Ok(_) => succeeded += 1,
                Err(e) => warnings.push(format!("No se pudo activar DNS privado: {}", e)),
            }
            match run_shell_args(
                app,
                serial,
                &["settings", "put", "global", "private_dns_specifier", host],
            ) {
                Ok(_) => succeeded += 1,
                Err(e) => warnings.push(format!("No se pudo fijar el servidor DNS: {}", e)),
            }
        }
        _ => {
            match run_shell_args(
                app,
                serial,
                &[
                    "settings",
                    "put",
                    "global",
                    "private_dns_mode",
                    "opportunistic",
                ],
            ) {
                Ok(_) => succeeded += 1,
                Err(e) => warnings.push(format!("No se pudo restaurar DNS automático: {}", e)),
            }
            let _ = run_shell_args(
                app,
                serial,
                &["settings", "delete", "global", "private_dns_specifier"],
            );
        }
    }

    let sleep_val = if keep_wifi_awake { "2" } else { "0" };
    match run_shell_args(
        app,
        serial,
        &["settings", "put", "global", "wifi_sleep_policy", sleep_val],
    ) {
        Ok(_) => succeeded += 1,
        Err(e) => warnings.push(format!("No se pudo ajustar wifi_sleep_policy: {}", e)),
    }

    let mut whitelisted_game = None;
    if restrict_background {
        match run_shell_args(
            app,
            serial,
            &["cmd", "netpolicy", "set", "restrict-background", "true"],
        ) {
            Ok(_) => succeeded += 1,
            Err(e) => warnings.push(format!("No se pudo activar restrict-background: {}", e)),
        }
        if let Some(pkg) = game_package
            .as_ref()
            .filter(|p| is_valid_package_name(p))
        {
            if let Some(uid) = resolve_package_uid(app, serial, pkg) {
                match run_shell_args(
                    app,
                    serial,
                    &[
                        "cmd",
                        "netpolicy",
                        "add",
                        "restrict-background-whitelist",
                        &uid,
                    ],
                ) {
                    Ok(_) => {
                        succeeded += 1;
                        whitelisted_game = Some(pkg.clone());
                    }
                    Err(e) => warnings.push(format!("No se pudo añadir {} a whitelist: {}", pkg, e)),
                }
            } else {
                warnings.push(format!("No se encontró el UID de {} para whitelist.", pkg));
            }
        }
    } else {
        match run_shell_args(
            app,
            serial,
            &["cmd", "netpolicy", "set", "restrict-background", "false"],
        ) {
            Ok(_) => succeeded += 1,
            Err(e) => warnings.push(format!("No se pudo desactivar restrict-background: {}", e)),
        }
    }

    if succeeded == 0 && !warnings.is_empty() {
        return Err(warnings.join(" | "));
    }

    let status = get_network_status(app, serial);
    let message = if warnings.is_empty() {
        "Perfil de red gamer aplicado correctamente.".into()
    } else {
        format!(
            "Perfil aplicado con avisos ({} cambio(s) fallaron).",
            warnings.len()
        )
    };

    Ok(NetworkBoostResult {
        status,
        whitelisted_game,
        warnings,
        message,
    })
}

pub fn reset_network_settings(app: &AppHandle, serial: &str) -> Result<NetworkStatus, String> {
    let mut errors = Vec::new();
    if let Err(e) = run_shell_args(
        app,
        serial,
        &[
            "settings",
            "put",
            "global",
            "private_dns_mode",
            "opportunistic",
        ],
    ) {
        errors.push(format!("DNS mode: {}", e));
    }
    let _ = run_shell_args(
        app,
        serial,
        &["settings", "delete", "global", "private_dns_specifier"],
    );
    if let Err(e) = run_shell_args(
        app,
        serial,
        &["cmd", "netpolicy", "set", "restrict-background", "false"],
    ) {
        errors.push(format!("netpolicy: {}", e));
    }
    if let Err(e) = run_shell_args(
        app,
        serial,
        &["settings", "put", "global", "wifi_sleep_policy", "0"],
    ) {
        errors.push(format!("wifi_sleep_policy: {}", e));
    }

    if errors.len() >= 3 {
        return Err(format!("No se pudo restaurar la red: {}", errors.join(" | ")));
    }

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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_ping_samples_and_jitter() {
        let out = "PING 1.1.1.1 (1.1.1.1) 56(84) bytes of data.\n64 bytes from 1.1.1.1: icmp_seq=1 ttl=57 time=20.0 ms\n64 bytes from 1.1.1.1: icmp_seq=2 ttl=57 time=30.0 ms\n64 bytes from 1.1.1.1: icmp_seq=3 ttl=57 time=25.0 ms\n\n--- 1.1.1.1 ping statistics ---\n4 packets transmitted, 3 received, 25% packet loss, time 3003ms\n";
        let rep = parse_ping_output("1.1.1.1", out).unwrap();
        assert_eq!(rep.samples, vec![20.0, 30.0, 25.0]);
        assert_eq!(rep.min_ms, 20.0);
        assert_eq!(rep.max_ms, 30.0);
        assert_eq!(rep.avg_ms, 25.0);
        assert_eq!(rep.jitter_ms, 7.5);
        assert_eq!(rep.packet_loss_pct, 25.0);
    }

    #[test]
    fn reports_100_percent_packet_loss() {
        let out = "--- 1.1.1.1 ping statistics ---\n6 packets transmitted, 0 received, 100% packet loss, time 5000ms\n";
        let err = parse_ping_output("1.1.1.1", out).unwrap_err();
        assert!(err.contains("100%"));
    }
}
