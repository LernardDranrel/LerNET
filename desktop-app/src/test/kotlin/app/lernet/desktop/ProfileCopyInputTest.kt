package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ProfileCopyInputTest : DesktopProfileFixture() {
    @Test fun openANewIndependentCopyWithoutChangingTheConnectionSource() {
        library(true).use { frame ->
            with(frame) {
                render()
                val oldAction = node("cfg-subscription-copy").config[SemanticsActions.OnClick].action!!
                click("cfg-subscription-copy")
                awaitReceipt()
                assertEquals(0, closed)
                val state = store.load()
                val copy = state.profiles.single { it.id != profile.id }
                assertNull(copy.groupId)
                assertNull(copy.subscriptionUrl)
                assertEquals(profile.id, state.selectedProfileId)
                assertTrue(node("cfg-subscription-copy").config.contains(SemanticsProperties.Disabled))
                oldAction.invoke()
                render()
                assertEquals(2, store.load().profiles.size)
                capture("provider-copy-150")
                click("message_action")
                assertNull(tagged("cfg-subscription-copy"))
                set("profile_name", "Свой выход")
                click("profile_save")
                val result = store.load()
                assertEquals(1, closed)
                assertEquals(profile.id, result.selectedProfileId)
                assertEquals(profile, result.profiles.single { it.id == profile.id })
                assertEquals(copy.copy(name = "Свой выход"), result.profiles.single { it.id == copy.id })
                assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            }
        }
    }

    @Test fun aCommittedCopyIsAvailableEvenBeforeTheParentLibraryRedraws(): Unit = library(true).use { frame ->
        with(frame) {
            holdLibrary()
            click("cfg-subscription-copy")
            awaitReceipt()
            assertEquals(2, store.load().profiles.size)
            assertFalse(
                nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                    .any { "Копия больше недоступна" in it.text }
            )
            node("message_action")
        }
    }

    @Test fun aDelayedCloseCannotDismissTheNextReceipt(): Unit = library(true).use { frame ->
        with(frame) {
            render()
            click("cfg-subscription-copy")
            awaitReceipt()
            val oldClose = node("message_close").config[SemanticsActions.OnClick].action!!
            click("message_close")
            click("cfg-subscription-copy")
            awaitReceipt()
            assertEquals(3, store.load().profiles.size)
            oldClose.invoke()
            render()
            node("message_action")
        }
    }

    @Test fun oldReceiptCannotReplaceANewDraftOrCreateExtraCopies() {
        library(true).use { frame ->
            with(frame) {
                render()
                click("cfg-subscription-copy")
                awaitReceipt()
                val oldOpen = node("message_action").config[SemanticsActions.OnClick].action!!
                click("message_close")
                assertNull(tagged("message_action"))
                oldOpen.invoke()
                render()
                node("cfg-subscription-copy")
                choose(2)
                oldOpen.invoke()
                render()
                click("profile_save")
                val result = store.load()
                assertEquals(2, result.profiles.size)
                assertEquals(profile.copy(selectedOutboundId = "o2"), result.profiles.single { it.id == profile.id })
            }
        }
    }

    @Test fun theProviderKeepsItsRowsAndCredentialsAndOnlyTheLocalChoiceChanges() {
        library(true).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("profile_open_profile-edit"))
                assertNull(tagged("profile_save"))
                choose(120)
                capture("provider-pending-150")
                assertTrue(node("cfg-subscription-copy").config.contains(SemanticsProperties.Disabled))
                click("profile_save")
                assertEquals(1, closed)
                val saved = store.load().profiles.single()
                assertEquals(profile.copy(selectedOutboundId = "o120"), saved)
                assertNull(controller.library.duplicateReviewedProfile(profile))
                assertEquals(1, store.load().profiles.size)
                val newId = requireNotNull(controller.library.duplicateReviewedProfile(saved))
                val copy = store.load().profiles.single { it.id != profile.id }
                assertEquals(newId, copy.id)
                assertNull(copy.subscriptionUrl)
                assertEquals(saved.selectedOutbound!!.singBoxJson, copy.selectedOutbound!!.singBoxJson)
            }
        }
    }
}
