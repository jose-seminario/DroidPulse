package com.droidpulse.mobile

/**
 * Same hard-protection blocklist enforced in the Rust backend of DroidPulse PC.
 */
object Safety {
    val CRITICAL_RED_PACKAGES: Set<String> = setOf(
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
        "com.transsion.hilauncher",
        "com.transsion.XOSLauncher",
        "com.transsion.itel.launcher",
        "com.transsion.phonemaster",
        "com.sh.smart.caller",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.bbk.launcher2",
        "com.vivo.permissionmanager",
        "com.iqoo.secure",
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
        "com.google.android.dialer",
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.android.contacts",
        "com.google.android.contacts",
        "com.android.deskclock",
        "com.google.android.deskclock",
        "moe.shizuku.privileged.api",
        "com.droidpulse.mobile",
    )

    val CRITICAL_RED_PREFIXES: List<String> = listOf(
        "com.android.internal.",
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.android.wifi",
        "com.google.android.modulemetadata",
        "com.android.se",
        "com.qualcomm.",
        "com.qti.",
        "com.mediatek.",
    )

    val KNOWN_STORES: Set<String> = setOf(
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.xiaomi.mipicks",
        "com.huawei.appmarket",
        "com.heytap.market",
        "com.oppo.market",
        "com.bbk.appstore",
        "com.vivo.appstore",
        "com.transsion.palmstore",
        "com.amazon.venezia",
    )

    fun isValidPackageName(pkg: String): Boolean {
        if (pkg.isEmpty() || pkg.length > 180 || !pkg.contains('.')) return false
        if (pkg.startsWith('.') || pkg.endsWith('.') || pkg.contains("..")) return false
        return pkg.all { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '_' || it == '-' }
    }

    fun isValidHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (host.startsWith('-') || host.startsWith('.') || host.endsWith('.') || host.contains("..")) return false
        return host.all { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' }
    }

    fun isHardProtected(pkg: String, dynamicProtected: Set<String>): String? {
        if (pkg in CRITICAL_RED_PACKAGES) {
            return "Componente vital de Android o servicio de control (protegido)."
        }
        if (CRITICAL_RED_PREFIXES.any { pkg.startsWith(it) }) {
            return "Controlador base de hardware/red (protegido)."
        }
        if (pkg in dynamicProtected) {
            return "Teclado o pantalla de inicio activa (protegido)."
        }
        return null
    }

    fun assertSafeToModify(pkg: String, dynamicProtected: Set<String>): String? {
        if (!isValidPackageName(pkg)) return "Nombre de paquete inválido: $pkg"
        val reason = isHardProtected(pkg, dynamicProtected) ?: return null
        return "BLOQUEADO [$pkg]: $reason"
    }
}
