package org.polyfrost.polyplus.client.lobby

//? if > 1.8.9 {
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
//?} else {
/*import net.minecraft.item.ItemStack
import net.minecraft.item.Items
*///?}
import kotlin.random.Random

internal enum class LobbyMeal(private val nutrition: Int, private val saturation: Float, val always: Boolean) {
    STEAK(8, 12.8f, false),
    PORKCHOP(8, 12.8f, false),
    CHICKEN(6, 7.2f, false),
    BREAD(5, 6f, false),
    GOLDEN_CARROT(6, 14.4f, false),
    GOLDEN_APPLE(4, 9.6f, true),
    ENCHANTED_APPLE(4, 9.6f, true),
    FIRE_RESISTANCE(0, 0f, true),
    HEALING(0, 0f, true);

    val drunk: Boolean get() = this == FIRE_RESISTANCE

    val edible: Boolean get() = always || LobbyHealth.hungry

    fun stack(): ItemStack {
        //? if > 1.8.9 {
        return when (this) {
            STEAK -> ItemStack(Items.COOKED_BEEF)
            PORKCHOP -> ItemStack(Items.COOKED_PORKCHOP)
            CHICKEN -> ItemStack(Items.COOKED_CHICKEN)
            BREAD -> ItemStack(Items.BREAD)
            GOLDEN_CARROT -> ItemStack(Items.GOLDEN_CARROT)
            GOLDEN_APPLE -> ItemStack(Items.GOLDEN_APPLE)
            ENCHANTED_APPLE -> ItemStack(Items.ENCHANTED_GOLDEN_APPLE)
            FIRE_RESISTANCE -> PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE)
            HEALING -> PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HEALING)
        }
        //?} else {
        /*return when (this) {
            STEAK -> ItemStack(Items.COOKED_BEEF)
            PORKCHOP -> ItemStack(Items.COOKED_PORKCHOP)
            CHICKEN -> ItemStack(Items.COOKED_CHICKEN)
            BREAD -> ItemStack(Items.BREAD)
            GOLDEN_CARROT -> ItemStack(Items.GOLDEN_CARROT)
            GOLDEN_APPLE -> ItemStack(Items.GOLDEN_APPLE)
            ENCHANTED_APPLE -> ItemStack(Items.GOLDEN_APPLE, 1, 1)
            FIRE_RESISTANCE -> ItemStack(Items.POTION, 1, 8227)
            HEALING -> ItemStack(Items.POTION, 1, 16453)
        }
        *///?}
    }

    fun consume() {
        when (this) {
            HEALING -> LobbyHealth.heal(INSTANT_HEALTH_TWO)
            FIRE_RESISTANCE -> LobbyHealth.resistFire(FIRE_POTION_TICKS)
            else -> LobbyHealth.eat(nutrition, saturation)
        }
        if (this != GOLDEN_APPLE && this != ENCHANTED_APPLE) return
        val enchanted = this == ENCHANTED_APPLE
        LobbyHealth.regenerate(if (enchanted) ENCHANTED_REGEN_TICKS else APPLE_REGEN_TICKS)
        LobbyHealth.absorb(if (enchanted) ENCHANTED_ABSORPTION else APPLE_ABSORPTION, ABSORPTION_TICKS)
        if (!enchanted) return
        LobbyHealth.resist(ENCHANTED_RESIST_TICKS)
        LobbyHealth.resistFire(ENCHANTED_RESIST_TICKS)
    }

    companion object {
        private const val INSTANT_HEALTH_TWO = 8f
        private const val FIRE_POTION_TICKS = 3600
        private const val APPLE_REGEN_TICKS = 100
        private const val ENCHANTED_REGEN_TICKS = 400
        private const val APPLE_ABSORPTION = 4f
        private const val ENCHANTED_ABSORPTION = 16f
        private const val ABSORPTION_TICKS = 2400
        private const val ENCHANTED_RESIST_TICKS = 6000

        private val COOKED = listOf(STEAK, PORKCHOP, CHICKEN, BREAD)

        fun roll(aboutToDie: Boolean): LobbyMeal {
            var left = Random.nextDouble()
            val odds = listOf(
                ENCHANTED_APPLE to if (aboutToDie) LobbyOdds.ENCHANTED_APPLE_ABOUT_TO_DIE else LobbyOdds.ENCHANTED_APPLE,
                HEALING to LobbyOdds.HEALING_SPLASH,
                FIRE_RESISTANCE to LobbyOdds.FIRE_RESISTANCE,
                GOLDEN_APPLE to LobbyOdds.GOLDEN_APPLE,
                GOLDEN_CARROT to LobbyOdds.GOLDEN_CARROT,
            )
            for ((meal, chance) in odds) {
                if (left < chance) {
                    LOBBY_LOGGER.info("Lobby drop rolled {} ({} of meals)", meal, chance)
                    return meal
                }
                left -= chance
            }
            return COOKED.random()
        }
    }
}
