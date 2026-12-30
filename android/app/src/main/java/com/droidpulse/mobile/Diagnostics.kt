package com.droidpulse.mobile

import android.os.Build

enum class DiagnosticAction {
    NONE,
    OPEN_DEV_SETTINGS,
    OPEN_BATTERY_SETTINGS,
    OPEN_APP_DETAILS,
    OPEN_SHIZUKU,
    DOWNLOAD_SHIZUKU,
    REQUEST_PERMISSION,
    SHARE_REPORT,
    RECHECK,
}

enum class OemFamily(val guideId: String, val displayName: String) {
    TRANSSION("transsion", "Tecno / Infinix / Itel (HiOS / XOS)"),
    XIAOMI("xiaomi", "Xiaomi / Redmi / POCO (MIUI / HyperOS)"),
    SAMSUNG("samsung", "Samsung Galaxy (One UI)"),
    MOTOROLA("motorola", "Motorola (MyUX / Android Puro)"),
    COLOROS("coloros", "Realme / Oppo / OnePlus (ColorOS)"),
    VIVO("vivo", "Vivo (FuntouchOS / OriginOS)"),
    GENERIC("generic", "Otro Android"),
}

data class DiagnosticIssue(
    val title: String,
    val message: String,
    val actionLabel: String? = null,
    val action: DiagnosticAction = DiagnosticAction.NONE,
    val detailCode: String? = null,
)

/**
 * Translates raw Android/OEM/Shizuku errors, battery throttling, and crashes into
 * clear Spanish guidance tailored for Xiaomi, Tecno (HiOS), Infinix (XOS), Itel,
 * Realme/Oppo, Vivo, Samsung and Motorola.
 */
object Diagnostics {

    fun detectOem(
        brand: String = Build.BRAND.orEmpty(),
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        display: String = Build.DISPLAY.orEmpty(),
    ): OemFamily {
        val combined = "$brand $manufacturer $display".lowercase()
        return when {
            combined.contains("tecno") ||
                combined.contains("infinix") ||
                combined.contains("itel") ||
                combined.contains("transsion") ||
                combined.contains("hios") ||
                combined.contains("xos") -> OemFamily.TRANSSION
            combined.contains("xiaomi") ||
                combined.contains("redmi") ||
                combined.contains("poco") ||
                combined.contains("miui") ||
                combined.contains("hyperos") -> OemFamily.XIAOMI
            combined.contains("samsung") -> OemFamily.SAMSUNG
            combined.contains("motorola") || combined.contains("moto") -> OemFamily.MOTOROLA
            combined.contains("realme") ||
                combined.contains("oppo") ||
                combined.contains("oneplus") ||
                combined.contains("coloros") -> OemFamily.COLOROS
            combined.contains("vivo") || combined.contains("iqoo") -> OemFamily.VIVO
            else -> OemFamily.GENERIC
        }
    }

    fun isXiaomi(oem: OemFamily = detectOem()): Boolean = oem == OemFamily.XIAOMI

    fun isAggressiveBatteryOem(oem: OemFamily = detectOem()): Boolean {
        return oem == OemFamily.TRANSSION ||
            oem == OemFamily.XIAOMI ||
            oem == OemFamily.COLOROS ||
            oem == OemFamily.VIVO
    }

