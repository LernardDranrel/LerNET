package app.lernet.ui.components

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.lernet.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A null list is being read. An empty list can be a valid result on a restricted device. */
internal data class ApplicationCatalogue<T>(
    val items: List<T>? = null,
    @param:StringRes @get:StringRes val issue: Int? = null,
)

@Composable
internal fun <T> rememberApplicationCatalogue(
    reload: Int,
    @StringRes onFailure: Int,
    read: (Context) -> List<T>,
): ApplicationCatalogue<T> {
    val context = LocalContext.current
    var snapshot by remember(context, reload) { mutableStateOf(ApplicationCatalogue<T>()) }
    LaunchedEffect(context, reload) {
        snapshot = try {
            ApplicationCatalogue(withContext(Dispatchers.IO) { read(context) })
        } catch (_: SecurityException) {
            currentCoroutineContext().ensureActive()
            ApplicationCatalogue(emptyList(), R.string.rule_apps_unavailable)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            ApplicationCatalogue(emptyList(), onFailure)
        }
    }
    return snapshot
}

/** Both the route picker and the VPN exclusions show the same package and fallback label. */
@Suppress("DEPRECATION")
internal fun <T> Context.applicationEntries(includeSelf: Boolean, entry: (ApplicationInfo, String) -> T): List<T> {
    val packages = packageManager
    return packages.getInstalledApplications(0)
        .filter { includeSelf || it.packageName != packageName }
        .distinctBy { it.packageName }
        .map { info ->
            val label = runCatching { info.loadLabel(packages).toString() }.getOrNull()
                ?.takeIf(String::isNotBlank) ?: info.packageName
            entry(info, label)
        }
}
