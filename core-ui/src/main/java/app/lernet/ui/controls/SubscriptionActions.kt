package app.lernet.ui.controls

import app.lernet.config.subscription.SubscriptionEntry

class SubscriptionActions(
    val read: (String) -> SubscriptionEntry?,
    val request: (String) -> Unit,
    val schedule: (suspend (String, Int?) -> SubscriptionEntry)? = null,
    val waitForConnection: (suspend (String, Boolean) -> SubscriptionEntry)? = null,
)
