use serde::{Deserialize, Serialize};
use std::collections::HashSet;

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
        && pkg
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-')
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
