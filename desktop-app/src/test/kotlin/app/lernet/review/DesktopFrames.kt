package app.lernet.review

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene

@OptIn(ExperimentalComposeUiApi::class)
internal fun recordFrame(name: String, scene: ImageComposeScene) =
    FrameReview.save(name, scene.semanticsOwners)
