package com.example.data.tailscale

import java.util.UUID

/**
 * Gerencia sessões multiusuário isoladas por `tailnetId`, mantendo compatibilidade
 * segura com dados legados (sem apagar configurações existentes).
 */
class TailnetSessionManager(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val epochByTailnet = mutableMapOf<String, Long>()
    private val serversById = mutableMapOf<String, TailnetServer>()
    private val devicesById = mutableMapOf<String, TailnetDevice>()
    private val sessionsById = mutableMapOf<String, TailnetSession>()

    fun registerServer(tailnetId: String, label: String, endpointUrl: String, online: Boolean = true): TailscaleResult<TailnetServer> {
        val validated = TailscaleAddressValidator.validate(endpointUrl)
        if (validated is TailscaleResult.Failure) return validated
        val endpoint = (validated as TailscaleResult.Success).value
        val scope = normalizeTailnet(tailnetId)
        val now = clockMs()
        val server = TailnetServer(
            serverId = "ts-srv-${UUID.randomUUID()}",
            tailnetId = scope,
            label = label.trim().ifEmpty { endpoint.host },
            endpointUrl = endpoint.normalizedUrl,
            online = online,
            lastSeenAtEpochMs = now
        )
        serversById[server.serverId] = server
        return TailscaleResult.Success(server)
    }

    /**
     * Caminho principal: conecta diretamente via MagicDNS/IP privado da tailnet,
     * SEM exigir código de pareamento quando a origem pertence à tailnet autorizada.
     */
    fun connectDirectOnTailnet(
        rawEndpointUrl: String,
        sourceIp: String,
        deviceLabel: String,
        targetServerId: String? = null
    ): TailscaleResult<TailnetSession> {
        val validated = TailscaleAddressValidator.validate(rawEndpointUrl)
        if (validated is TailscaleResult.Failure) return validated
        val endpoint = (validated as TailscaleResult.Success).value

        val policy = TailscaleAccessPolicy(authorizedTailnetId = endpoint.tailnetId)
        val decision = policy.evaluate(sourceIp = sourceIp, claimedTailnetId = endpoint.tailnetId)
        if (!decision.allowed) {
            return TailscaleResult.Failure(
                decision.error ?: TailscaleErrorClassifier.fromHttpStatus(403, "outside_tailnet")
            )
        }

        val scope = normalizeTailnet(endpoint.tailnetId)
        val now = clockMs()
        val existingServer = if (targetServerId != null) {
            val found = serversById[targetServerId]
                ?: return TailscaleResult.Failure(
                    TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
                )
            if (found.tailnetId != scope) {
                return TailscaleResult.Failure(
                    TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
                )
            }
            found
        } else {
            val matched = serversById.values.firstOrNull {
                it.tailnetId == scope && it.endpointUrl == endpoint.normalizedUrl && it.isActive
            }
            matched ?: TailnetServer(
                serverId = "ts-srv-${UUID.randomUUID()}",
                tailnetId = scope,
                label = endpoint.host,
                endpointUrl = endpoint.normalizedUrl,
                online = true,
                lastSeenAtEpochMs = now
            ).also { serversById[it.serverId] = it }
        }

        val device = TailnetDevice(
            deviceId = "ts-dev-${UUID.randomUUID()}",
            tailnetId = scope,
            label = deviceLabel.trim().ifEmpty { "Aparelho Android" },
            approvedByTailnet = true,
            createdAtEpochMs = now,
            lastSeenAtEpochMs = now
        )
        devicesById[device.deviceId] = device

        val epoch = epochByTailnet.getOrPut(scope) { 1L }
        val session = TailnetSession(
            sessionId = "ts-ses-${UUID.randomUUID()}",
            tailnetId = scope,
            deviceId = device.deviceId,
            serverId = existingServer.serverId,
            mode = ConnectionMode.TAILSCALE_PRIMARY,
            endpointUrl = endpoint.normalizedUrl,
            authEpoch = epoch,
            createdAtEpochMs = now
        )
        sessionsById[session.sessionId] = session
        return TailscaleResult.Success(session)
    }

    /**
     * Caminho reserva: mantém conexão com código validado quando fora da tailnet,
     * sem interferir nem bloquear o caminho principal.
     */
    fun connectWithFallbackCode(
        tailnetId: String,
        serverId: String,
        deviceLabel: String,
        fallbackCodeVerified: Boolean
    ): TailscaleResult<TailnetSession> {
        if (!fallbackCodeVerified) {
            return TailscaleResult.Failure(
                TailscaleErrorClassifier.fromHttpStatus(401)
            )
        }
        val scope = normalizeTailnet(tailnetId)
        val server = serversById[serverId]
            ?: return TailscaleResult.Failure(
                TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
            )
        if (server.tailnetId != scope || !server.isActive) {
            return TailscaleResult.Failure(
                TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
            )
        }

        val now = clockMs()
        val device = TailnetDevice(
            deviceId = "ts-dev-${UUID.randomUUID()}",
            tailnetId = scope,
            label = deviceLabel.trim().ifEmpty { "Aparelho Android (reserva)" },
            approvedByTailnet = false,
            createdAtEpochMs = now,
            lastSeenAtEpochMs = now
        )
        devicesById[device.deviceId] = device

        val epoch = epochByTailnet.getOrPut(scope) { 1L }
        val session = TailnetSession(
            sessionId = "ts-ses-${UUID.randomUUID()}",
            tailnetId = scope,
            deviceId = device.deviceId,
            serverId = server.serverId,
            mode = ConnectionMode.CODE_FALLBACK,
            endpointUrl = server.endpointUrl,
            authEpoch = epoch,
            createdAtEpochMs = now
        )
        sessionsById[session.sessionId] = session
        return TailscaleResult.Success(session)
    }

    fun listServersFor(tailnetId: String): List<TailnetServer> {
        val scope = normalizeTailnet(tailnetId)
        return serversById.values
            .filter { it.tailnetId == scope && it.isActive }
            .sortedBy { it.label }
    }

    fun listDevicesFor(tailnetId: String): List<TailnetDevice> {
        val scope = normalizeTailnet(tailnetId)
        return devicesById.values
            .filter { it.tailnetId == scope }
            .sortedBy { it.createdAtEpochMs }
    }

    fun listActiveSessionsFor(tailnetId: String): List<TailnetSession> {
        val scope = normalizeTailnet(tailnetId)
        val currentEpoch = epochByTailnet[scope] ?: 1L
        return sessionsById.values
            .filter { it.tailnetId == scope && it.isActive && it.authEpoch == currentEpoch }
            .sortedBy { it.createdAtEpochMs }
    }

    fun revokeDevice(requesterTailnetId: String, deviceId: String): TailscaleResult<Unit> {
        val scope = normalizeTailnet(requesterTailnetId)
        val device = devicesById[deviceId]
        if (device == null || device.tailnetId != scope) {
            return TailscaleResult.Failure(
                TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
            )
        }
        val now = clockMs()
        devicesById[deviceId] = device.copy(revokedAtEpochMs = now)
        sessionsById.values
            .filter { it.tailnetId == scope && it.deviceId == deviceId && it.isActive }
            .forEach { sessionsById[it.sessionId] = it.copy(revokedAtEpochMs = now) }
        return TailscaleResult.Success(Unit)
    }

    /**
     * Migração segura: preserva URL/token legados como fallback sem apagar nada.
     */
    fun migrateLegacyConnection(legacy: LegacyConnectionSnapshot?): MigratedConnectionState {
        if (legacy == null || legacy.serverUrl.isBlank()) {
            return MigratedConnectionState(
                preferredMode = ConnectionMode.TAILSCALE_PRIMARY,
                tailscaleUrl = null,
                fallbackSnapshot = null
            )
        }
        val asTailscale = TailscaleAddressValidator.validate(legacy.serverUrl)
        return if (asTailscale is TailscaleResult.Success) {
            MigratedConnectionState(
                preferredMode = ConnectionMode.TAILSCALE_PRIMARY,
                tailscaleUrl = asTailscale.value.normalizedUrl,
                fallbackSnapshot = legacy
            )
        } else {
            MigratedConnectionState(
                preferredMode = ConnectionMode.TAILSCALE_PRIMARY,
                tailscaleUrl = null,
                fallbackSnapshot = legacy
            )
        }
    }

    private fun normalizeTailnet(tailnetId: String): String = tailnetId.trim().lowercase()
}
