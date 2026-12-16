package app.lernet.ui.network

internal enum class NetworkAccessAction { PERMISSION, APP_SETTINGS, LOCATION_SETTINGS, REFRESH, UNAVAILABLE }

internal fun networkAccessAction(
    wifi: Boolean,
    granted: Boolean,
    location: Boolean?,
    previouslyAsked: Boolean,
    canAskAgain: Boolean,
): NetworkAccessAction = when {
    !granted && previouslyAsked && !canAskAgain -> NetworkAccessAction.APP_SETTINGS
    !granted -> NetworkAccessAction.PERMISSION
    !wifi || location == true -> NetworkAccessAction.REFRESH
    location == false -> NetworkAccessAction.LOCATION_SETTINGS
    else -> NetworkAccessAction.UNAVAILABLE
}
