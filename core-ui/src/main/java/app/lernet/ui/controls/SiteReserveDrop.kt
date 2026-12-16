package app.lernet.ui.controls

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

/** Supplies the desktop library with the current B socket, independent of the VPN's live cassette. */
class SiteReserveDrop {
    var bounds by mutableStateOf<Rect?>(null)
        internal set
    var highlighted by mutableStateOf(false)
    private var allowed by mutableStateOf(emptySet<String>())
    private var mount: (String) -> Unit = {}

    fun accepts(id: String) = id in allowed

    fun drop(id: String) {
        if (accepts(id)) mount(id)
    }

    internal fun bind(ids: Set<String>, mount: (String) -> Unit) {
        allowed = ids
        if (ids.isEmpty()) highlighted = false
        this.mount = mount
    }

    internal fun clear() {
        bounds = null
        highlighted = false
        allowed = emptySet()
        mount = {}
    }
}
