package app.lernet.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.ui.controls.CassetteActions
import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.CassetteDetails
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LocalCassetteActions
import app.lernet.ui.controls.RemoveProfileDialog
import app.lernet.ui.controls.ShelfOrder
import app.lernet.ui.controls.libraryObjectSurface
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.LerNetOk

/** Attributes and commands for one library member, regardless of which shelf contains it. */
internal class DrawerProfile(
    private val scope: DrawerScope,
    private val profile: Profile,
    private val group: Group?,
    private val siblings: List<String>,
) {
    private val actions = scope.actions
    private val displayName = scope.names.profiles.getValue(profile.id)
    private val assignedCountry = group?.connection?.countries?.get(profile.id)
    private val folderId = group?.id
    private val location = folderId?.let { scope.names.folders.getValue(it) } ?: "Без папки"
    private val rules = scope.catalog.personalRules[profile.id].orEmpty()
    private val selected = !actions.managementOnly && scope.catalog.activeFolderId == null && profile.id == scope.catalog.activeProfileId
    private val probe = scope.catalog.probes[profile.id]
    private val moving get() = scope.dialogs.movingId == profile.id

    @Composable
    fun Render(dragging: Boolean, onBounds: (Rect) -> Unit) {
        var menu by rememberSaveable(profile.id) { mutableStateOf(false) }
        Surface(
            color = Color.Transparent,
            modifier = Modifier.fillMaxWidth()
                .onGloballyPositioned { onBounds(it.boundsInRoot()) }
                .graphicsLayer { alpha = if (dragging) 0.28f else 1f },
        ) {
            val check = probe?.let {
                ConfigCheckWords.line(
                    checking = it.running, budgetWaitMs = it.budgetWaitMs,
                    serverOk = it.reachable == true, serverMs = it.tcpMs, serverChecked = it.reachable != null && !it.running,
                    tunnelMs = it.tunnelMs, tunnelFailed = it.tunnelChecked && it.tunnelMs == null
                )
            }
            ProfileActionBlock(check) {
                if (!scope.choosingSource && scope.dialogs.movingId == null) {
                    ProfileOverflow(check?.text, menu) {
                        if (it) scope.search.dismissInput()
                        menu = it
                    }
                }
            }
        }
    }

    @Composable
    private fun ProfileActionBlock(check: ConfigCheckWords.Line?, trailing: @Composable () -> Unit) {
        LibraryObjectRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("library_profile_" + profile.id)
                .clickable { scope.activateProfile(profile.id, group) }
                .heightIn(min = LerNetDimens.buttonMinHeight),
            headlineContent = {
                Text(displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            supportingContent = {
                // The same words as the narrow Windows column (shared ConfigCheckWords), without protocol names.
                val line = if (moving) {
                    ConfigCheckWords.Line(
                        stringResource(R.string.drawer_move_selected),
                        ConfigCheckWords.Tone.NEUTRAL
                    )
                } else {
                    check
                }
                LibraryProfileDetails(profile.name, assignedCountry, profile.selectedOutbound()?.singBoxJson) {
                    line?.let {
                        CompactLabel(
                            it.text, it.compactText,
                            color = when (it.tone) {
                                ConfigCheckWords.Tone.OK -> LerNetOk
                                ConfigCheckWords.Tone.BAD -> MaterialTheme.colorScheme.error
                                ConfigCheckWords.Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = if (probe?.budgetWaitMs != null || moving) 2 else 1,
                        )
                    }
                }
            },
            leadingContent = {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    LibraryMediaGlyph(folder = false)
                }
            },
            trailingContent = trailing,
            selected = selected, highlighted = moving,
        )
    }

    private fun order(): ShelfOrder {
        val index = siblings.indexOf(profile.id)
        return ShelfOrder(
            earlier = if (index > 0) ({ actions.profiles.onMoveProfile(profile.id, folderId, index - 1) }) else null,
            later = if (index in 0 until siblings.lastIndex) {
                { actions.profiles.onMoveProfile(profile.id, folderId, index + 1) }
            } else {
                null
            },
        )
    }

    @Composable
    private fun ProfileOverflow(measurement: String?, expanded: Boolean, onExpanded: (Boolean) -> Unit) {
        InstrumentIconKey(onClick = { onExpanded(true) }, modifier = Modifier.testTag("library_manage_" + profile.id)) {
            KeyIcon(KeyGlyph.MoreVertical, description = stringResource(R.string.more))
        }
        var deleting by remember(profile, folderId, rules) { mutableStateOf(false) }
        if (deleting) {
            RemoveProfileDialog(
                displayName, rules.size, folderId != null,
                { deleting = false }, {
                    deleting = false
                    actions.profiles.onDelete(ProfileRemoval(profile, folderId, rules))
                }
            )
        }
        if (!expanded) return
        val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
        CassetteBench(
            CassetteDetails(
                profile.name,
                profile.selectedOutbound()?.type?.uppercase() ?: "Конфиг",
                location,
                measurement ?: "Нет измерения",
                probe?.running == true,
                displayName = displayName,
            ),
            CassetteActions(
                close = { onExpanded(false) },
                probe = { actions.onProbe(listOf(profile.id)) },
                copy = { actions.profiles.onDuplicate(profile) },
                open = { actions.profiles.onConfig(profile.id) },
                compare = if (scope.profiles.size > 1) ({ scope.dialogs.comparing = profile.id }) else null,
                select = if (actions.managementOnly || selected) null else ({ actions.openProfile(profile.id) }),
                local = if (owned) {
                    null
                } else {
                    LocalCassetteActions(
                        rules = { actions.profiles.onRoutes(profile.id) },
                        rename = { name -> actions.profiles.onRename(profile.id, name) },
                        move = { scope.dialogs.chooseFolderFor = profile.id },
                        remove = { deleting = true },
                        order = order(),
                    )
                },
            ),
        )
    }
}

@Composable
internal fun LibraryObjectRow(
    modifier: Modifier,
    selected: Boolean,
    highlighted: Boolean,
    headlineContent: @Composable () -> Unit,
    supportingContent: @Composable () -> Unit,
    leadingContent: @Composable () -> Unit,
    trailingContent: @Composable () -> Unit
) {
    Row(
        modifier.padding(horizontal = 8.dp, vertical = 2.dp).libraryObjectSurface(selected, lifted = highlighted).heightIn(min = 48.dp)
            .padding(start = 9.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        leadingContent()
        Column(Modifier.weight(1f)) {
            ProvideTextStyle(MaterialTheme.typography.titleSmall, headlineContent)
            CompositionLocalProvider(LocalContentColor provides LightGuide.muted) {
                ProvideTextStyle(MaterialTheme.typography.bodySmall, supportingContent)
            }
        }
        trailingContent()
    }
}
