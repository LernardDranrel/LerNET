package app.lernet.ui.expert

import androidx.compose.runtime.saveable.Saver
import app.lernet.routing.policy.PolicyScope
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val ExpertScopeSaver = Saver<PolicyScope, String>(
    save = { Json.encodeToString(it) },
    restore = { Json.decodeFromString(it) },
)
