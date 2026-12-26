package com.droidpulse.mobile

enum class DiagnosticAction {
    NONE,
    OPEN_DEV_SETTINGS,
    OPEN_SHIZUKU,
    DOWNLOAD_SHIZUKU,
    REQUEST_PERMISSION,
    RECHECK,
}

data class DiagnosticIssue(
    val title: String,
    val message: String,
    val actionLabel: String? = null,
    val action: DiagnosticAction = DiagnosticAction.NONE,
)

/**
 * Translates raw Android/OEM/Shizuku errors and missing prerequisites into
 * clear Spanish popups telling the user WHAT is missing (never blaming the app
 * or crashing silently).
 */
object Diagnostics {

    fun forShizukuStatus(status: ShizukuStatus): DiagnosticIssue {
        return when (status) {
            ShizukuStatus.NOT_INSTALLED -> DiagnosticIssue(
                title = "Falta instalar Shizuku",
                message = "No es un error de DroidPulse. Para optimizar sin Root y sin PC, Android exige usar Shizuku (gratis, pesa 1.7 MB en Play Store).\n\n1. Instálalo.\n2. Actívalo con Depuración inalámbrica.\n3. Vuelve aquí.",
                actionLabel = "Descargar Shizuku",
                action = DiagnosticAction.DOWNLOAD_SHIZUKU,
            )
            ShizukuStatus.NOT_RUNNING -> DiagnosticIssue(
                title = "Falta iniciar Shizuku",
                message = "Shizuku ya está instalado, pero ahora está apagado (suele apagarse si reiniciaste el celular o si el sistema lo cerró).\n\nÁbrelo, pulsa 'Iniciar' vía Depuración inalámbrica y vuelve aquí.",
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

    fun forBindFailed(isXiaomi: Boolean): DiagnosticIssue {
        return if (isXiaomi) {
            DiagnosticIssue(
                title = "El sistema bloqueó el servicio de Shizuku",
                message = "No es un error de DroidPulse. MIUI/HyperOS cerró o bloqueó el servicio auxiliar de Shizuku.\n\n1. Abre Ajustes → Batería → Shizuku y DroidPulse → Sin restricciones.\n2. Activa Opciones de desarrollador → 'Depuración USB (Ajustes de seguridad)'.\n3. Abre Shizuku, verifica que siga iniciado y vuelve aquí.",
                actionLabel = "Abrir Shizuku",
                action = DiagnosticAction.OPEN_SHIZUKU,
            )
        } else {
            DiagnosticIssue(
                title = "Tu teléfono bloqueó el servicio de Shizuku",
                message = "No es un fallo de DroidPulse. En Tecno (HiOS), Infinix, Realme o Vivo, el gestor de batería o permisos bloquea procesos en segundo plano.\n\n1. Activa Opciones de desarrollador → 'Desactivar monitoreo de permisos'.\n2. En Phone Master / Batería permite ejecución en segundo plano para Shizuku y DroidPulse.\n3. Abre Shizuku y vuelve a intentar.",
                actionLabel = "Abrir Opciones dev",
                action = DiagnosticAction.OPEN_DEV_SETTINGS,
            )
        }
    }

    fun classifyShellError(raw: String, isXiaomi: Boolean): DiagnosticIssue? {
        val low = raw.lowercase()
        if (low.isBlank()) return null

        if (low.contains("shizuku no está conectado") ||
            low.contains("servicio shizuku desconectado") ||
            low.contains("binder") && low.contains("dead")
        ) {
            return DiagnosticIssue(
                title = "Se desconectó Shizuku",
                message = "El celular cerró Shizuku en segundo plano (pasa mucho en Xiaomi, Tecno, Infinix y Realme).\n\nNo es fallo de DroidPulse: abre Shizuku, comprueba que siga iniciado y vuelve a intentarlo.",
                actionLabel = "Abrir Shizuku",
                action = DiagnosticAction.OPEN_SHIZUKU,
            )
        }

        if (low.contains("securityexception") ||
            low.contains("permission denial") ||
            low.contains("requires") && low.contains("permission") ||
            low.contains("not allowed") ||
            low.contains("write_secure_settings")
        ) {
            return if (isXiaomi) {
                DiagnosticIssue(
                    title = "Falta activar Ajustes de seguridad (Xiaomi)",
                    message = "No es un error de la app. En Xiaomi / Redmi / POCO debes activar el segundo interruptor:\n\nAjustes adicionales → Opciones de desarrollador → 'Depuración USB (Ajustes de seguridad)'.\n\n(Xiaomi pide tener sesión Mi iniciada y datos/SIM activos.)",
                    actionLabel = "Abrir Opciones dev",
                    action = DiagnosticAction.OPEN_DEV_SETTINGS,
                )
            } else {
                DiagnosticIssue(
                    title = "Tu celular bloqueó este cambio",
                    message = "No es un fallo de DroidPulse. En marcas como Tecno Spark, Infinix, Realme, Oppo o Vivo, el sistema pide activar:\n\nOpciones de desarrollador → 'Desactivar monitoreo de permisos' (o desbloquear permisos USB/ADB).",
                    actionLabel = "Abrir Opciones dev",
                    action = DiagnosticAction.OPEN_DEV_SETTINGS,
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
