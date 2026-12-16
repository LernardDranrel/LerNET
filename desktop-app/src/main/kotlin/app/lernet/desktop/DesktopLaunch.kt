package app.lernet.desktop

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.boost.prepareRestoredBoost
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.RestartLog
import app.lernet.engine.text.UserText
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class DesktopLaunchEvents(
    val restriction: () -> String?,
    val begin: (resetFailover: Boolean, quick: QuickAttempt?) -> Long,
    val report: (message: String, routeOwner: String?) -> Unit,
)

/**
 * The native process has a single admission point. Expensive compilation runs outside
 * both locks. Recheck the ticket, protection and library immediately before installation.
 */
internal class DesktopLaunch(
    private val liveSession: DesktopSession,
    private val workers: DesktopWorkers,
    private val retry: DesktopRetry,
    private val paths: DesktopPathChecks,
    private val assembly: DesktopAssembly,
    private val runtimeFiles: DesktopCoreFiles,
    private val access: DesktopAccess,
    private val signIn: DesktopSignIn,
    private val events: DesktopLaunchEvents,
) {
    private val shelf = liveSession.shelf
    private val mutable = shelf.mutable
    private val state = liveSession.state
    private val checks = liveSession.checks
    private val tunnel = liveSession.tunnel

    fun confirmed(quick: QuickAttempt?, saved: StoredState, reapply: WindowsSimpleConnection?) =
        Start(saved, quick, reapply).run()

    fun atSignIn(saved: StoredState) = Start(saved, resuming = true).run()

    fun restart(ticket: Long) = Start(retryTicket = ticket).run()

    fun backup(request: ReserveCheck, id: String, replacement: DesktopReplacement?): Boolean =
        AutomaticStart(request, id, replacement).run()

    private inner class Start(
        private val confirmed: StoredState? = null,
        private val quick: QuickAttempt? = null,
        private val reapply: WindowsSimpleConnection? = null,
        private val resuming: Boolean = false,
        private val retryTicket: Long? = null,
    ) {
        private val fresh = retryTicket == null

        private fun reject(reason: String) {
            quick?.refuse(reason)
            events.report(reason, null)
        }

        private fun blocked(): String? = when {
            liveSession.expertReserved.value -> EXPERT_ACTIVE
            !shelf.readable -> "Файл конфигов повреждён. Сохранение отключено до восстановления данных."
            else -> events.restriction()
        }

        fun run() {
            blocked()?.let {
                reject(it)
                return
            }
            val ticket = synchronized(liveSession.lock) { admit() } ?: return
            val saved = confirmed ?: state.value.saved
            // Retry and re-apply preserve listener credentials and the mode that the user approved.
            val continuation = reapply ?: if (fresh) null else synchronized(liveSession.lock) { liveSession.active }
            val plan = SimplePlan(saved, continuation)
            thread(name = "lernet-windows-connect", isDaemon = true) {
                try {
                    val prepared = plan.prepare { liveSession.wants(ticket) } ?: return@thread
                    shelf.withSession { install(plan, prepared, ticket) }
                } catch (error: Exception) {
                    synchronized(liveSession.lock) { failed(plan, ticket, error) }
                } finally {
                    workers.finishLaunch()
                }
            }
        }

        private fun admit(): Long? {
            val previous = tunnel.state.value
            val busy = when {
                workers.launching || workers.changing && confirmed == null && fresh -> "Уже выполняется подключение."
                previous.status !in setOf(TunnelStatus.FAILED, TunnelStatus.STOPPED) ||
                    previous.failure == TunnelFailure.STOP_UNCONFIRMED -> "Предыдущее подключение ещё не остановлено."
                else -> null
            }
            if (busy != null) {
                quick?.refuse(busy)
                return null
            }
            if (retryTicket != null && !liveSession.wants(retryTicket)) return null
            // The guard can be armed between the first UI check and this admission.
            blocked()?.let {
                reject(it)
                return null
            }
            if (fresh) {
                retry.reset()
                if (resuming) signIn.report(null) else signIn.forgetRunning()
            }
            return events.begin(fresh, quick)
        }

        private fun install(plan: SimplePlan, prepared: PreparedSimple, ticket: Long) {
            if (!liveSession.wants(ticket)) return
            events.restriction()?.let { error(it) }
            check(state.value.saved == plan.savedAtStart) { "Настройки изменились во время подготовки. Повторите подключение." }
            val key = plan.key
            if (!fresh && key != null && !checks.handshakeBudget.tryTake(key, checks.elapsedMs())) {
                // A manual check can use the last slot after this retry was scheduled.
                val wait = checks.handshakeBudget.waitMs(key, checks.elapsedMs()).coerceAtLeast(1_200L)
                retry.schedule("Соблюдаем интервал между подключениями", ticket, wait)
                return
            }
            check(tunnel.stop(waitForExit = true)) { "Не удалось остановить предыдущее подключение" }
            plan.start(prepared, ticket, fresh, quick)
        }

        private fun failed(plan: SimplePlan, ticket: Long, error: Exception) {
            if (liveSession.generation.get() != ticket) return
            val reason = UserText.of(
                error,
                if (plan.runMode == RunMode.PROXY) "Не удалось запустить прокси" else "Не удалось запустить VPN"
            )
            quick?.refuse(reason)
            if (!fresh && liveSession.wants(ticket)) {
                // A recovery/failover start failed while the VPN is wanted: keep Windows closed and retry.
                tunnel.logDiagnostic("Повторный запуск не удался: $reason")
                retry.schedule(reason, ticket)
            } else {
                liveSession.desired = false
                access.clear()
                events.report(reason, plan.routeErrorOwner)
            }
        }
    }

    private class PreparedSimple(val path: Path, val assembled: AssembledConfig)

    private inner class SimplePlan(
        val savedAtStart: StoredState,
        private val continuation: WindowsSimpleConnection?
    ) {
        private val profileAtStart = savedAtStart.profiles.firstOrNull { it.id == savedAtStart.selectedProfileId }
        val runMode = continuation?.mode ?: DesktopRunMode.effective(
            profileAtStart?.modeOverride ?: savedAtStart.mode,
            WindowsElevation.isElevated
        )
        private val session = continuation?.desiredSnapshot?.let { previous ->
            savedAtStart.copy(
                crashGuard = previous.crashGuard, strictRoute = previous.strictRoute,
                bypassApps = previous.bypassApps
            )
        } ?: savedAtStart
        val key = profileAtStart?.handshakeKey()
        var routeErrorOwner: String? = null
            private set

        fun prepare(current: () -> Boolean): PreparedSimple? {
            val userProxy = continuation?.takeIf { runMode == RunMode.PROXY }?.let {
                LocalListeners.userProxy(it.launch.config)
            } ?: LocalProxyAccess.forUserProxy(savedAtStart.proxyUsername, savedAtStart.proxyPassword)
            val appProxy = LocalProxyAccess.random(freeLoopbackPort())
            val listeners = LaunchListeners(userProxy, appProxy, runMode)
            fun assemble(allowBoost: Boolean) = assembly.launch(session, profileAtStart?.id, listeners, allowBoost)
            val proposed = assemble(true)
            if (!proposed.isValid) {
                routeErrorOwner = profileAtStart?.groupId?.let { "grp_$it" } ?: profileAtStart?.id
            }
            check(proposed.isValid) { proposed.errors.joinToString("; ") }
            if (!current()) return null
            runtimeFiles.observeEndpointRoute(profileAtStart)
            // The path check sends packets past the VPN: only the «Проверить путь» button starts it.
            assembly.prepareRuleSets(session)
            val path = runtimeFiles.forLaunch()
            if (!current()) return null
            val assembled = proposed.checkOptionalRoutes({
                proposed.boost?.prepareAutomaticRoutes() != false
            }, { tunnel.acceptsCompiledConfig(path, it) }) { assemble(false) }
            check(assembled.isValid) { assembled.errors.joinToString("; ") }
            assembled.notes.forEach(tunnel::logDiagnostic)
            assembled.boostNote?.let(tunnel::logDiagnostic)
            return PreparedSimple(path, assembled)
        }

        fun start(prepared: PreparedSimple, ticket: Long, manual: Boolean = false, quick: QuickAttempt? = null) {
            val path = prepared.path
            val assembled = prepared.assembled
            val launch = WindowsLaunchSnapshot(path, assembled.json, quick)
            val profile = checkNotNull(profileAtStart)
            access.prepare(path, runMode, session.crashGuard, assembled.userProxy, assembled.appProxy)
            if (manual && key != null) checks.handshakeBudget.record(key, checks.elapsedMs())
            retry.lastRestartAt = checks.elapsedMs()
            val nativeAttempt = tunnel.start(launch)
            liveSession.active = WindowsSimpleConnection(
                launch, profile.id, runMode, session, ticket, nativeAttempt,
                assembled.boost, assembled.boostPause
            )
            mutable.update { it.copy(message = if (runMode == RunMode.PROXY) "Запускаем прокси" else "Запускаем VPN") }
        }
    }

    /**
     * A successful check may use the last handshake for this server. Keep the primary,
     * its observers and the user's saved source until an actual start can be admitted.
     * Only the failover worker waits. Health replies, changes and Stop remain live.
     */
    private inner class AutomaticStart(
        private val request: ReserveCheck,
        private val profileId: String,
        private val replacement: DesktopReplacement? = null
    ) {
        private val switching = replacement != null
        private val target = request.saved.copy(selectedProfileId = profileId).withValidSource().withExplicitDns()
        private val plan = SimplePlan(target, liveSession.active)

        fun run(): Boolean {
            if (target.selectedProfileId != profileId || !request.current()) return false
            try {
                return awaitLaunch()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            } catch (error: Exception) {
                val reason = if (switching) "Не удалось подготовить резерв" else "Не удалось подготовить перезапуск"
                return shelf.withSession { request.current() && keep(UserText.withReason(reason, error)) }
            } finally {
                if (switching) mutable.update { if (it.reserveNotBeforeMs == null) it else it.copy(reserveNotBeforeMs = null) }
            }
        }

        private fun awaitLaunch(): Boolean {
            while (waitForRoom()) {
                val prepared = plan.prepare(request::current) ?: return false
                shelf.withSession { tryCommit(prepared) }?.let { return it }
            }
            return false
        }

        /** Null means another check used the last slot. Wait for a new one without holding either lock. */
        private fun tryCommit(prepared: PreparedSimple): Boolean? {
            if (!request.current() || workers.busy) return false
            events.restriction()?.let { return keep(it) }
            val key = plan.key
            if (key != null && !checks.handshakeBudget.tryTake(key, checks.elapsedMs())) return null
            return commit(prepared)
        }

        private fun waitForRoom(): Boolean {
            val key = plan.key ?: return request.current()
            var announced = false
            while (request.unchanged() && request.sameSession()) {
                val now = checks.elapsedMs()
                val wait = checks.handshakeBudget.waitMs(key, now)
                if (wait == 0L) return request.current()
                if (!announced) {
                    shelf.withSession {
                        if (!request.current()) return false
                        val step = if (switching) "Резерв проверен" else "Повторный запуск"
                        val notice = "$step · соблюдаем интервал между подключениями"
                        mutable.update { it.copy(healthMessage = notice, reserveNotBeforeMs = (now + wait).takeIf { switching }) }
                    }
                    announced = true
                }
                Thread.sleep(minOf(wait, 500L))
            }
            return false
        }

        private fun keep(reason: String): Boolean {
            paths.hold(LinkJudge.SETTLE_RECHECK_MS)
            mutable.update { it.copy(healthMessage = reason) }
            if (tunnel.state.value.status in setOf(TunnelStatus.FAILED, TunnelStatus.STOPPED)) {
                retry.schedule(reason, request.ticket)
            }
            return true
        }

        // Both controller locks are held. No part of the old session is retired before saving succeeds.
        private fun commit(prepared: PreparedSimple): Boolean {
            if (switching && !shelf.change { target }) return keep("Не удалось сохранить выбранный резерв")
            if (!tunnel.stop(waitForExit = true)) {
                if (switching) shelf.change { request.saved }
                return keep("Не удалось подтвердить остановку предыдущего подключения")
            }
            val ticket = events.begin(false, null)
            try {
                if (switching) {
                    tunnel.logDiagnostic(RestartLog.line("switch", 0, 0L, "from=${request.saved.selectedProfileId} to=$profileId"))
                    retry.reset()
                    mutable.update { it.copy(hold = null) }
                }
                plan.start(prepared, ticket)
                if (replacement != null) mutable.update { it.copy(replacement = replacement) }
            } catch (error: Exception) {
                retry.schedule(UserText.withReason("Повторный запуск не удался", error), ticket)
            } finally {
                workers.finishLaunch()
            }
            return true
        }
    }

    /** The launch is restored byte-for-byte except for unavailable optional routes. A reply is never restored. */
    fun restore(previous: WindowsSimpleConnection) {
        val ticket = events.begin(true, null)
        try {
            val restored = prepareRestoredBoost(previous.launch.config, previous.boost, previous.boostPause)
            val launch = WindowsLaunchSnapshot(previous.launch.executable, restored.json)
            val userProxy = if (previous.mode == RunMode.PROXY) {
                checkNotNull(LocalListeners.userProxy(launch.config)) { "Нет данных для входа в локальный прокси" }
            } else {
                null
            }
            access.prepare(
                launch.executable, previous.mode, previous.desiredSnapshot.crashGuard,
                userProxy, LocalListeners.appProxy(launch.config)
            )
            retry.lastRestartAt = checks.elapsedMs()
            val nativeAttempt = tunnel.start(launch)
            liveSession.active = WindowsSimpleConnection(
                launch, previous.profileId, previous.mode,
                previous.desiredSnapshot, ticket, nativeAttempt, restored.plan, restored.pause
            )
            mutable.update { it.copy(message = "Эксперт не запущен · восстанавливаем предыдущее подключение") }
        } catch (error: Exception) {
            liveSession.desired = false
            access.clear()
            events.report(UserText.withReason("Не удалось восстановить предыдущее подключение", error), null)
        } finally {
            workers.finishLaunch()
        }
    }
}

internal const val EXPERT_ACTIVE = "Устройством управляет Эксперт. Остановите его перед включением обычного VPN."
