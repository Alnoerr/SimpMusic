package org.simpmusic.desktopsentry

import com.maxrave.domain.data.player.PlayerError
import com.maxrave.domain.utils.Telemetry
import com.maxrave.domain.utils.TelemetrySink
import io.sentry.ScopeType
import io.sentry.Sentry
import io.sentry.SentryLevel
import io.sentry.metrics.SentryMetricsParameters
import io.sentry.protocol.OperatingSystem
import io.sentry.protocol.User
import java.io.File
import java.security.MessageDigest
import java.util.UUID

private const val SENTRY_APP_OPEN = "app.open"

object DesktopSentry {
    fun initialize(
        dsn: String,
        versionName: String,
        isDevBuild: Boolean,
    ) {
        if (dsn.isBlank()) return

        val installationId = machineId()
        Sentry.init { options ->
            options.dsn = dsn
            options.release = "simpmusic-desktop@$versionName"
            options.environment = if (isDevBuild) "development" else "production"
            options.setDiagnosticLevel(SentryLevel.ERROR)
            options.distinctId = installationId
            options.isSendDefaultPii = true
            options.setTracesSampler { context -> if (context.transactionContext.name == SENTRY_APP_OPEN) 1.0 else 0.0 }
            options.metrics.setBeforeSend { metric, _ ->
                metric.attributes?.remove("server.address")
                metric
            }
        }
        val os = desktopOs()
        Sentry.configureScope(ScopeType.GLOBAL) { it.contexts.setOperatingSystem(os) }
        if (installationId != null) Sentry.setUser(User().apply { id = installationId })
        Sentry.startSession()
        Sentry.startTransaction(SENTRY_APP_OPEN, SENTRY_APP_OPEN).finish()
        Telemetry.devicePersona =
            buildMap {
                os.name?.let { put("os.name", it) }
                os.version?.let { put("os.version", it) }
            }
        Telemetry.sink = SentryTelemetrySink
    }

    fun captureException(throwable: Throwable) {
        Sentry.captureException(throwable)
    }

    fun captureMessage(message: String) {
        Sentry.withScope { Sentry.captureMessage(message) }
    }

    fun capturePlayerError(error: PlayerError) {
        val cause = error.cause
        Sentry.withScope { scope ->
            Telemetry.playerErrorTags(error).forEach { (key, value) -> scope.setTag(key, value) }
            if (cause != null) {
                Sentry.captureException(cause)
            } else {
                Sentry.captureMessage("Player Error: ${error.message}, code: ${error.errorCode}, code name: ${error.errorCodeName}")
            }
        }
    }

    fun endSession() {
        Sentry.endSession()
    }
}

private fun machineId(): String? {
    val os = System.getProperty("os.name").orEmpty()
    val raw =
        runCatching {
            when {
                os.startsWith("Windows") -> {
                    runCommand("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid", "/reg:64")
                        .substringAfter("REG_SZ", "")
                        .trim()
                }

                os.startsWith("Mac") -> {
                    Regex("\"IOPlatformUUID\" = \"([^\"]+)\"")
                        .find(runCommand("ioreg", "-rd1", "-c", "IOPlatformExpertDevice"))
                        ?.groupValues
                        ?.get(1)
                }

                else -> {
                    listOf("/etc/machine-id", "/var/lib/dbus/machine-id")
                        .firstNotNullOfOrNull { path -> File(path).takeIf { it.canRead() }?.readText()?.trim() }
                }
            }
        }.getOrNull()
    if (raw.isNullOrBlank()) return storedInstallationId()
    return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
}

private fun storedInstallationId(): String? =
    runCatching {
        val file = File(System.getProperty("user.home"), ".simpmusic/installation_id")
        file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString().also {
                file.parentFile?.mkdirs()
                file.writeText(it)
            }
    }.getOrNull()

private object SentryTelemetrySink : TelemetrySink {
    override fun count(
        name: String,
        attributes: Map<String, String>,
    ) = Sentry.metrics().count(name, 1.0, null, SentryMetricsParameters.create(attributes))

    override fun add(
        name: String,
        value: Double,
        attributes: Map<String, String>,
    ) = Sentry.metrics().distribution(name, value, null, SentryMetricsParameters.create(attributes))

    override fun flush() = Sentry.flush(2_000)
}

private fun desktopOs(): OperatingSystem {
    val osName = System.getProperty("os.name").orEmpty()
    val osVersion = System.getProperty("os.version")
    return runCatching {
        OperatingSystem().apply {
            when {
                osName.startsWith("Windows") -> {
                    val reg = runCommand("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion", "/reg:64")

                    fun value(key: String) = Regex("^\\s+$key\\s+REG_\\w+\\s+(\\S+)", RegexOption.MULTILINE).find(reg)?.groupValues?.get(1)
                    val ubr = value("UBR")?.removePrefix("0x")?.toIntOrNull(16)
                    name = "Windows"
                    version = listOfNotNull(osName.removePrefix("Windows "), value("DisplayVersion") ?: value("ReleaseId")).joinToString(" ")
                    build = value("CurrentBuild")?.let { if (ubr != null) "$it.$ubr" else it }
                }

                osName.startsWith("Mac") -> {
                    val plist = File("/System/Library/CoreServices/.SystemVersionPlatform.plist").readText()

                    fun value(key: String) = Regex("<key>$key</key>\\s*<string>([^<]+)</string>").find(plist)?.groupValues?.get(1)
                    name = "macOS"
                    version = value("ProductVersion")
                    build = value("ProductBuildVersion")
                }

                else -> {
                    val release =
                        listOf("/etc/os-release", "/usr/lib/os-release")
                            .firstNotNullOfOrNull { path -> File(path).takeIf { it.canRead() }?.readLines() }
                            .orEmpty()
                            .associate { it.substringBefore('=') to it.substringAfter('=').trim('"', '\'') }
                    name = release["NAME"] ?: osName
                    version = release["VERSION_ID"]
                    kernelVersion = osVersion
                }
            }
        }
    }.getOrElse {
        OperatingSystem().apply {
            name = osName
            version = osVersion
        }
    }
}

private fun runCommand(vararg command: String): String =
    ProcessBuilder(*command)
        .start()
        .inputStream
        .bufferedReader()
        .use { it.readText() }
