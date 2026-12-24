use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::net::Ipv4Addr;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum SafetyLevel {
    Green,
    Yellow,
    Orange,
    Red,
}

/// Paquetes críticos de Android que JAMÁS deben desinstalarse ni deshabilitarse.
/// Esta protección se ejecuta directamente en el backend de Rust.
pub const CRITICAL_RED_PACKAGES: &[&str] = &[
    "android",
    "com.android.systemui",
    "com.android.settings",
    "com.android.phone",
    "com.android.server.telecom",
    "com.android.providers.telephony",
    "com.android.providers.settings",
    "com.android.providers.contacts",
    "com.android.providers.media",
    "com.android.providers.media.module",
    "com.android.providers.downloads",
    "com.android.keychain",
    "com.android.shell",
    "com.android.packageinstaller",
    "com.google.android.packageinstaller",
    "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
    "com.android.externalstorage",
    "com.android.documentsui",
    "com.google.android.documentsui",
    "com.android.bluetooth",
    "com.android.nfc",
    "com.android.wifi.resources",
    "com.google.android.gms",
    "com.google.android.gsf",
    "com.android.vending",
    "com.google.android.webview",
    "com.android.webview",
    "com.android.inputmethod.latin",
    "com.google.android.inputmethod.latin",
    "com.android.launcher3",
    "com.miui.home",
    "com.mi.android.globallauncher",
    "com.sec.android.app.launcher",
    "com.motorola.launcher3",
    "com.oppo.launcher",
    "com.miui.securitycenter",
    "com.miui.core",
    "com.miui.rom",
    "com.xiaomi.finddevice",
    "com.samsung.android.lool",
    "com.samsung.android.incallui",
    "com.samsung.android.dialer",
    "com.samsung.android.messaging",
    "com.android.incallui",
    "com.android.dialer",
    "com.android.mms",
    "com.android.contacts",
    "com.android.deskclock",
    "com.google.android.deskclock",
];

pub const CRITICAL_RED_PREFIXES: &[&str] = &[
    "com.android.internal.",
    "com.android.networkstack",
    "com.google.android.networkstack",
    "com.android.wifi",
    "com.google.android.modulemetadata",
    "com.android.se",
    "com.qualcomm.",
    "com.qti.",
    "com.mediatek.",
];

pub fn is_valid_package_name(pkg: &str) -> bool {
    !pkg.is_empty()
        && pkg.len() <= 180
        && pkg.contains('.')
        && !pkg.starts_with('.')
        && !pkg.ends_with('.')
        && !pkg.contains("..")
        && pkg
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-')
}

pub fn is_valid_backup_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
}

pub fn is_valid_serial(serial: &str) -> bool {
    !serial.is_empty()
        && serial.len() <= 128
        && !serial.starts_with('-')
        && serial
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == ':' || c == '_' || c == '-')
}

pub fn is_valid_host(host: &str) -> bool {
    !host.is_empty()
        && host.len() <= 253
        && !host.starts_with('-')
        && !host.starts_with('.')
        && !host.ends_with('.')
        && !host.contains("..")
        && host
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-')
}

pub fn is_valid_endpoint(addr: &str) -> bool {
    let Some((host, port_str)) = addr.rsplit_once(':') else {
        return false;
    };
    if host.is_empty() || port_str.is_empty() || !port_str.chars().all(|c| c.is_ascii_digit()) {
        return false;
    }
    let Ok(port) = port_str.parse::<u16>() else {
        return false;
    };
    if port == 0 {
        return false;
    }
    host.parse::<Ipv4Addr>().is_ok() || is_valid_host(host)
}

pub fn is_hard_protected(pkg: &str, dynamic_protected: &HashSet<String>) -> Option<&'static str> {
    if CRITICAL_RED_PACKAGES.contains(&pkg) {
        return Some("Componente vital de Android (bloqueado para evitar fallos del teléfono).");
    }
    for prefix in CRITICAL_RED_PREFIXES {
        if pkg.starts_with(prefix) {
            return Some("Controlador o servicio base de hardware/red (protegido).");
        }
    }
    if dynamic_protected.contains(pkg) {
        return Some("Teclado o pantalla de inicio activa en tu dispositivo (protegido).");
    }
    None
}

pub fn assert_safe_to_modify(pkg: &str, dynamic_protected: &HashSet<String>) -> Result<(), String> {
    if !is_valid_package_name(pkg) && pkg != "android" {
        return Err(format!("Nombre de paquete inválido: {}", pkg));
    }
    if pkg == "android" {
        return Err("BLOQUEADO (🔴): El núcleo 'android' no se puede modificar.".into());
    }
    if let Some(reason) = is_hard_protected(pkg, dynamic_protected) {
        return Err(format!("BLOQUEADO (🔴) [{}]: {}", pkg, reason));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_package_names() {
        assert!(is_valid_package_name("com.miui.msa.global"));
        assert!(is_valid_package_name("com.dts.freefireth"));
        assert!(is_valid_package_name("com.example.app_1-beta"));
        assert!(!is_valid_package_name(""));
        assert!(!is_valid_package_name("no_dot"));
        assert!(!is_valid_package_name(".leading.dot"));
        assert!(!is_valid_package_name("trailing.dot."));
        assert!(!is_valid_package_name("com.bad..pkg"));
        assert!(!is_valid_package_name("com.evil;rm -rf /"));
    }

    #[test]
    fn validates_backup_ids() {
        assert!(is_valid_backup_id("bkp_20261224_103000_123"));
        assert!(!is_valid_backup_id(""));
        assert!(!is_valid_backup_id("../secret"));
        assert!(!is_valid_backup_id("a/b"));
        assert!(!is_valid_backup_id("bkp.json"));
    }

    #[test]
    fn validates_serials_and_endpoints() {
        assert!(is_valid_serial("R58N12345AB"));
        assert!(is_valid_serial("192.168.1.50:41234"));
        assert!(is_valid_serial("adb-R58N12345AB-AbCd._adb-tls-connect._tcp"));
        assert!(!is_valid_serial("-s"));
        assert!(!is_valid_serial("abc;whoami"));

        assert!(is_valid_endpoint("192.168.1.50:37123"));
        assert!(is_valid_endpoint("10.0.0.5:5555"));
        assert!(!is_valid_endpoint(":::"));
        assert!(!is_valid_endpoint("192.168.1.50:0"));
        assert!(!is_valid_endpoint("192.168.1.50:99999"));
        assert!(!is_valid_endpoint("abc:def"));
        assert!(!is_valid_endpoint(":41234"));
    }

    #[test]
    fn blocks_critical_and_dynamic_packages() {
        let mut dyn_set = HashSet::new();
        dyn_set.insert("com.custom.keyboard".to_string());
        assert!(assert_safe_to_modify("android", &dyn_set).is_err());
        assert!(assert_safe_to_modify("com.android.systemui", &dyn_set).is_err());
        assert!(assert_safe_to_modify("com.qualcomm.qti.test", &dyn_set).is_err());
        assert!(assert_safe_to_modify("com.custom.keyboard", &dyn_set).is_err());
        assert!(assert_safe_to_modify("com.miui.msa.global", &dyn_set).is_ok());
    }
}
