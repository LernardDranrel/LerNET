package app.lernet.desktop

/** The tray, update restart, elevation and shutdown hook share one ordered teardown. */
internal class DesktopSessionClose(
    private val stopSubscriptions: () -> Unit,
    private val stopExpert: () -> Unit,
    private val stopController: () -> Unit,
) {
    private var started = false

    @Synchronized operator fun invoke() {
        if (started) return
        started = true
        try {
            stopSubscriptions()
        } finally {
            try {
                stopExpert()
            } finally {
                stopController()
            }
        }
    }
}
