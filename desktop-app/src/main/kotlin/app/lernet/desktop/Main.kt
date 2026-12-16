package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.application
import app.lernet.config.parse.ImportCoordinator
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.text.UserText
import java.nio.file.Path
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

internal val APP_VERSION: String = AppVersionResource::class.java.getResourceAsStream("/lernet-version.txt")
    ?.bufferedReader()?.use { it.readText().trim() }?.takeIf { it.isNotBlank() } ?: "dev"
private object AppVersionResource

fun main(args: Array<String>) {
    val startupCheck = args.firstOrNull { it.startsWith("--verify-startup=") }?.substringAfter('=')
    if (startupCheck != null) {
        verifyDesktopStartup(Path.of(startupCheck)) { store, ready ->
            desktopApplication(ready, null, store = store)
        }
        return
    }
    // Started by «Запускать при входе в систему»: open in the tray and bring back a VPN that was left on.
    val autostart = WindowsAutostart.ARGUMENT in args
    val instance = try {
        DesktopInstance.open(
            WindowsWindowActivation.directory(), APP_VERSION, autostart,
            args.firstOrNull { it.startsWith("--after-process=") }?.substringAfter('=')?.toLongOrNull(),
            WindowsWindowActivation::allowForeground
        )
    } catch (failure: Exception) {
        System.err.println("LerNET $APP_VERSION: ${failure.message}")
        if (!autostart) {
            JOptionPane.showMessageDialog(
                null,
                "Не удалось открыть окно LerNET $APP_VERSION.\n${failure.localizedMessage}", "LerNET", JOptionPane.ERROR_MESSAGE
            )
        }
        return
    } ?: return
    instance.use { launchDesktop(it, autostart) }
}

private fun launchDesktop(instance: DesktopInstance, autostart: Boolean) {
    val store = DesktopStore()
    val access = store.inspect()
    if (access !is LibraryAccess.Open) {
        // Never resume a previous VPN, refresh subscriptions, request UAC or change sign-in from unreadable settings.
        desktopApplication(null, null, false, instance, store, access)
        return
    }
    var startupFallbackMessage: String? = null
    if (System.getProperty("os.name").startsWith("Windows")) {
        val saved = access.saved
        if (autostart && !saved.autostart) return
        val request = if (autostart) {
            DesktopSessionMarks(store.workDirectory()).signIn(saved, automatic = true)
        } else {
            SignInResume.NONE
        }
        if (request.needsElevation(saved, WindowsElevation.isElevated, autostart)) {
            val elevation = WindowsElevation.relaunchAsAdministrator(if (autostart) WindowsAutostart.ARGUMENT else null)
            if (elevation.isSuccess) return
            startupFallbackMessage = "Не удалось запустить VPN от имени администратора. Доступен локальный прокси: " +
                (
                    elevation.exceptionOrNull()?.let { UserText.of(it, "запрос прав отменён") }
                        ?: "запрос прав отменён"
                    )
        }
    }
    desktopApplication(null, startupFallbackMessage, autostart, instance, store, access)
}

private fun desktopApplication(
    startupCheck: (() -> Unit)?,
    startupFallbackMessage: String?,
    autostart: Boolean = false,
    instance: DesktopInstance? = null,
    store: DesktopStore = DesktopStore(),
    initial: LibraryAccess = store.inspect()
) = application(exitProcessOnExit = startupCheck == null) {
    var access by remember { mutableStateOf(initial) }
    val opened = access as? LibraryAccess.Open
    if (opened == null) {
        if (startupCheck == null) {
            DesktopRecoveryWindow(store, access, instance, { access = it }, ::exitApplication)
        } else {
            LaunchedEffect(Unit) {
                exitApplication()
            }
        }
        return@application
    }
    val runtime = remember { desktopRuntime(store, opened, startupCheck, startupFallbackMessage, autostart) }
    val session = rememberWindowSession(
        runtime.controller, runtime.expert, startupCheck, autostart, startupFallbackMessage, runtime.close, ::exitApplication,
    )
    session.InstallShutdownHook()
    DesktopWindows(session, autostart, instance)
}

private class DesktopRuntime(val controller: DesktopController, val expert: DesktopExpertController?) {
    val close = DesktopSessionClose(controller.subscriptions::stop, { expert?.close() }, controller::close)
}

private fun desktopRuntime(
    store: DesktopStore,
    opened: LibraryAccess.Open,
    startupCheck: (() -> Unit)?,
    startupFallbackMessage: String?,
    autostart: Boolean,
): DesktopRuntime {
    val controller = if (startupCheck == null) {
        DesktopController(store, initialLibrary = opened)
    } else {
        offlineController(store, opened)
    }
    startupFallbackMessage?.let(controller::showMessage)
    if (startupCheck == null) controller.settings.syncAutostart()
    val expert = if (startupCheck == null) {
        DesktopExpertController(controller).also { expert ->
            val resume = controller.sessionMarks.signIn(
                controller.state.value.saved, autostart, permissionReady = startupFallbackMessage == null,
            )
            when (resume) {
                SignInResume.EXPERT -> expert.resumeAtSignIn()
                SignInResume.VPN -> controller.resumeAtSignIn()
                SignInResume.REVIEW_EXPERT -> controller.reportResume(ResumeIssue.SCHEME)
                SignInResume.REVIEW_VPN -> controller.reportResume(ResumeIssue.UNVERIFIED)
                SignInResume.NONE -> Unit
            }
            controller.subscriptions.start(restoringAtLaunch = resume != SignInResume.NONE)
        }
    } else {
        null
    }
    return DesktopRuntime(controller, expert)
}

private fun offlineController(store: DesktopStore, opened: LibraryAccess.Open) =
    DesktopController(
        store,
        simpleGuard = SimpleTunnelGuard(
            { error("Offline startup check") }, { null }, { null }
        ),
        runtime = WindowsRuntime(
            readDiagnostics = { CoreDiagnostics() },
            coreExecutable = { error("Offline startup check") },
        ),
        checks = WindowsLinkChecks(
            measureTunnel = { _, _, _ -> error("Offline startup check") },
            networkSignature = { "" },
            physicalConnected = { false },
        ),
        importer = ImportCoordinator { _, _ -> error("Offline startup check") },
        initialLibrary = opened,
    )

@Composable
private fun DesktopWindowSession.InstallShutdownHook() {
    DisposableEffect(controller, expert) {
        val hook = Thread({ closeController() }, "LerNET-shutdown")
        Runtime.getRuntime().addShutdownHook(hook)
        val listener = if (startupCheck == null) {
            WindowsUpdateShutdown.listen {
                SwingUtilities.invokeLater {
                    closeController()
                    exitApplication()
                }
            }
        } else {
            null
        }
        onDispose {
            listener?.close()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
            closeController()
        }
    }
}
