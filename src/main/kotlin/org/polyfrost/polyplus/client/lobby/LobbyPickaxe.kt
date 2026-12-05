package org.polyfrost.polyplus.client.lobby

//? if > 1.8.9 {
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
//?}
import kotlin.math.ceil
import kotlin.random.Random

internal enum class LobbyPickaxe(private val speed: Float) {
    IRON(6f),
    DIAMOND(8f),
    NETHERITE(9f),
    ENCHANTED(35f);

    val railTicks: Int get() = ceil(RAIL_HARDNESS * HARVEST_DIVISOR / speed).toInt().coerceAtLeast(1)

    //? if > 1.8.9 {
    fun stack(): ItemStack = when (this) {
        IRON -> ItemStack(Items.IRON_PICKAXE)
        DIAMOND -> ItemStack(Items.DIAMOND_PICKAXE)
        NETHERITE -> ItemStack(Items.NETHERITE_PICKAXE)
        ENCHANTED -> ItemStack(Items.NETHERITE_PICKAXE).also { it.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true) }
    }
    //?}

    companion object {
        private const val RAIL_HARDNESS = 0.7f
        private const val HARVEST_DIVISOR = 30f

        fun roll(): LobbyPickaxe {
            val pick = Random.nextDouble()
            return when {
                pick < LobbyOdds.ENCHANTED_PICKAXE -> ENCHANTED
                pick < LobbyOdds.ENCHANTED_PICKAXE + LobbyOdds.NETHERITE_PICKAXE -> NETHERITE
                pick < LobbyOdds.ENCHANTED_PICKAXE + LobbyOdds.NETHERITE_PICKAXE + LobbyOdds.DIAMOND_PICKAXE -> DIAMOND
                else -> IRON
            }
        }
    }
}
