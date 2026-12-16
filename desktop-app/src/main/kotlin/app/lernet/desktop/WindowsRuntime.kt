package app.lernet.desktop

import java.nio.file.Path
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Native process controls. The default diagnostics reader belongs to this API instance. */
internal class WindowsRuntime(
    val coreApi: LocalCoreApi = LocalCoreApi(),
    val readDiagnostics: () -> CoreDiagnostics = coreApi::poll,
    val coreExecutable: (Path) -> Path = BundledCore::install,
    val stopDispatcher: CoroutineDispatcher = Dispatchers.IO,
)
