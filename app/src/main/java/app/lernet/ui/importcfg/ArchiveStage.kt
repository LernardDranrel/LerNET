package app.lernet.ui.importcfg

import app.lernet.config.transfer.ArchiveReview
import app.lernet.ui.expert.ExpertExportOffer

/** File handles and configuration secrets never go into the back stack or the saved instance state. */
internal sealed interface ArchiveStage {
    class Reading : ArchiveStage
    class Reviewing(val review: ArchiveReview, val expert: Boolean, val approval: ExpertExportOffer?) : ArchiveStage
    data object Saving : ArchiveStage
}
