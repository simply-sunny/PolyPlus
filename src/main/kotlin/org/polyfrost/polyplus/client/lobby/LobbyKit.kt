package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
//? if > 1.8.9 {
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.block.Blocks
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
import kotlin.math.floor
import kotlin.random.Random

internal object LobbyKit {
    private const val FLAGS = 2 or 16
    private const val GRAVITY = 0.08
    private const val DRAG = 0.98
    private const val SPLASH_VOLUME = 0.2
    private const val HIGH_SPEED_SPLASH = 0.25f
    private const val SPLASH_PARTICLES = 13
    private const val WIDTH = 0.6

    //? if = 1.8.9
    /*private var nextItemId = -0x4954454D*/

    enum class Cue(val legacy: String?, val volume: Float) {
        BUCKET_EMPTY("game.neutral.swim.splash", 0.5f),
        BUCKET_FILL("game.neutral.swim", 0.5f),
        PUNCH(null, 0.7f),
        PUNCH_FULL(null, 0.7f),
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
        LAVA_FILL("liquid.lavapop", 0.8f);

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
            Cue.PUNCH_FULL -> SoundEvents.PLAYER_ATTACK_STRONG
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
        }
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, cue.pitch(), cue.volume))
        //?} else {
        /*val name = cue.legacy ?: return
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(Identifier(name), cue.pitch(), cue.volume))
        *///?}
    }

    enum class Rail { PLACE, HIT, BREAK }

    fun rail(rail: Rail) {
        //? if > 1.8.9 {
        val type = Blocks.RAIL.defaultBlockState().soundType
        val (event, volume, pitch) = when (rail) {
            Rail.PLACE -> Triple(type.placeSound, (type.volume + 1f) / 2f, type.pitch * 0.8f)
            Rail.HIT -> Triple(type.hitSound, (type.volume + 1f) / 8f, type.pitch * 0.5f)
            Rail.BREAK -> Triple(type.breakSound, (type.volume + 1f) / 2f, type.pitch * 0.8f)
        }
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, pitch, volume))
        //?}
    }

    fun crack(level: ClientLevel, avatar: LobbyAvatar, pos: BlockPos, stage: Int) {
        //? if > 1.8.9
        level.destroyBlockProgress(avatar.id, pos, stage)
    }

    fun shatter(level: ClientLevel, pos: BlockPos, state: BlockState) {
        //? if > 1.8.9
        level.addDestroyBlockEffect(pos, state)
    }

    fun move(item: Entity, x: Double, y: Double, z: Double) {
        //? if > 1.8.9 {
        item.setPos(x, y, z)
        //?} else {
        /*item.setPosition(x, y, z)
        *///?}
    }

    fun splash(level: ClientLevel, at: Vec3, fall: Double) {
        var speed = 0.0
        var fallen = 0.0
        while (fallen < fall) {
            speed = (speed + GRAVITY) * DRAG
            fallen += speed
        }
        val volume = minOf(1.0, speed * SPLASH_VOLUME).toFloat()
        val pitch = 1f + (Random.nextFloat() - Random.nextFloat()) * 0.4f
        //? if > 1.8.9 {
        val event = if (volume < HIGH_SPEED_SPLASH) SoundEvents.PLAYER_SPLASH else SoundEvents.PLAYER_SPLASH_HIGH_SPEED
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, pitch, volume))
        val surface = floor(at.y) + 1.0
        for (kind in listOf(ParticleTypes.BUBBLE, ParticleTypes.SPLASH)) {
            repeat(SPLASH_PARTICLES) {
                val x = at.x + (Random.nextDouble() * 2.0 - 1.0) * WIDTH
                val z = at.z + (Random.nextDouble() * 2.0 - 1.0) * WIDTH
                val sink = if (kind == ParticleTypes.BUBBLE) Random.nextDouble() * 0.2 else 0.0
                level.addParticle(kind, x, surface, z, 0.0, -speed - sink, 0.0)
            }
        }
        //?} else {
        /*Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(Identifier("game.neutral.swim.splash"), pitch, volume))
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
