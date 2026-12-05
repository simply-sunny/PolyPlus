package org.polyfrost.polyplus.client.lobby

internal object LobbyHealth {
    private const val FULL = 20f
    private const val FULL_FOOD = 20
    private const val SPAWN_SATURATION = 5f
    private const val REGEN_FOOD = 18
    private const val FAST_REGEN_TICKS = 10
    private const val SLOW_REGEN_TICKS = 80
    private const val FAST_REGEN_SPEND = 6f
    private const val SLOW_REGEN_SPEND = 6f
    private const val EXHAUSTION_STEP = 4f
    private const val DAMAGE_EXHAUSTION = 0.1f
    private const val REGEN_TWO_TICKS = 25
    private const val RESISTED = 0.8f

    var health = FULL
        private set
    private var food = FULL_FOOD
    private var saturation = SPAWN_SATURATION
    private var exhaustion = 0f
    private var foodTicks = 0
    private var absorption = 0f
    private var absorptionTicks = 0
    private var regenTicks = 0
    private var resistanceTicks = 0
    private var fireResistanceTicks = 0

    val dead: Boolean get() = health <= 0f

    val fireproof: Boolean get() = fireResistanceTicks > 0

    val hungry: Boolean get() = food < FULL_FOOD

    val full: Boolean get() = health >= FULL

    fun exhaust(amount: Float) {
        exhaustion += amount
    }

    fun tick() {
        if (dead) return
        if (fireResistanceTicks > 0) fireResistanceTicks--
        if (resistanceTicks > 0) resistanceTicks--
        if (absorptionTicks > 0 && --absorptionTicks == 0) absorption = 0f
        if (regenTicks > 0 && --regenTicks % REGEN_TWO_TICKS == 0) heal(1f)
        if (exhaustion >= EXHAUSTION_STEP) {
            exhaustion -= EXHAUSTION_STEP
            if (saturation > 0f) saturation = maxOf(0f, saturation - 1f) else food = maxOf(0, food - 1)
        }
        digest()
    }

    private fun digest() {
        val hurt = health < FULL
        when {
            hurt && saturation > 0f && food >= FULL_FOOD -> if (++foodTicks >= FAST_REGEN_TICKS) {
                val spent = minOf(saturation, FAST_REGEN_SPEND)
                heal(spent / FAST_REGEN_SPEND)
                exhaustion += spent
                foodTicks = 0
            }
            hurt && food >= REGEN_FOOD -> if (++foodTicks >= SLOW_REGEN_TICKS) {
                heal(1f)
                exhaustion += SLOW_REGEN_SPEND
                foodTicks = 0
            }
            else -> foodTicks = 0
        }
    }

    fun damage(amount: Float) {
        val taken = if (resistanceTicks > 0) amount * RESISTED else amount
        val soaked = minOf(absorption, taken)
        absorption -= soaked
        health = maxOf(0f, health - (taken - soaked))
        exhaustion += DAMAGE_EXHAUSTION
    }

    fun heal(amount: Float) {
        health = minOf(FULL, health + amount)
    }

    fun eat(nutrition: Int, gain: Float) {
        food = minOf(FULL_FOOD, food + nutrition)
        saturation = minOf(food.toFloat(), saturation + gain)
    }

    fun regenerate(ticks: Int) {
        regenTicks = maxOf(regenTicks, ticks)
    }

    fun absorb(amount: Float, ticks: Int) {
        absorption = maxOf(absorption, amount)
        absorptionTicks = ticks
    }

    fun resist(ticks: Int) {
        resistanceTicks = maxOf(resistanceTicks, ticks)
    }

    fun resistFire(ticks: Int) {
        fireResistanceTicks = maxOf(fireResistanceTicks, ticks)
    }

    fun restore() {
        health = FULL
        food = FULL_FOOD
        saturation = SPAWN_SATURATION
        exhaustion = 0f
        foodTicks = 0
        absorption = 0f
        absorptionTicks = 0
        regenTicks = 0
        resistanceTicks = 0
        fireResistanceTicks = 0
    }
}