    fun forShizukuStatus(status: ShizukuStatus): DiagnosticIssue {
        return when (status) {
            ShizukuStatus.NOT_INSTALLED -> DiagnosticIssue(
                title = "Falta instalar Shizuku",
                message = "No es un error de DroidPulse. Para optimizar sin Root y sin PC, Android exige usar Shizuku (gratis, pesa ~2 MB en Play Store).\n\n1. Instálalo.\n2. Actívalo con Depuración inalámbrica.\n3. Vuelve aquí.",
                actionLabel = "Descargar Shizuku",
                action = DiagnosticAction.DOWNLOAD_SHIZUKU,
            )
            ShizukuStatus.NOT_RUNNING -> DiagnosticIssue(
                title = "Falta iniciar Shizuku",
                message = "Shizuku ya está instalado, pero ahora está apagado (suele apagarse al reiniciar el celular o cuando el ahorro de batería lo cierra).\n\nÁbrelo, pulsa 'Iniciar' vía Depuración inalámbrica y vuelve aquí.",
                actionLabel = "Abrir Shizuku",
                action = DiagnosticAction.OPEN_SHIZUKU,
            )
            ShizukuStatus.PERMISSION_REQUIRED -> DiagnosticIssue(
                title = "Falta autorizar DroidPulse",
                message = "Shizuku está encendido, pero todavía no diste permiso a DroidPulse para usarlo.\n\nPulsa 'Autorizar ahora' y acepta el aviso.",
                actionLabel = "Autorizar ahora",
                action = DiagnosticAction.REQUEST_PERMISSION,
            )
            ShizukuStatus.READY -> DiagnosticIssue(
                title = "Todo listo",
                message = "Shizuku está conectado y listo.",
            )
        }
    }

    fun forBindFailed(oem: OemFamily, lastBindError: String? = null): DiagnosticIssue {
        val codeSuffix = if (!lastBindError.isNullOrBlank()) "\n\nDetalle técnico: $lastBindError" else ""
        return when (oem) {
            OemFamily.TRANSSION -> DiagnosticIssue(
                title = "HiOS / XOS bloqueó el servicio de Shizuku",
                message = "No es un error de DroidPulse. En Tecno / Infinix / Itel, Power Marathon y Phone Master cierran procesos en segundo plano.\n\n1. Ajustes → Batería / Power Marathon → Shizuku y DroidPulse → Sin restricciones (permitir inicio automático).\n2. En Phone Master → Gestión de apps → permite segundo plano.\n3. Opciones de desarrollador → activa 'Desactivar monitoreo de permisos' (si aparece).\n4. Abre Shizuku, verifica que diga 'En ejecución' y vuelve a intentar.$codeSuffix",
                actionLabel = "Ajustes de batería",
                action = DiagnosticAction.OPEN_BATTERY_SETTINGS,
                detailCode = lastBindError,
            )
            OemFamily.XIAOMI -> DiagnosticIssue(
                title = "MIUI / HyperOS bloqueó el servicio de Shizuku",
                message = "No es un error de DroidPulse. Xiaomi cerró o restringió el servicio auxiliar de Shizuku.\n\n1. Ajustes → Batería → Shizuku y DroidPulse → Sin restricciones.\n2. Opciones de desarrollador → activa 'Depuración USB (Ajustes de seguridad)'.\n3. Abre Shizuku, verifica que siga iniciado y vuelve aquí.$codeSuffix",
                actionLabel = "Abrir Shizuku",
                action = DiagnosticAction.OPEN_SHIZUKU,
                detailCode = lastBindError,
            )
            else -> DiagnosticIssue(
                title = "El sistema bloqueó el servicio de Shizuku",
                message = "No es un fallo de DroidPulse. El gestor de batería o permisos de tu teléfono bloqueó el proceso auxiliar.\n\n1. Pon Shizuku y DroidPulse en Batería → Sin restricciones.\n2. Activa Opciones de desarrollador → 'Desactivar monitoreo de permisos' (si aparece).\n3. Abre Shizuku y vuelve a intentar.$codeSuffix",
                actionLabel = "Ajustes de batería",
                action = DiagnosticAction.OPEN_BATTERY_SETTINGS,
                detailCode = lastBindError,
            )
        }
    }

    fun forBindFailed(isXiaomi: Boolean): DiagnosticIssue {
        return forBindFailed(if (isXiaomi) OemFamily.XIAOMI else detectOem(), null)
    }

