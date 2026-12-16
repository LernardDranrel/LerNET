package app.lernet.ui.expert

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.lernet.R
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.WorkspaceSectionKeys

internal val ExpertBottomSections = listOf(
    ExpertSection.OVERVIEW,
    ExpertSection.SCHEMA,
    ExpertSection.JOURNAL,
)

@Composable
internal fun ExpertBottomMenu(section: ExpertSection, onSection: (ExpertSection) -> Unit) {
    val description = stringResource(R.string.expert_bottom_menu)
    val titles = ExpertBottomSections.associateWith { stringResource(it.label) }
    val selected = when (section) {
        ExpertSection.EXITS, ExpertSection.SAFETY -> ExpertSection.OVERVIEW
        ExpertSection.SIMULATION -> ExpertSection.SCHEMA
        else -> section
    }
    WorkspaceSectionKeys(
        ExpertBottomSections,
        selected,
        titles::getValue,
        onSection,
        modifier = Modifier.navigationBarsPadding()
            .testTag("expert_bottom_menu").semantics { contentDescription = description },
        compact = true,
        options = TabOptions(
            glyph = {
                when (it) {
                    ExpertSection.OVERVIEW -> KeyGlyph.Deck
                    ExpertSection.SCHEMA -> KeyGlyph.Branch
                    else -> KeyGlyph.Pulse
                }
            },
            tag = { "expert_tab_" + it.name.lowercase() },
            reactivateSelected = selected != section,
        ),
    )
}
