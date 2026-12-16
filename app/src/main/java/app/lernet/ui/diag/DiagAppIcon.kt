package app.lernet.ui.diag

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.lernet.R
import app.lernet.engine.live.LiveConn
import app.lernet.ui.icons.LerNetSymbols
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class JournalOwner(val uid: Int?, val pid: Long?, val process: String) {
    companion object {
        // With a known UID, a change of PID cannot alter the package list or the fallback label.
        fun of(row: LiveConn): JournalOwner = JournalOwner(row.uid, row.pid.takeIf { row.uid == null }, row.app)
    }
}

/** Cache identities, never requests. Resolve only distinct owners and keep Binder calls off the UI thread. */
internal class JournalOwners(private val lookup: (JournalOwner) -> AppFace) {
    private val cache = LruCache<JournalOwner, AppFace>(160)

    suspend fun resolve(sources: Set<JournalOwner>) = withContext(Dispatchers.IO) {
        sources.associateWith { key ->
            ensureActive()
            cache.get(key) ?: lookup(key).also { cache.put(key, it) }
        }
    }
}

internal class JournalFaces(private val resolved: Map<JournalOwner, AppFace>, val ready: Boolean) {
    fun face(row: LiveConn) = resolved[JournalOwner.of(row)] ?: AppIdentity.unresolved(row.uid, row.pid)
}

@Composable
internal fun rememberJournalFaces(rows: List<LiveConn>, pinned: LiveConn?): JournalFaces {
    val packages = LocalContext.current.packageManager
    var revision by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val owners = remember(packages, LocalConfiguration.current, revision) {
        JournalOwners { resolveAppFace(packages, it.uid, it.pid, it.process) }
    }
    val sources = remember(rows, pinned) {
        buildSet {
            pinned?.let { add(JournalOwner.of(it)) }
            rows.forEach { add(JournalOwner.of(it)) }
        }
    }
    val resolved by key(owners) {
        produceState(emptyMap<JournalOwner, AppFace>(), sources) { value = owners.resolve(sources) }
    }
    return remember(resolved, sources) { JournalFaces(resolved, resolved.keys.containsAll(sources)) }
}

/** Resolve one title and icon for every presentation of the same request, for search and filters in the journal. */
internal fun resolveAppFace(packages: PackageManager, uid: Int?, pid: Long?, processApp: String?): AppFace =
    AppIdentity.resolve(
        uid = uid,
        pid = pid,
        packagesForUid = packagesFor(packages, uid),
        processPackages = listOfNotNull(processApp),
        hasLauncher = { pkg -> launcherVisible(packages, pkg) },
        labelForPackage = { pkg -> applicationLabelOrNull(packages, pkg) },
    )

@Composable
internal fun DiagAppIcon(face: AppFace) {
    FaceIcon(face)
}

@Composable
private fun FaceIcon(face: AppFace) {
    when (face) {
        is AppFace.Installed -> InstalledIcon(face.packageName)
        AppFace.System -> Icon(
            LerNetSymbols.settings(),
            contentDescription = stringResource(R.string.diag_system),
            modifier = Modifier.size(40.dp),
        )
        AppFace.Unknown, is AppFace.Shared, is AppFace.Uid, is AppFace.Pid -> MarkerIcon()
    }
}

@Composable
private fun InstalledIcon(packageName: String) {
    val context = LocalContext.current
    val bitmap by key(packageName, context.packageManager, LocalConfiguration.current) {
        produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) { loadIcon(context.packageManager, packageName) }
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
        )
    } else {
        MarkerIcon()
    }
}

@Composable
private fun MarkerIcon() {
    Icon(
        LerNetSymbols.info(),
        contentDescription = null,
        modifier = Modifier.size(40.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun PidLine(pid: Long) {
    Text(
        stringResource(R.string.diag_pid, pid.toString()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal fun applicationLabelOrNull(packages: PackageManager, pkg: String): String? {
    if (!pkg.contains('.')) return null
    return runCatching {
        val info = packages.getApplicationInfo(pkg, 0)
        packages.getApplicationLabel(info).toString().trim().ifBlank { null }
    }.getOrNull()
}

private fun packagesFor(packages: PackageManager, uid: Int?): List<String> {
    if (uid == null) return emptyList()
    return runCatching { packages.getPackagesForUid(uid)?.toList().orEmpty() }.getOrDefault(emptyList())
}

private fun launcherVisible(packages: PackageManager, pkg: String): Boolean {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
    val found = runCatching { packages.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY) }
    return found.getOrDefault(emptyList()).isNotEmpty()
}

private fun loadIcon(packages: PackageManager, packageName: String): Bitmap? {
    if (!packageName.contains('.')) return null
    return runCatching {
        packages.getApplicationIcon(packageName).toBitmap(width = 96, height = 96)
    }.getOrNull()
}