    fun forBatteryRestriction(oem: OemFamily): DiagnosticIssue {
        val brandNote = when (oem) {
            OemFamily.TRANSSION -> "En Tecno / Infinix / Itel, el ahorro de batería (Power Marathon / Phone Master) puede cerrar DroidPulse o cortar la conexión con Shizuku al cargar."
            OemFamily.XIAOMI -> "En Xiaomi / Redmi / POCO, el optimizador de MIUI/HyperOS suele cerrar Shizuku y DroidPulse en segundo plano."
            else -> "Tu sistema tiene activo el ahorro de batería sobre DroidPulse, lo que puede cortar Shizuku o causar errores de conexión."
        }
        return DiagnosticIssue(
            title = "Ahorro de batería activo en DroidPulse",
            message = "$brandNote\n\nCambia la batería de DroidPulse (y de Shizuku) a 'Sin restricciones' para evitar cierres y timeouts.",
            actionLabel = "Abrir ajustes batería",
            action = DiagnosticAction.OPEN_BATTERY_SETTINGS,
        )
    }

    fun classifyCrashReason(raw: String, oem: OemFamily = detectOem()): Pair<String, String> {
        val low = raw.lowercase()
        return when {
            low.contains("outofmemory") ->
                "Memoria RAM insuficiente al iniciar" to
                    "El sistema no tuvo memoria libre suficiente para abrir la interfaz. Cierra apps pesadas en segundo plano y vuelve a intentar."
            low.contains("securityexception") || low.contains("permission denial") ->
                "Permiso bloqueado por ${oem.displayName}" to
                    "Tu fabricante bloqueó una operación del sistema. Revisa Opciones de desarrollador y el ahorro de batería."
            low.contains("deadobject") || low.contains("binder") || low.contains("shizuku") ->
                "El sistema cortó la conexión con Shizuku" to
                    "Es común en Tecno/Infinix (HiOS/XOS) y Xiaomi cuando el ahorro de batería cierra procesos en segundo plano."
            low.contains("resources\$notfound") || low.contains("inflateexception") || low.contains("theme") ->
                "Incompatibilidad visual con el tema del sistema" to
                    "La capa de tu fabricante (${oem.displayName}) modificó un estilo de Android. Envíanos este reporte para añadir compatibilidad exacta."
            low.contains("timeout") || low.contains("anr") ->
                "El teléfono tardó demasiado en responder" to
                    "El sistema estuvo muy ocupado o restringiendo procesos en segundo plano. Prueba 'Abrir en modo seguro'."
            else ->
                "Error inesperado al ejecutar DroidPulse" to
                    "Se guardó automáticamente la causa y los datos de tu equipo. Pulsa 'Enviar error' para ayudarnos a corregirlo rápido."
        }
    }

    fun classifyShellError(raw: String, isXiaomi: Boolean): DiagnosticIssue? {
        val oem = if (isXiaomi) OemFamily.XIAOMI else detectOem()
        return classifyShellErrorForOem(raw, oem)
    }

