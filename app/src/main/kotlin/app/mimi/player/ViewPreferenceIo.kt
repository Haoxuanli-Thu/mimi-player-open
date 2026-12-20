package app.mimi.player

import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** Preserve the order of durable view choices made from either client. */
internal object ViewPreferenceIo {
    @JvmField val executor: Executor = Dispatchers.IO.limitedParallelism(1).asExecutor()
}
