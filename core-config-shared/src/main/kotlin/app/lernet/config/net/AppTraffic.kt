package app.lernet.config.net

import java.io.IOException
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * Where LerNET's own requests (subscriptions, update checks, IP and network checks) go.
 *
 * Simple uses an internal password-protected listener. Expert captures the app's sockets
 * in the system TUN and its rules can select different exits, direct or blocked routes.
 * Refuse requests while ownership is changing. Only a confirmed path may reuse a socket.
 */
object AppTraffic {
    sealed interface Route {
        /** Connection off: normal direct requests. */
        data object Direct : Route

        /** One verified revision of the system tunnel. The local policy decides the exit. */
        class Policy internal constructor() : Route {
            override fun toString() = "Policy"
        }

        /** Connection on: only through LerNET's internal listener. */
        class Through(val access: LocalProxyAccess) : Route {
            override fun toString() = "Through(${access.address})"
        }

        /** Connection starting or recovering: refuse rather than leak. */
        data object Closed : Route
    }

    /** Shown when a request is refused because the connection is recovering. */
    const val CLOSED_MESSAGE =
        "Путь не подтверждён. Дождитесь восстановления связи и повторите запрос."

    class ClosedException : IOException(CLOSED_MESSAGE)

    const val PATH_CHANGED = "Путь изменился. Проверьте адрес ещё раз через текущее подключение."
    class PathChangedException : IOException(PATH_CHANGED)

    /** One request belongs to a single route lifetime, even across a quick reconnect to the same port. */
    class Binding internal constructor(val route: Route) {
        /** Opaque identity for user confirmations that must not retain listener credentials. */
        val lifetime = Any()

        // A path change cancels all calls on this binding. Leaving a screen only
        // cancels its own request, including an open response body.
        private val outstanding = mutableSetOf<Call>()
        private val pools = WeakHashMap<ConnectionPool, ConnectionPool>()

        internal suspend fun <T> read(call: Call, consume: (Response) -> T): T {
            synchronized(outstanding) {
                requireCurrent()
                outstanding.add(call)
            }
            return try {
                receive(call, consume).also { requireCurrent() }
            } catch (failure: IOException) {
                requireCurrent()
                throw failure
            } finally {
                synchronized(outstanding) { outstanding.remove(call) }
            }
        }

