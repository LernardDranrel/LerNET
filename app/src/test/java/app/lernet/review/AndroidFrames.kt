package app.lernet.review

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsOwner

/** Read only the window selected by the screenshot, including a separate dialog. */
internal fun recordFrame(name: String, view: View) {
    val owners = mutableListOf<SemanticsOwner>()
    fun visit(v: View) {
        if (v is RootForTest) owners += v.semanticsOwner
        if (v is ViewGroup) repeat(v.childCount) { visit(v.getChildAt(it)) }
    }
    visit(view)
    FrameReview.save(name, owners)
}
