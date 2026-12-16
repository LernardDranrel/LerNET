package app.lernet

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LibraryStorageTest {
    private val cases get() = LibraryStorageCases(ApplicationProvider.getApplicationContext())

    @Test fun theFirstGeoRuleInstallsExactlyTheBundledSets() = cases.checkLocalRuleSets()

    @Test fun upgradeFromTwo() = runBlocking { cases.checkUpgrade() }

    @Test fun noImplicitDowngrade() = runBlocking { cases.checkUnknownVersion() }

    @Test fun corruptLibraryIsPreserved() = runBlocking { cases.checkDamagedFile() }
}
