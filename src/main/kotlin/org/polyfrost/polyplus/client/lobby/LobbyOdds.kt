package org.polyfrost.polyplus.client.lobby

import kotlin.random.Random

/** Every random chance in the lobby drop, in one place. Rare ones are written to the log when they happen */
internal object LobbyOdds {
    // One in this many
    const val CLUTCH_FUMBLE = 738_318_218_827L
    const val LAVA_BUCKET_MISTAKE = 50L
    const val DRINK_FIRE_RESISTANCE_IN_LAVA = 12L
    const val CAULDRON_DOUSE = 100L

    // A rail and minecart instead of the water bucket or boat
    var minecartSave = 5L

    // Share of rail pickups; whatever is left is iron
    const val ENCHANTED_PICKAXE = 0.02
    const val NETHERITE_PICKAXE = 0.08
    const val DIAMOND_PICKAXE = 0.25

    // Share of meals; whatever is left is cooked food
    const val ENCHANTED_APPLE = 0.005
    const val ENCHANTED_APPLE_ABOUT_TO_DIE = 0.1
    const val HEALING_SPLASH = 0.02
    const val FIRE_RESISTANCE = 0.04
    const val GOLDEN_APPLE = 0.04
    const val GOLDEN_CARROT = 0.05

    fun roll(name: String, oneIn: Long): Boolean {
        val hit = Random.nextLong(oneIn) == 0L
        if (hit) LOBBY_LOGGER.info("Lobby drop rolled {} (1 in {})", name, oneIn)
        return hit
    }
}
