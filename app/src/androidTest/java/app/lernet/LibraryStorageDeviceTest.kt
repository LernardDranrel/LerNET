package app.lernet

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

class LibraryStorageDeviceTest {
    private fun guest(): LerNetApp {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedTun") == "LerNetReview33")
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
        return InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LerNetApp
    }

    private fun cases() = LibraryStorageCases(guest())

    @Test fun rapidExceptionsSurviveBackAndACompletelyFreshDataStoreRead() = runBlocking {
        SettingsStorageCase(guest()).run()
    }

    @Test fun theFirstGeoRuleInstallsExactlyTheBundledSets() = cases().checkLocalRuleSets()

    @Test fun upgradeFromTwo() = runBlocking { cases().checkUpgrade() }

    @Test fun noImplicitDowngrade() = runBlocking { cases().checkUnknownVersion() }

    @Test fun corruptLibraryIsPreserved() = runBlocking { cases().checkDamagedFile() }
}
