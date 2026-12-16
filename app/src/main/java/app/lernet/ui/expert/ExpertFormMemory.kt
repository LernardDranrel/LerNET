package app.lernet.ui.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyRoutePreview
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** ViewModel-owned state. Secrets stay in memory, never in Android's saved-instance Bundle. */
internal class ExpertFormMemory(private val owner: CoroutineScope? = null) {
    // The form may leave composition on rotation after Room commits. Reattach
    // to the same result and never turn a second tap into a duplicate profile.
    val externalWrite = mutableStateOf<Deferred<String?>?>(null)

    fun saveExternal(scope: CoroutineScope, save: suspend () -> String?) {
        if (externalWrite.value != null) return
        externalWrite.value = (owner ?: scope).async {
            try {
                save()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "Сохранение не подтверждено. Проверьте конфиги перед повтором."
            }
        }
    }

    val passwords = mutableMapOf<String, MutableState<String>>()
    val preview = mutableStateOf<Pair<NetworkPolicy, PolicyRoutePreview>?>(null)
    var simulationInputs: SimulationRequest? = null

    /**
     * The Android saved-state registry receives only an opaque key. The retained ViewModel can
     * recover a large draft on rotation, while a different template or a new process cannot
     * resurrect a stale action. Slots are registered only when state is actually saved.
     */
    private class Field<T>(val value: MutableState<T>, val inputs: List<Any?>) {
        val id = UUID.randomUUID().toString()
    }
    private val saved = linkedMapOf<String, Field<*>>()

    @Composable
    fun <T> rememberField(vararg inputs: Any?, initial: () -> T): MutableState<T> {
        val saver = remember(this, *inputs) {
            Saver<Field<T>, String>(
                save = { field ->
                    saved.remove(field.id)
                    saved[field.id] = field
                    while (saved.size > 96) saved.remove(saved.keys.first())
                    field.id
                },
                restore = { id ->
                    @Suppress("UNCHECKED_CAST")
                    saved.remove(id)?.takeIf { it.inputs == inputs.toList() } as? Field<T>
                },
            )
        }
        return rememberSaveable(this, *inputs, saver = saver) {
            Field(mutableStateOf(initial()), inputs.toList())
        }.value
    }
}
