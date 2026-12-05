package org.polyfrost.polyplus.client.lobby

internal object LobbyHealth {
    private const val FULL = 20
    private const val REGEN_NANOS = 2_000_000_000L

    private var health = FULL
    private var stamp = System.nanoTime()

    fun current(): Int {
        val healed = (System.nanoTime() - stamp) / REGEN_NANOS
        if (healed > 0) {
            health = minOf(FULL.toLong(), health + healed).toInt()
            stamp += healed * REGEN_NANOS
        }
        return health
    }

    fun change(amount: Int) {
        health = (current() + amount).coerceIn(0, FULL)
        stamp = System.nanoTime()
    }

    fun restore() {
        health = FULL
        stamp = System.nanoTime()
    }
}
