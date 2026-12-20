package app.mimi.player.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest

/** Replacing the channel discards undelivered events when a privacy ticket is revoked. */
internal class ScopeEvents<T>(private val capacity: Int) {
    private fun channel() =
        MutableSharedFlow<T>(
            extraBufferCapacity = capacity,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    private val current = MutableStateFlow(channel())
    @OptIn(ExperimentalCoroutinesApi::class)
    val events: Flow<T> =
        current.flatMapLatest { stream -> stream.filter { current.value === stream } }.buffer(0)

    fun reset() {
        current.value = channel()
    }

    fun tryEmit(value: T) = current.value.tryEmit(value)
}
