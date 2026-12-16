package app.lernet.desktop.observation

import app.lernet.desktop.writeSelectedFile
import app.lernet.engine.net.observation.NetworkReportFile
import java.nio.file.Path

/** Keep any previous file intact until a complete new report is ready. */
internal fun writeObservationReport(path: Path, report: NetworkReportFile.Prepared) {
    writeSelectedFile(path, report::writeTo)
}
