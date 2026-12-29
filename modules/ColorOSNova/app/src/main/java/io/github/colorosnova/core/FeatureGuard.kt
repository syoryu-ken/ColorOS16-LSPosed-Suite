package io.github.colorosnova.core

/**
 * Isolates each subsystem's hook installation and initialization so a failure in any single
 * feature (e.g. an OEM class rename in LockZen) can NEVER prevent any other feature from loading.
 */
class FeatureGuard(
    private val featureName: String,
    private val onInfo: (String) -> Unit = { msg -> NovaLog.i(featureName, msg) },
    private val onError: (String, Throwable) -> Unit = { msg, t -> NovaLog.e(featureName, msg, t) }
) {
    sealed class Outcome<out T> {
        data class Success<T>(val value: T) : Outcome<T>()
        data class Failure(val feature: String, val error: Throwable) : Outcome<Nothing>()
    }

    fun <T> execute(action: () -> T): Outcome<T> {
        return try {
            val value = action()
            onInfo("Subsystem initialized cleanly")
            Outcome.Success(value)
        } catch (t: Throwable) {
            onError("Isolated failure during initialization (other subsystems unaffected)", t)
            Outcome.Failure(featureName, t)
        }
    }

    companion object {
        inline fun runIsolated(
            featureName: String,
            crossinline action: () -> Unit
        ): Boolean {
            return when (FeatureGuard(featureName).execute { action() }) {
                is Outcome.Success -> true
                is Outcome.Failure -> false
            }
        }
    }
}
