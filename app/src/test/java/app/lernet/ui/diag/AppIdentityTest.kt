package app.lernet.ui.diag

import app.lernet.vpn.LiveConnMapper
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppIdentityTest {
    @Test fun anUnrelatedLauncherCannotReplaceTheUidOwner() {
        val face = AppIdentity.resolve(
            uid = 10_099, pid = 82, packagesForUid = listOf("org.offline.player"),
            processPackages = listOf("org.unrelated.browser"),
            hasLauncher = { it == "org.unrelated.browser" }, labelForPackage = { it },
        )
        assertThat(face).isEqualTo(AppFace.Installed("org.offline.player", "org.offline.player"))
        val hidden = AppIdentity.resolve(
            uid = 10_099, pid = 82, packagesForUid = listOf("org.offline.player"),
            processPackages = listOf("org.unrelated.browser"), hasLauncher = { true },
            labelForPackage = { it.takeUnless { pkg -> pkg == "org.offline.player" } },
        )
        assertThat(hidden).isEqualTo(AppFace.Uid(10_099))
    }

    @Test fun processEvidenceBreaksATieInsideTheSameUid() {
        val face = AppIdentity.resolve(
            uid = 10_099, pid = 82, packagesForUid = listOf("org.phone.home", "org.phone.reader"),
            processPackages = listOf("org.phone.reader:book"), hasLauncher = { true }, labelForPackage = { it },
        )
        assertThat(face).isEqualTo(AppFace.Installed("org.phone.reader", "org.phone.reader"))
    }

    @Test
    fun uidPackagesWinAndADomainIsNotAnInput() {
        val face = AppIdentity.resolve(
            uid = 10380,
            pid = 440,
            packagesForUid = listOf("ru.yandex.music"),
            hasLauncher = { true },
            labelForPackage = { pkg -> if (pkg == "ru.yandex.music") "Яндекс Музыка" else null },
        )
        assertThat(face).isEqualTo(AppFace.Installed("Яндекс Музыка", "ru.yandex.music"))
    }

    @Test
    fun sharedUidPresentsLauncherFirstWithoutAttributingTrafficToIt() {
        val face = AppIdentity.resolve(
            uid = 10380,
            pid = 12,
            packagesForUid = listOf("com.google.android.gms", "ru.yandex.music"),
            hasLauncher = { it == "ru.yandex.music" },
            labelForPackage = { pkg ->
                when (pkg) {
                    "com.google.android.gms" -> "Google Play services"
                    "ru.yandex.music" -> "Яндекс Музыка"
                    else -> null
                }
            },
        )
        assertThat(face).isEqualTo(
            AppFace.Shared(
                10380,
                listOf(
                    AppFace.Installed("Яндекс Музыка", "ru.yandex.music"),
                    AppFace.Installed("Google Play services", "com.google.android.gms"),
                )
            )
        )
    }

    @Test fun noEvidenceIsDistinctFromSystemTraffic() {
        for (uid in listOf(null, -1)) {
            assertThat(
                AppIdentity.resolve(
                    uid, null, emptyList(), hasLauncher = { false },
                    labelForPackage = { null }
                )
            ).isEqualTo(AppFace.Unknown)
        }
        assertThat(AppIdentity.unresolved(null, 123)).isEqualTo(AppFace.Pid(123))
        assertThat(AppIdentity.unresolved(1000, null)).isEqualTo(AppFace.System)
    }

    @Test fun packageOrderFromTheVpnNeverSelectsAnOwner() {
        val packages = listOf("org.offline.player", "org.offline.reader")
        val mapper = LiveConnMapper
        assertThat(mapper.ownerHint(packages, null)).isEqualTo("?")
        assertThat(mapper.ownerHint(packages.reversed(), "org.offline.reader")).isEqualTo("org.offline.reader")
        assertThat(mapper.ownerHint(packages.take(1), null)).isEqualTo("org.offline.player")
    }

    @Test
    fun aSharedSystemUidStaysSystem() {
        val face = AppIdentity.resolve(
            uid = 1000,
            pid = 88,
            packagesForUid = listOf("android", "com.android.systemui"),
            hasLauncher = { false },
            labelForPackage = { it },
        )
        assertThat(face).isEqualTo(AppFace.System)
    }

    @Test
    fun oneSystemPackageKeepsItsLabel() {
        val face = AppIdentity.resolve(
            uid = 1000,
            pid = 4,
            packagesForUid = listOf("com.android.settings"),
            hasLauncher = { true },
            labelForPackage = { "Настройки" },
        )
        assertThat(face).isEqualTo(AppFace.Installed("Настройки", "com.android.settings"))
    }

    @Test
    fun processPackageFromLibboxLabelsWhenUidLookupIsEmpty() {
        val face = AppIdentity.resolve(
            uid = 10352,
            pid = 12,
            packagesForUid = emptyList(),
            processPackages = listOf("ru.yandex.music"),
            hasLauncher = { true },
            labelForPackage = { pkg -> if (pkg == "ru.yandex.music") "Яндекс Музыка" else null },
        )
        assertThat(face).isEqualTo(AppFace.Installed("Яндекс Музыка", "ru.yandex.music"))
    }

    @Test
    fun packageTokensTakePackagesFromProcessPathsNotHosts() {
        assertThat(AppIdentity.packageTokens("/data/app/~~x==/ru.yandex.music-AbCd/base.apk"))
            .contains("ru.yandex.music")
        assertThat(AppIdentity.packageTokens("ynison.music.yandex.net")).isEmpty()
        assertThat(AppIdentity.packageTokens("ru.yandex.music")).containsExactly("ru.yandex.music")
    }

    @Test
    fun aHiddenPackageStaysTheUid() {
        val face = AppIdentity.resolve(
            uid = 10352,
            pid = 12,
            packagesForUid = emptyList(),
            hasLauncher = { false },
            labelForPackage = { null },
        )
        assertThat(face).isEqualTo(AppFace.Uid(10352))
    }
}
