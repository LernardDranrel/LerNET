package app.lernet.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentPlate

/** Keep the queue, action and accessibility timing of SnackbarHost. A receipt can always be put away. */
@Composable
internal fun InstrumentMessages(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(hostState, modifier) { item ->
        Row(
            Modifier.padding(7.dp).widthIn(max = 540.dp).fillMaxWidth().instrumentPlate()
                .testTag("message_panel").padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    item.visuals.message, Modifier.heightIn(max = 118.dp).verticalScroll(rememberScrollState()),
                    color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium
                )
                item.visuals.actionLabel?.let { label ->
                    InstrumentAuxKey(
                        item::performAction,
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("message_action")
                    ) { Text(label) }
                }
            }
            InstrumentIconKey(item::dismiss, Modifier.size(44.dp).testTag("message_close")) {
                KeyIcon(KeyGlyph.Close, Modifier.size(18.dp), description = stringResource(R.string.dismiss))
            }
        }
    }
}
