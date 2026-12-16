package app.lernet.config.subscription

import app.lernet.config.net.AppTraffic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/** A recovery is not a failed download. Re-evaluate the ordinary due dates on a new listener. */
object SubscriptionWatch {
    suspend fun run(
        restoringAtLaunch: Boolean,
        onFailure: (Exception) -> Unit,
        refreshDue: suspend (AppTraffic.Binding) -> Unit,
    ) {
        var deferDirect = restoringAtLaunch
        while (currentCoroutineContext().isActive) {
            val path = AppTraffic.bind()
            val usable = when (path.route) {
                AppTraffic.Route.Direct, is AppTraffic.Route.Policy -> !deferDirect
                AppTraffic.Route.Closed -> false
                is AppTraffic.Route.Through -> true
            }
            if (usable) {
                try {
                    refreshDue(path)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    onFailure(failure)
                }
            }
            // A disconnect must not trigger an immediate direct request. The next normal
            // tick still follows the local schedule, including its per-source routing choice.
            withTimeoutOrNull(SubscriptionSchedule.TICK_MS) {
                AppTraffic.bindings.first { it !== path && it.route is AppTraffic.Route.Through }
            }
            deferDirect = false
        }
    }
}
