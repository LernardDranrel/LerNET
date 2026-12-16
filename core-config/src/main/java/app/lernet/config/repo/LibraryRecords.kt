package app.lernet.config.repo

import app.lernet.config.db.GroupEntity
import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileEntity
import app.lernet.config.db.RuleNodeEntity
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.parse.newId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

private val json = Json { ignoreUnknownKeys = true }

internal fun defaultCatchAll(profileId: String): RuleNodeEntity =
    RuleNodeEntity(
        id = newId(),
        profileId = profileId,
        parentId = null,
        enabled = true,
        sortIndex = 0,
        action = "proxy",
        appsJson = "[]",
        domainsJson = "[]",
        suffixesJson = "[]",
        cidrsJson = "[]",
        geoipJson = "[]",
    )

internal fun GroupEntity.toModel(ids: List<String>, hasRoutes: Boolean = false): Group = Group(
    id = id,
    name = name,
    profileIds = ids,
    canvasLayout = canvasLayout,
    hasRoutes = hasRoutes,
    autoFailover = autoFailover,
    subscriptionUrl = subscriptionUrl,
    connection = FolderConnection.decode(connectionJson),
)

internal fun ProfileEntity.toModel(outbounds: List<OutboundEntity>): Profile =
    Profile(
        id = id,
        name = name,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
        source = ProfileSource.fromStorage(source),
        selectedOutboundId = selectedOutboundId,
        outbounds = outbounds.map {
            NormalizedOutbound(id = it.id, tag = it.tag, type = it.type, singBoxJson = it.singBoxJson)
        },
        subscriptionUrl = subscriptionUrl,
        lastRefreshEpochMs = lastRefreshEpochMs,
        dnsJson = dnsJson, extensionsJson = extensionsJson,
        dnsPolicy = DnsPolicy.fromStorage(dnsPolicy),
        canvasLayout = canvasLayout,
        modeOverride = modeOverride,
    )

internal fun NormalizedOutbound.toEntity(profileId: String): OutboundEntity =
    OutboundEntity(id = id, profileId = profileId, tag = tag, type = type, singBoxJson = singBoxJson)

internal fun RuleNodeEntity.toRecord(): RuleNodeRecord =
    RuleNodeRecord(
        id = id,
        profileId = profileId,
        parentId = parentId,
        enabled = enabled,
        sortIndex = sortIndex,
        action = action,
        apps = decodeList(appsJson),
        domains = decodeList(domainsJson),
        domainSuffixes = decodeList(suffixesJson),
        ipCidrs = decodeList(cidrsJson),
        geoip = decodeList(geoipJson),
        pipeName = pipeName,
        blocksJson = blocksJson,
        title = title,
        processes = decodeList(processesJson),
    )

internal fun RuleNodeRecord.toEntity(): RuleNodeEntity =
    RuleNodeEntity(
        id = id,
        profileId = profileId,
        parentId = parentId,
        enabled = enabled,
        sortIndex = sortIndex,
        action = action,
        appsJson = encodeList(apps),
        domainsJson = encodeList(domains),
        suffixesJson = encodeList(domainSuffixes),
        cidrsJson = encodeList(ipCidrs),
        geoipJson = encodeList(geoip),
        pipeName = pipeName,
        blocksJson = blocksJson,
        title = title,
        processesJson = encodeList(processes),
    )

private fun decodeList(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return emptyList()
    return element.mapNotNull { it.jsonPrimitive.contentOrNull }
}

private fun encodeList(values: List<String>): String =
    JsonArray(values.map { JsonPrimitive(it) }).toString()
