package app.lernet.ui.status

import androidx.lifecycle.ViewModel
import app.lernet.ui.controls.TraceWorkspace

internal class TracePageState : ViewModel() {
    val workspace = TraceWorkspace()
}
