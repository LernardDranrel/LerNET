package app.lernet.ui.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.instrumentRail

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
    InstrumentTabs(ExpertBottomSections, selected, titles::getValue, onSection,
        Modifier.fillMaxWidth().instrumentRail().navigationBarsPadding().padding(vertical = 3.dp)
            .testTag("expert_bottom_menu").semantics { contentDescription = description },
        tag = { "expert_tab_" + it.name.lowercase() }, accessibilityTitle = titles::getValue,
        reactivateSelected = selected != section)
}
