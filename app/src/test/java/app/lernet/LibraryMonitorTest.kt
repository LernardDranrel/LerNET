package app.lernet

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryMonitorTest {
    @Test fun failedOpenDoesNotPublishAnEmptyLibraryOrRetryAnUnrelatedWrite() = runTest {
        val clicks = MutableStateFlow(0L)
        val reads = mutableListOf<LibraryRead<String>>()
        var attempts = 0
        var diagnostics = 0
        val job = launch {
            watchLibraryData(clicks, { diagnostics++ }) {
                if (++attempts < 3) throw IOException("could not open")
                flowOf("original")
            }.toList(reads)
        }
        runCurrent()
        assertThat(reads.single().failed).isTrue()
        assertThat(reads.single().latest).isNull()
        repeat(2) {
            clicks.value++
            runCurrent()
        }
        job.join()
        assertThat(diagnostics).isEqualTo(2)
        assertThat(reads.map { it.pending }).containsExactly(false, true, false, true, false).inOrder()
        assertThat(reads.mapNotNull { it.current }).containsExactly("original")
        assertThat(reads.last().toString()).doesNotContain("original")
    }

    @Test fun lateFailureKeepsTheDraftMountedButConsumersMustWaitForANewRevision() = runTest {
        val retries = MutableStateFlow(0L)
        val after = CompletableDeferred<String>()
        val broken = CompletableDeferred<Unit>()
        var attempts = 0
        val reads = mutableListOf<LibraryRead<String>>()
        val job = launch {
            watchLibraryData<String>(retries, {}) {
                flow {
                    if (attempts++ == 0) {
                        emit("initial")
                        broken.await()
                        throw IOException("private address")
                    }
                    emit(after.await())
                }
            }.toList(reads)
        }
        runCurrent()
        retries.value++ // A click before this failure cannot acknowledge it.
        broken.complete(Unit)
        runCurrent()
        assertThat(attempts).isEqualTo(1)
        assertThat(reads.last().failed).isTrue()
        assertThat(reads.last().latest).isEqualTo("initial")
        assertThat(reads.last().current).isNull()
        retries.value++
        runCurrent()
        assertThat(reads.last().pending).isTrue()
        assertThat(reads.last().latest).isEqualTo("initial")
        assertThat(reads.last().current).isNull()
        after.complete("new")
        job.join()
        assertThat(reads.mapNotNull { it.current }).containsExactly("initial", "new").inOrder()
    }

    @Test fun cancellingAnObserverNeverShowsTheRetryScreen() = runTest {
        var diagnosed = false
        val source: () -> Flow<String> = { throw CancellationException() }
        val job = launch {
            watchLibraryData(MutableStateFlow(0L), { diagnosed = true }, source = source).collect { error("unexpected") }
        }
        job.join()
        assertThat(job.isCancelled).isTrue()
        assertThat(diagnosed).isFalse()
    }
}
