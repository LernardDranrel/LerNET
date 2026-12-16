package app.lernet.desktop

import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first

/** No native process or system routes. Local control tests use a private loopback HTTP listener. */
abstract class DesktopConnectionFixture {
    protected fun androidArchive(structured: Boolean = true): String = TransferCodec.encode(
        TransferBundle(
            scope = "group",
            groups = listOf(TransferGroup("g", "Imported folder", listOf("p"))),
            profiles = listOf(
                TransferProfile(
                    "p", "Imported profile", "test",
                    listOf(TransferOutbound("o", "proxy", "direct", """{"type":"direct","tag":"proxy"}""")), "o"
                )
            ),
            rules = listOf(
                TransferRule(
                    "app", "grp_g", sortIndex = 0, action = "proxy", title = "Telegram",
                    apps = listOf("org.example.messenger"),
                    blocksJson = if (structured) {
                        ConditionCodec.encode(
                            RuleConditions(
                                blocks = listOf(
                                    ConditionBlock(ConditionKind.APP, listOf("org.example.messenger"))
                                )
                            )
                        )
                    } else {
                        ""
                    }
                )
            ),
        )
    )

    protected fun saveSingleProxy(store: DesktopStore): StoredProfile {
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val active = state.profiles.single()
        store.save(state.copy(selectedProfileId = active.id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        return active
    }

    protected fun simulatedProcess(dir: Path, launches: AtomicInteger = AtomicInteger()) =
        WindowsBoxProcess(dir, { _, _ ->
            launches.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
}
