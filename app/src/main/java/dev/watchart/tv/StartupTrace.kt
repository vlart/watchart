package dev.watchart.tv

// Monotonic times from the remote action. Events can overlap, so don't sum them.
internal class StartupTrace(
    private val clock: () -> Long = System::nanoTime,
    private val start: Long = clock(),
    private val attempt: Int = 0,
    private val log: (String) -> Unit
) {
    fun attempt(index: Int) = StartupTrace(clock, start, index + 1, log)
    private val seen = mutableSetOf<String>()

    fun mark(event: String) {
        if (seen.add(event)) log("run=$start attempt=$attempt ms=${(clock() - start) / 1_000_000} event=$event")
    }
}
