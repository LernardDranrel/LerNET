package app.lernet.ui.controls

import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.PolicySimulationInput

/** Clearing history also releases values copied into a simulation. Keep independent edits. */
fun PolicySimulationInput.withoutRecordedValues(record: PolicySimulationInput): PolicySimulationInput {
    val editedNetwork = connection.withoutRecordedIdentity(record.connection)
    val editedPath = processPath?.takeUnless { it == record.processPath }
    return copy(
        domain = domain?.takeUnless { it == record.domain },
        destinationIp = destinationIp?.takeUnless { it == record.destinationIp },
        sourceIp = sourceIp?.takeUnless { it == record.sourceIp },
        processName = editedPath?.substringAfterLast('\\') ?: processName?.takeUnless { it == record.processName },
        processPath = editedPath,
        packageName = packageName?.takeUnless { it == record.packageName },
        network = network?.takeUnless { it == record.network },
        protocol = protocol?.takeUnless { it == record.protocol },
        destinationPort = destinationPort?.takeUnless { it == record.destinationPort },
        sourcePort = sourcePort?.takeUnless { it == record.sourcePort },
        geoCountry = geoCountry?.takeUnless { it == record.geoCountry },
        ruleSetMatches = ruleSetMatches.filter { (key, value) -> record.ruleSetMatches[key] != value },
        connection = editedNetwork,
        connectionObserved = editedNetwork.transport.isNotBlank(),
    )
}

private fun ConnectionNetworkFacts.withoutRecordedIdentity(record: ConnectionNetworkFacts): ConnectionNetworkFacts {
    if (this == record) return ConnectionNetworkFacts()
    // Changing only one network property must not keep the other identifiers or their labels.
    return copy(
        ssid = ssid.takeUnless { it == record.ssid }.orEmpty(),
        adapter = adapter.takeUnless { it == record.adapter }.orEmpty(),
        adapterName = adapterName.takeUnless { adapter == record.adapter }.orEmpty(),
        profile = profile.takeUnless { it == record.profile }.orEmpty(),
        profileName = profileName.takeUnless { profile == record.profile }.orEmpty(),
        simSlot = simSlot?.takeUnless { it == record.simSlot },
        subscription = subscription.takeUnless { it == record.subscription }.orEmpty(),
        subscriptionName = subscriptionName.takeUnless { subscription == record.subscription }.orEmpty(),
    )
}
