package app.lernet.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryLabels
import app.lernet.config.model.Profile

/** Keep the complete roster while a filter narrows the visible choices. */
@Composable
internal fun rememberLibraryLabels(profiles: List<Profile>, groups: List<Group>) =
    remember(profiles, groups) { LibraryLabels(profiles, groups) }
