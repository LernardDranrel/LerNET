package app.lernet.engine.boost

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

abstract class BoostAutomaticFixture {
    @get:Rule val scratch = TemporaryFolder.builder().assureDeletion().build()
    protected val domain = "video.example"
    protected val exit = BoostRevision("exit", "current")
    protected val spare = BoostRevision("spare", "current")
    protected val primary = BoostCandidate("main", "probe-main", "DE", "a", null)
    protected val reserve = BoostCandidate("reserve", "reserve-out", "DE", "b", null)
    protected val abroad = BoostCandidate("foreign", "foreign-out", "NL", "c", null)
    protected val network = BoostNetwork.identify("fixture", "Тестовая сеть")
    protected val timeout = BoostProbe(BoostOutcome.TIMEOUT)

    protected fun automaticPlan(): BoostPlan {
        val directory = scratch.newFolder().toPath()
        val exits = listOf(reserve, abroad).map { BoostAutoExit(it.tag, it.tag, directory.resolve("${it.tag}.json").toString()) }
        return BoostPlan(
            "folder", emptyList(), listOf(primary, abroad, reserve), "blocked", true,
            BoostAutoPlan("primary-out", exits)
        ).also { assertTrue(it.prepareAutomaticRoutes()) }
    }
}