        private suspend fun <T> receive(call: Call, consume: (Response) -> T): T =
            suspendCancellableCoroutine { result ->
                result.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        result.resumeWith(Result.failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (!result.isActive) {
                            response.close()
                            return
                        }
                        result.resumeWith(
                            runCatching {
                                response.use {
                                    requireCurrent()
                                    consume(it)
                                }
                            }
                        )
                    }
                })
            }

        internal fun retire() {
            val (pending, sockets) = synchronized(outstanding) {
                val owned = pools.values.toList()
                pools.clear()
                outstanding.toList() to owned
            }
            pending.forEach { it.cancel() }
            sockets.forEach { it.evictAll() }
        }

        val current: Boolean get() = this === bind()

        fun requireCurrent() {
            if (!current) throw PathChangedException()
        }

        /** A protected request can never fall back to a newly visible direct route. */
        fun proxy(): LocalProxyAccess? {
            requireCurrent()
            return when (route) {
                Route.Direct, is Route.Policy -> null
                is Route.Through -> route.access
                Route.Closed -> throw ClosedException()
            }
        }

        fun tcpConnect(host: String, port: Int, timeoutMs: Int, direct: (String, Int, Int) -> Unit) {
            val access = proxy()
            if (access == null) {
                direct(host, port, timeoutMs)
            } else {
                LocalProxyHttp.connectTunnel(access, host, port, timeoutMs)
            }
            requireCurrent()
        }

        fun client(base: OkHttpClient): OkHttpClient {
            val access = proxy()
            // The address and proxy can be identical across a policy switch. A socket opened
            // before the switch still belongs to the old route, including an idle HTTP/2 socket.
            val pool = synchronized(outstanding) {
                requireCurrent()
                pools.getOrPut(base.connectionPool) { ConnectionPool() }
            }
            val builder = base.newBuilder().connectionPool(pool)
            if (access != null) LocalProxyHttp.via(builder, access)
            return builder.addInterceptor { chain ->
                requireCurrent()
                chain.proceed(chain.request())
            }.build()
        }
    }

    private val active = MutableStateFlow(Binding(Route.Direct))
    val bindings = active.asStateFlow()
    fun bind(): Binding = active.value
    val route: Route get() = active.value.route

    /**
     * The Expert TUN covers the app itself. During a handover a direct socket would
     * instead use the underlying network. Keep the latest Simple decision hidden until
     * the new TUN is verified or rollback has selected the path that really survived.
     */
    class Handover {
        private enum class Phase { IDLE, STARTING, ACTIVE, STOPPING, DONE }
        private var phase = Phase.IDLE
        private var stamp = 0L

        fun begin() = updateRoute {
            check(phase == Phase.IDLE)
            phase = Phase.STARTING
            decisions[this] = Route.Closed
        }

        fun ready() = updateRoute {
            if (phase == Phase.STARTING) {
                phase = Phase.ACTIVE
                // A network change may have arrived between creating the TUN and accepting the launch.
                if (stamp == 0L) decisions[this] = Route.Policy()
            }
        }

        /** A hot apply keeps the TUN but gives all future requests a fresh route lifetime. */
        fun revised() = updateRoute {
            if (phase == Phase.ACTIVE) {
                stamp++
                if (decisions[this] is Route.Policy) decisions[this] = Route.Policy()
            }
        }

        /** Cancel work on an unconfirmed route without giving ownership back to Simple. */
        fun pause() = updateRoute {
            if (phase == Phase.STARTING || phase == Phase.ACTIVE) {
                stamp++
                decisions[this] = Route.Closed
            }
        }

        /** Called before the status request. A reply started before a change cannot clear the pause. */
        fun observe(): Check? = synchronized(AppTraffic) {
            if (phase != Phase.ACTIVE) null else Check(++stamp, decisions[this] == Route.Closed)
        }

        inner class Check internal constructor(private val ticket: Long, val paused: Boolean) {
            /** A newly discovered link is not usable while the OS route check runs. */
            fun hold() = updateRoute {
                if (phase == Phase.ACTIVE && ticket == stamp) decisions[this@Handover] = Route.Closed
            }

            fun resolve(confirmed: Boolean, changed: Boolean = false): Boolean {
                var current = false
                updateRoute {
                    if (phase != Phase.ACTIVE || ticket != stamp) return@updateRoute
                    current = true
                    stamp++
                    if (!confirmed) {
                        decisions[this@Handover] = Route.Closed
                    } else if (decisions[this@Handover] == Route.Closed || changed) {
                        decisions[this@Handover] = Route.Policy()
                    }
                }
                return current
            }
        }

        /** A late acknowledgement cannot revive a stopped or lost tunnel. */
        fun interrupt() = updateRoute {
            if (phase == Phase.STARTING || phase == Phase.ACTIVE) {
                phase = Phase.STOPPING
                decisions[this] = Route.Closed
            }
        }

        fun finish() = updateRoute {
            phase = Phase.DONE
            decisions.remove(this)
        }
    }

    private val decisions = mutableMapOf<Handover, Route>()
    private var requested: Route = Route.Direct

    /** Idle adapter observation must never replace a listener or a policy installed during the scan. */
    fun directLinkChanged() {
        updateRoute(networkChanged = true) {
            if (requested != Route.Direct) return
        }
    }

    fun set(next: Route) = set(next, networkChanged = false)

    fun set(next: Route, networkChanged: Boolean) = updateRoute(networkChanged) {
        require(next !is Route.Policy)
        requested = next
    }

    private inline fun updateRoute(networkChanged: Boolean = false, change: () -> Unit) {
        val previous = synchronized(this) {
            change()
            val next = when {
                decisions.isEmpty() -> requested
                requested != Route.Direct -> Route.Closed
                else -> decisions.values.singleOrNull() ?: Route.Closed
            }
            val before = active.value
            val old = before.route
            // A physical handover can keep the exact listener address and password.
            // Expert confirms its own epoch independently of the Simple controller.
            val keep = old === next || old is Route.Through && next is Route.Through && old.access == next.access
            if (keep && (!networkChanged || decisions.isNotEmpty() || next == Route.Closed)) return
            active.value = Binding(next)
            before
        }
        // Event listeners may invoke application code. Release the lock first.
        previous.retire()
    }

    /** True when a caller must not assume ordinary, unfiltered connectivity. */
    val routed: Boolean get() = route != Route.Direct

    /** Each path shares sockets only with its own clients created from the same base pool. */
    fun client(base: OkHttpClient): OkHttpClient = bind().client(base)

    /**
     * Opens a TCP connection to [host]:[port] the way the current route allows and closes it:
     * directly with the connection off, as an authenticated CONNECT through the internal listener
     * with it on (the host name is resolved by the VPN server, not on this device).
     */
    fun tcpConnect(host: String, port: Int, timeoutMs: Int, direct: (String, Int, Int) -> Unit) {
        bind().tcpConnect(host, port, timeoutMs, direct)
    }
}
