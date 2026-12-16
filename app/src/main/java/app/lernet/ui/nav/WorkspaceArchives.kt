package app.lernet.ui.nav

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.R
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.home.LibraryExportOffer
import app.lernet.ui.importcfg.ArchiveStage
import app.lernet.ui.launchSystemActivity
import kotlinx.coroutines.launch

/** SAF launchers stay above the current page. The offer itself stays in memory because it contains the reviewed inventory. */
internal class WorkspaceArchives(
    val restore: () -> Unit,
    val export: (String?) -> Unit,
)

@Composable
internal fun AppWorkspace.rememberArchives(): WorkspaceArchives {
    val scope = rememberCoroutineScope()
    val pickerMissing = stringResource(R.string.expert_picker_missing)
    var exportRequest by remember { mutableStateOf<LibraryExportOffer?>(null) }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        homeViewModel.archives.finishExport(uri)
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) homeViewModel.archives.importTransfer(uri)
    }
    fun restoreArchive() {
        if (!launchSystemActivity { importFile.launch(arrayOf("*/*")) }) {
            val host = drawer.messages
            scope.launch { host.showSnackbar(pickerMissing) }
        }
    }
    val archiveStage by homeViewModel.archives.stage.collectAsStateWithLifecycle()
    when (val offer = archiveStage) {
        is ArchiveStage.Reviewing -> ArchiveReviewDialog(offer.review, offer.expert, {
            homeViewModel.archives.dismissArchive(offer)
        }) { links, replace ->
            homeViewModel.archives.acceptArchive(offer, links, replace)
        }
        is ArchiveStage.Reading, ArchiveStage.Saving -> {
            val reading = offer is ArchiveStage.Reading
            InstrumentDialog(
                onDismissRequest = { homeViewModel.archives.dismissArchive(offer) },
                title = { Text(stringResource(if (reading) R.string.archive_reading else R.string.archive_saving)) },
                text = { LinearProgressIndicator() },
                confirmButton = {
                    if (reading) {
                        InstrumentAuxKey({ homeViewModel.archives.dismissArchive(offer) }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                },
            )
        }
        null -> Unit
    }
    exportRequest?.let { offer ->
        ArchiveExportDialog(offer.contents, { exportRequest = null }) { options ->
            exportRequest = null
            homeViewModel.archives.beginExport(offer, options) { name -> exportFile.launch(name) }
        }
    }
    return WorkspaceArchives(::restoreArchive) { folder ->
        exportRequest = homeViewModel.archives.offerExport(folder, homeState)
    }
}
