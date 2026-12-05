package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
//? if > 1.8.9 {
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
//?} else {
/*import net.minecraft.entity.ItemEntity
import net.minecraft.item.ItemStack
import net.minecraft.resource.Identifier
*///?}
//? if >= 26.3
import net.minecraft.world.item.component.SwingAnimation
import net.minecraft.world.level.block.state.BlockState
import kotlin.random.Random

internal object LobbyKit {
    private const val FLAGS = 2 or 16

    //? if = 1.8.9
    /*private var nextItemId = -0x4954454D*/

    enum class Cue(val legacy: String?, val volume: Float) {
        BUCKET_EMPTY("game.neutral.swim.splash", 0.5f),
        BUCKET_FILL("game.neutral.swim", 0.5f),
        PUNCH(null, 0.7f),
        PICKUP("random.pop", 0.2f),
        HURT("game.player.hurt", 0.7f),
        BURNT("random.fizz", 0.4f),
        EAT("random.eat", 0.8f),
        DRINK("random.drink", 0.8f),
        BURP("random.burp", 0.5f),
        THROW("random.bow", 0.5f),
        DEATH("game.player.die", 0.7f),
        FELL("game.player.hurt", 0.7f),
        PLACE("dig.stone", 0.8f),
        EXTINGUISH("random.fizz", 0.7f),
        LAVA_EMPTY("liquid.lavapop", 0.8f),
        LAVA_FILL("liquid.lavapop", 0.8f),
        SLIME("mob.slime.big", 0.8f),
        PISTON("tile.piston.out", 0.8f);

        fun pitch(): Float = if (this == PICKUP) (Random.nextFloat() - Random.nextFloat()) * 1.4f + 2f else 1f
    }

    fun play(cue: Cue) {
        //? if > 1.8.9 {
        //? if >= 1.21.4 {
        val chew = SoundEvents.GENERIC_EAT.value()
        val sip = SoundEvents.GENERIC_DRINK.value()
        //?} else {
        /*val chew = SoundEvents.GENERIC_EAT
        val sip = SoundEvents.GENERIC_DRINK
        *///?}
        val event = when (cue) {
            Cue.BUCKET_EMPTY -> SoundEvents.BUCKET_EMPTY
            Cue.BUCKET_FILL -> SoundEvents.BUCKET_FILL
            Cue.PUNCH -> SoundEvents.PLAYER_ATTACK_WEAK
            Cue.PICKUP -> SoundEvents.ITEM_PICKUP
            Cue.HURT -> SoundEvents.PLAYER_HURT_ON_FIRE
            Cue.BURNT -> SoundEvents.GENERIC_BURN
            Cue.EAT -> chew
            Cue.DRINK -> sip
            Cue.BURP -> SoundEvents.PLAYER_BURP
            Cue.THROW -> SoundEvents.SPLASH_POTION_THROW
            Cue.DEATH -> SoundEvents.PLAYER_DEATH
            Cue.FELL -> SoundEvents.PLAYER_HURT
            Cue.PLACE -> SoundEvents.STONE_PLACE
            Cue.EXTINGUISH -> SoundEvents.FIRE_EXTINGUISH
            Cue.LAVA_EMPTY -> SoundEvents.BUCKET_EMPTY_LAVA
            Cue.LAVA_FILL -> SoundEvents.BUCKET_FILL_LAVA
            Cue.SLIME -> SoundEvents.SLIME_BLOCK_FALL
            Cue.PISTON -> SoundEvents.PISTON_EXTEND
        }
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, cue.pitch(), cue.volume))
        //?} else {
        /*val name = cue.legacy ?: return
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(Identifier(name), cue.pitch(), cue.volume))
        *///?}
    }

    fun set(level: ClientLevel, pos: BlockPos, state: BlockState) {
        level.setBlock(pos, state, FLAGS)
        //? if > 1.8.9
        LobbyCompat.drainLight(level)
    }

    fun drop(level: ClientLevel, stack: ItemStack, x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double): ItemEntity {
        val made = ItemEntity(level, x, y, z, stack)
        //? if > 1.8.9 {
        made.setDeltaMovement(vx, vy, vz)
        LobbyEntities.enter(level, made)
        //?} else {
        /*made.velocityX = vx
        made.velocityY = vy
        made.velocityZ = vz
        level.forceEntity(nextItemId++, made)
        *///?}
        return made
    }

    fun swing(avatar: LobbyAvatar) {
        //? if >= 26.3 {
        avatar.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false)
        //?} elif > 1.8.9 {
        /*avatar.swing(InteractionHand.MAIN_HAND)
        *///?} else {
        /*avatar.swingArm()
        *///?}
    }
}