    fun classifyShellErrorForOem(raw: String, oem: OemFamily): DiagnosticIssue? {
        val low = raw.lowercase()
        if (low.isBlank()) return null

        if (low.contains("shell_timeout") || low.contains("tiempo de espera agotado") || low.contains("timeout")) {
            return DiagnosticIssue(
                title = "El teléfono tardó demasiado en responder",
                message = "No es un fallo grave de DroidPulse. En equipos con mucha carga o ahorro de batería agresivo (${oem.displayName}), Android puede pausar comandos en segundo plano.\n\n1. Pon DroidPulse y Shizuku en Batería → Sin restricciones.\n2. Cierra juegos u otras apps pesadas.\n3. Vuelve a intentarlo.",
                actionLabel = "Ajustes de batería",
                action = DiagnosticAction.OPEN_BATTERY_SETTINGS,
                detailCode = raw.take(300),
            )
        }

        if (low.contains("shell_oom")) {
            return DiagnosticIssue(
                title = "Poca RAM disponible para leer datos",
                message = "El equipo no tuvo memoria suficiente para procesar una salida grande. Cierra apps abiertas e inténtalo de nuevo.",
                actionLabel = "Reintentar",
                action = DiagnosticAction.RECHECK,
            )
        }

        if (low.contains("shizuku no está conectado") ||
            low.contains("servicio shizuku desconectado") ||
            low.contains("fue bloqueado por el sistema") ||
            (low.contains("binder") && low.contains("dead")) ||
            low.contains("nullbinding")
        ) {
            return DiagnosticIssue(
                title = "Se desconectó o bloqueó Shizuku",
                message = "El sistema cerró Shizuku en segundo plano (muy frecuente en Tecno/Infinix HiOS/XOS, Xiaomi y Realme por ahorro de batería).\n\nNo es fallo de DroidPulse: pon Shizuku y DroidPulse sin restricciones de batería, abre Shizuku y vuelve a intentarlo.",
                actionLabel = "Abrir Shizuku",
                action = DiagnosticAction.OPEN_SHIZUKU,
                detailCode = raw.take(300),
            )
        }

        if (low.contains("securityexception") ||
            low.contains("permission denial") ||
            (low.contains("requires") && low.contains("permission")) ||
            low.contains("not allowed") ||
            low.contains("write_secure_settings")
        ) {
            return when (oem) {
                OemFamily.XIAOMI -> DiagnosticIssue(
                    title = "Falta activar Ajustes de seguridad (Xiaomi)",
                    message = "No es un error de la app. En Xiaomi / Redmi / POCO debes activar el segundo interruptor:\n\nAjustes adicionales → Opciones de desarrollador → 'Depuración USB (Ajustes de seguridad)'.\n\n(Xiaomi pide tener sesión Mi iniciada y datos/SIM activos.)",
                    actionLabel = "Abrir Opciones dev",
                    action = DiagnosticAction.OPEN_DEV_SETTINGS,
                    detailCode = raw.take(300),
                )
                OemFamily.TRANSSION -> DiagnosticIssue(
                    title = "Tecno / Infinix bloqueó este permiso",
                    message = "No es un fallo de DroidPulse. En HiOS / XOS debes revisar:\n\n1. Opciones de desarrollador → 'Desactivar monitoreo de permisos' (si aparece).\n2. Ajustes → Batería / Power Marathon → Shizuku y DroidPulse sin restricciones.\n3. Phone Master → permite inicio automático.",
                    actionLabel = "Abrir Opciones dev",
                    action = DiagnosticAction.OPEN_DEV_SETTINGS,
                    detailCode = raw.take(300),
                )
                else -> DiagnosticIssue(
                    title = "Tu celular bloqueó este cambio",
                    message = "No es un fallo de DroidPulse. En marcas como Tecno Spark, Infinix, Realme, Oppo o Vivo, el sistema pide activar:\n\nOpciones de desarrollador → 'Desactivar monitoreo de permisos' (o desbloquear permisos USB/ADB).",
                    actionLabel = "Abrir Opciones dev",
                    action = DiagnosticAction.OPEN_DEV_SETTINGS,
                    detailCode = raw.take(300),
                )
            }
        }

        if (low.contains("unknown host") ||
            low.contains("network is unreachable") ||
            low.contains("100% pérdida") ||
            low.contains("100.0% pérdida") ||
            low.contains("sin respuesta de")
        ) {
            return DiagnosticIssue(
                title = "Sin respuesta de internet",
                message = "El teléfono no pudo contactar el servidor de prueba.\n\nRevisa que tengas Wi-Fi o datos móviles activos e inténtalo de nuevo.",
            )
        }

        if (low.contains("doesn't exist") || low.contains("unknown package")) {
            return DiagnosticIssue(
                title = "Paquete no encontrado",
                message = "La app seleccionada ya no está instalada o no se encuentra en tu dispositivo.",
            )
        }

        return null
    }
}
