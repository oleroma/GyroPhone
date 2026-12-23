package com.oleroma.gyrophone.core.net

/**
 * The networks of one kind that are up now, with what is known about each ([S]), newest last. The
 * newest is the [current] one: Android brings a new network up before it drops the old one. When the
 * current one is lost, the newest of those still up takes its place, since Android reports a network
 * as available only once. Safe to call from any thread.
 */
class NetworkStack<N : Any, S>(private val blank: S) {
    private val up = LinkedHashMap<N, S>()

    @get:Synchronized val current: N? get() = up.keys.lastOrNull()

    /** What is known about [current]; blank without one. */
    @get:Synchronized val state: S get() = up.values.lastOrNull() ?: blank

    /** [network] is up. True when that makes it the [current] one. */
    @Synchronized fun available(network: N): Boolean {
        if (network == current) return false
        up[network] = up.remove(network) ?: blank
        return true
    }

    /** What is known about [network], kept also while another one is current; blank once it is lost. */
    @Synchronized fun stateOf(network: N): S = up[network] ?: blank

    /** Sets what is known about [network]; ignored when it isn't up. */
    @Synchronized fun update(network: N, state: S) {
        if (network in up) up[network] = state
    }

    /** [network] is gone. True when it was the [current] one. */
    @Synchronized fun lost(network: N): Boolean {
        val wasCurrent = network == current
        up.remove(network)
        return wasCurrent
    }

    @Synchronized fun clear() = up.clear()
}
