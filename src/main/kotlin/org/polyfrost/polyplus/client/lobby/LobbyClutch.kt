package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
//? if > 1.8.9 {
import net.minecraft.nbt.CompoundTag
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.vehicle.VehicleEntity
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
//?} else {
/*import net.minecraft.entity.ItemEntity
import net.minecraft.entity.vehicle.BoatEntity
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.resource.Identifier
*///?}
//? if >= 26.3
import net.minecraft.world.item.component.SwingAnimation
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

internal class LobbyClutch private constructor(
    private val level: ClientLevel,
    private val avatar: LobbyAvatar,
    private val spot: Vec3,
    private val nether: Boolean,
    private val side: Vec3,
    private val burning: Boolean,
) {
    private val pos: BlockPos = LobbyCompat.blockAt(spot)
    private var covered: BlockState? = null
    private var boat: Entity? = null
    private var deployed = false
    private var hits = 0
    private var item: Entity? = null
    private var stand = spot

    val lead = Random.nextInt(1, 4)

    private val scoopAt = Random.nextInt(2, 6)
    private val stowAt = scoopAt + Random.nextInt(3, 6)
    private val dismountAt = Random.nextInt(6, 11)
    private val hitsNeeded = Random.nextInt(3, 8)
    private var nextHit = dismountAt + Random.nextInt(2, 5)
    private val baseBurn = Random.nextInt(20, 29)
    private val damage = Random.nextInt(8, 12)
    private val fatal = burning && LobbyHealth.current() <= damage
    private val remedy = Remedy.roll(LobbyHealth.current() - damage <= DIRE_HEALTH)
    private val healDelay = Random.nextInt(3, 8)
    private val loot = ArrayList<ItemEntity>()

    var died = false
        private set
    private val burntAt: Int get() = baseBurn + if (remedy == Remedy.NOTCH_APPLE) DIRE_TICKS else 0
    private val healAt: Int get() = burntAt + ESCAPE_TICKS + healDelay
    private val itemWait = Random.nextInt(4, 8)
    private val reachTicks = Random.nextInt(3, 6)
    private var brokenAt = -1
    private var collectedAt = -1

    var facing: Float? = null
        private set

    var moved = false
        private set

    fun pitch(after: Int): Float? = when {
        after < 0 -> LOOK_DOWN
        !nether -> LOOK_DOWN.takeIf { after < scoopAt }
        burning -> LOOK_DOWN.takeIf { remedy == Remedy.SPLASH_POTION && after >= healAt && after < healAt + SHATTER_TICKS }
        else -> LOOK_AT_BOAT.takeIf { after >= dismountAt && collectedAt < 0 }
    }

    fun draw() = hold(tool())

    fun deploy() {
        if (deployed) return
        deployed = true
        if (nether) {
            boat = launch()
            hold(null)
        } else {
            covered = level.getBlockState(pos)
            set(Blocks.WATER.defaultBlockState())
            hold(ItemStack(Items.BUCKET))
            sound(Cue.BUCKET_EMPTY)
        }
        swing()
    }

    fun impact() {
        boat?.let(::board)
        if (!burning) return
        if (!fatal) LobbyHealth.change(-damage)
        ignite(true)
        hurt()
    }

    fun takeLoot(): List<ItemEntity> = loot.toList().also { loot.clear() }

    fun tick(after: Int): Boolean = when {
        !nether -> {
            if (after == scoopAt) scoop()
            after >= stowAt
        }
        burning -> burn(after)
        else -> reclaim(after)
    }

    fun clear() {
        drain()
        dismount()
        discard()
        item?.let { LobbyCompat.removeEntity(level, it) }
        item = null
        if (burning) ignite(false)
        loot.forEach { LobbyCompat.removeEntity(level, it) }
        loot.clear()
        avatar.keel(0)
        avatar.gone = false
        hold(null)
    }

    private fun burn(after: Int): Boolean {
        if (fatal) return die(after)
        val every = if (remedy == Remedy.NOTCH_APPLE) DIRE_BURN_EVERY else BURN_EVERY
        if (after < burntAt && after % every == 0) hurt()
        if (after == burntAt) {
            dismount()
            discard()
            moved = true
            stand = refuge()
            sound(Cue.BURNT)
            hurt()
        }
        if (after > burntAt && after <= burntAt + ESCAPE_TICKS) escape((after - burntAt).toDouble() / ESCAPE_TICKS)
        if (after < healAt) return false
        if (after == healAt) ignite(false)
        return if (remedy == Remedy.SPLASH_POTION) splash(after - healAt) else eat(after - healAt)
    }

    private fun die(after: Int): Boolean {
        val since = after - burntAt
        if (since < 0) {
            if (after % DIRE_BURN_EVERY == 0) hurt()
            return false
        }
        if (since == 0) {
            died = true
            LobbyHealth.restore()
            dismount()
            discard()
            sound(Cue.DEATH)
            scatter()
        }
        if (since <= TOPPLE_TICKS) avatar.keel(since)
        if (since == TOPPLE_TICKS) {
            avatar.poof()
            avatar.gone = true
            ignite(false)
        }
        consume()
        return since >= TOPPLE_TICKS + AWAY_TICKS
    }

    private fun scatter() {
        kit().forEach { stack ->
            val angle = Random.nextDouble(0.0, 2.0 * PI)
            val speed = Random.nextDouble(SCATTER_MIN, SCATTER_MAX)
            val made = drop(stack, spot.x, spot.y + THROW_HEIGHT, spot.z, cos(angle) * speed, SPILL_UP, sin(angle) * speed) ?: return@forEach
            loot += made
        }
    }

    private fun consume() {
        loot.removeAll { item ->
            val here = level.getBlockState(LobbyCompat.blockAt(item.position()))
            val burnt = here.`is`(Blocks.LAVA) || here.`is`(Blocks.FIRE) || here.`is`(Blocks.SOUL_FIRE)
            if (burnt) {
                LobbyCompat.removeEntity(level, item)
                sound(Cue.BURNT)
            }
            burnt
        }
    }

    private fun kit(): List<ItemStack> {
        return listOf(ItemStack(Items.WATER_BUCKET), tool(), Remedy.GOLDEN_APPLE.stack(), Remedy.SPLASH_POTION.stack())
    }

    private fun drop(stack: ItemStack, x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double): ItemEntity? {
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

    private fun refuge(): Vec3 {
        val across = Vec3(-side.z, 0.0, side.x)
        val ways = listOf(side.scale(-1.0), side, across, across.scale(-1.0))
        val home = avatar.rest.pos
        return REFUGE_REACH
            .flatMap { reach -> ways.map { Vec3(spot.x + it.x * reach, ceil(spot.y), spot.z + it.z * reach) } }
            .filter(::open)
            .minByOrNull { hypot(it.x - home.x, it.z - home.z) } ?: spot
    }

    private fun escape(progress: Double) {
        val hop = 4.0 * ESCAPE_HOP * progress * (1.0 - progress)
        avatar.place(Vec3(spot.x + (stand.x - spot.x) * progress, spot.y + (stand.y - spot.y) * progress + hop, spot.z + (stand.z - spot.z) * progress), avatar.yBodyRot)
    }

    private fun eat(since: Int): Boolean {
        if (since == 0) hold(remedy.stack())
        if (since < EAT_TICKS && since % BITE_EVERY == 0) {
            avatar.crumbs(remedy.stack())
            sound(Cue.EAT)
        }
        if (since == EAT_TICKS) {
            LobbyHealth.change(remedy.heals)
            hold(null)
            sound(Cue.BURP)
        }
        return since >= EAT_TICKS + KEEP_TICKS
    }

    private fun splash(since: Int): Boolean {
        if (since == 0) hold(remedy.stack())
        if (since == THROW_TICKS) {
            swing()
            hold(null)
            sound(Cue.THROW)
            item = toss(remedy.stack())
        }
        if (since == SHATTER_TICKS) {
            item?.let { LobbyCompat.removeEntity(level, it) }
            item = null
            shatter()
            LobbyHealth.change(remedy.heals)
        }
        return since >= SHATTER_TICKS + SPLASH_SETTLE_TICKS
    }

    private fun toss(stack: ItemStack): Entity? {
        val at = avatar.position()
        return drop(stack, at.x, at.y + THROW_HEIGHT, at.z, 0.0, -THROW_SPEED, 0.0)
    }

    private fun shatter() {
        val at = LobbyCompat.blockAt(stand)
        //? if > 1.8.9 {
        level.levelEvent(INSTANT_SPLASH_EVENT, at, HEAL_COLOR)
        //?} else {
        /*level.doEvent(LEGACY_SPLASH_EVENT, at, LEGACY_HEAL_POTION)
        *///?}
    }

    private fun reclaim(after: Int): Boolean {
        if (after == dismountAt) stepOff()
        if (brokenAt < 0) {
            if (after >= nextHit) punch(after)
            return after >= GIVE_UP_TICKS
        }
        if (collectedAt >= 0) return after >= collectedAt + KEEP_TICKS
        val since = after - brokenAt - itemWait
        if (since >= 0) reach(since, after)
        return after >= GIVE_UP_TICKS
    }

    private fun ignite(on: Boolean) {
        avatar.burn(on)
        val vehicle = boat ?: return
        //? if > 1.8.9 {
        vehicle.setSharedFlagOnFire(on)
        //?} else {
        /*(vehicle as? LobbyBoat)?.burn(on)
        *///?}
    }

    private fun hurt() {
        avatar.flinch()
        sound(Cue.HURT)
    }

    private fun scoop() {
        drain()
        draw()
        swing()
        sound(Cue.BUCKET_FILL)
    }

    private fun stepOff() {
        val vehicle = boat ?: return
        dismount()
        stand = listOf(side.scale(-1.0), side).map { spot.add(it.x * BESIDE, 0.0, it.z * BESIDE) }.firstOrNull(::open) ?: spot
        val yaw = Math.toDegrees(atan2(-(vehicle.x - stand.x), vehicle.z - stand.z)).toFloat()
        facing = yaw.takeIf { stand != spot }
        moved = stand != spot
        avatar.place(stand, facing ?: avatar.yBodyRot)
        avatar.setOldPosAndRot()
    }

    private fun reach(since: Int, after: Int) {
        val drop = item ?: run {
            collectedAt = after
            return
        }
        val progress = ((since + 1).toDouble() / reachTicks).coerceAtMost(1.0)
        val toX = stand.x + (drop.x - stand.x) * REACH_SHARE
        val toZ = stand.z + (drop.z - stand.z) * REACH_SHARE
        val hop = 4.0 * HOP * progress * (1.0 - progress)
        avatar.place(Vec3(stand.x + (toX - stand.x) * progress, stand.y + hop, stand.z + (toZ - stand.z) * progress), facing ?: avatar.yBodyRot)
        if (progress < 1.0) return
        LobbyCompat.removeEntity(level, drop)
        item = null
        collectedAt = after
        moved = true
        draw()
        sound(Cue.PICKUP)
    }

    private fun open(at: Vec3): Boolean {
        val here = LobbyCompat.blockAt(at)
        val state = level.getBlockState(here)
        val below = level.getBlockState(here.below())
        val alight = state.`is`(Blocks.FIRE) || state.`is`(Blocks.SOUL_FIRE)
        return !alight && state.canBeReplaced() && state.fluidState.isEmpty && !below.canBeReplaced()
    }

    private fun punch(after: Int) {
        val vehicle = boat ?: return
        hits++
        swing()
        sound(Cue.PUNCH)
        nextHit = after + HIT_GAPS.random()
        if (hits < hitsNeeded) {
            rock(vehicle)
            return
        }
        brokenAt = after
        discard()
        item = spill()
    }

    private fun rock(vehicle: Entity) {
        val direction = if (hits % 2 == 0) 1 else -1
        //? if > 1.8.9 {
        val hull = vehicle as? VehicleEntity ?: return
        hull.hurtDir = direction
        hull.hurtTime = ROCK_TICKS
        hull.damage = hits * HIT_DAMAGE
        //?} else {
        /*val hull = vehicle as? BoatEntity ?: return
        hull.damagedSwingDirection = direction
        hull.damagedTimer = ROCK_TICKS
        hull.damage = hits * HIT_DAMAGE
        *///?}
    }

    private fun spill(): Entity? =
        drop(tool(), spot.x, spot.y + SPILL_HEIGHT, spot.z, Random.nextDouble(-SPILL, SPILL), SPILL_UP, Random.nextDouble(-SPILL, SPILL))

    private fun tool(): ItemStack {
        //? if > 1.8.9 {
        return ItemStack(if (nether) Items.OAK_BOAT else Items.WATER_BUCKET)
        //?} else {
        /*return ItemStack(if (nether) Items.BOAT else Items.WATER_BUCKET)
        *///?}
    }

    private fun launch(): Entity? {
        //? if > 1.8.9 {
        val tag = CompoundTag()
        //? if >= 1.21.4 {
        tag.putString("id", "minecraft:oak_boat")
        //?} else {
        /*tag.putString("id", "minecraft:boat")
        *///?}
        val made = runCatching { LobbyEntities.create(level, tag) }.getOrNull() ?: return null
        LobbyCompat.snapEntity(made, spot, avatar.yBodyRot)
        LobbyEntities.enter(level, made)
        return made
        //?} else {
        /*val made = LobbyBoat(level, spot)
        made.yaw = avatar.yBodyRot
        level.forceEntity(BOAT_ID, made)
        return made
        *///?}
    }

    private fun board(vehicle: Entity) {
        //? if >= 1.21.10 {
        avatar.startRiding(vehicle, true, false)
        //?} elif > 1.8.9 {
        /*avatar.startRiding(vehicle, true)
        *///?} else {
        /*avatar.startRiding(vehicle)
        *///?}
    }

    private fun dismount() {
        //? if > 1.8.9 {
        if (!avatar.isPassenger) return
        avatar.stopRiding()
        //?} else {
        /*if (avatar.vehicle == null) return
        avatar.startRiding(null)
        *///?}
        avatar.place(spot, avatar.yBodyRot)
        avatar.setOldPosAndRot()
    }

    private fun discard() {
        boat?.let { LobbyCompat.removeEntity(level, it) }
        boat = null
    }

    private fun drain() {
        covered?.let(::set)
        covered = null
    }

    private fun set(state: BlockState) {
        level.setBlock(pos, state, FLAGS)
        //? if > 1.8.9
        LobbyCompat.drainLight(level)
    }

    private fun hold(stack: ItemStack?) = avatar.hand(stack)

    private fun swing() {
        //? if >= 26.3 {
        avatar.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false)
        //?} elif > 1.8.9 {
        /*avatar.swing(InteractionHand.MAIN_HAND)
        *///?} else {
        /*avatar.swingArm()
        *///?}
    }

    private fun sound(cue: Cue) = play(cue)

    private enum class Cue(val legacy: String?, val volume: Float) {
        BUCKET_EMPTY("game.neutral.swim.splash", 0.5f),
        BUCKET_FILL("game.neutral.swim", 0.5f),
        PUNCH(null, 0.7f),
        PICKUP("random.pop", 0.2f),
        HURT("game.player.hurt", 0.7f),
        BURNT("random.fizz", 0.4f),
        EAT("random.eat", 0.8f),
        BURP("random.burp", 0.5f),
        THROW("random.bow", 0.5f),
        DEATH("game.player.die", 0.7f);

        fun pitch(): Float = if (this == PICKUP) (Random.nextFloat() - Random.nextFloat()) * 1.4f + 2f else 1f
    }

    private enum class Remedy(val heals: Int) {
        GOLDEN_APPLE(6),
        SPLASH_POTION(4),
        NOTCH_APPLE(20);

        fun stack(): ItemStack {
            //? if > 1.8.9 {
            return when (this) {
                GOLDEN_APPLE -> ItemStack(Items.GOLDEN_APPLE)
                SPLASH_POTION -> PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HEALING)
                NOTCH_APPLE -> ItemStack(Items.ENCHANTED_GOLDEN_APPLE)
            }
            //?} else {
            /*return when (this) {
                GOLDEN_APPLE -> ItemStack(Items.GOLDEN_APPLE)
                SPLASH_POTION -> ItemStack(Items.POTION, 1, 16453)
                NOTCH_APPLE -> ItemStack(Items.GOLDEN_APPLE, 1, 1)
            }
            *///?}
        }

        companion object {
            private const val SPLASH_CHANCE = 0.12
            private const val NOTCH_CHANCE = 0.3

            fun roll(aboutToDie: Boolean): Remedy = when {
                aboutToDie && Random.nextDouble() < NOTCH_CHANCE -> NOTCH_APPLE
                Random.nextDouble() < SPLASH_CHANCE -> SPLASH_POTION
                else -> GOLDEN_APPLE
            }
        }
    }

    companion object {
        private const val FLAGS = 2 or 16
        private const val LOOK_DOWN = 80f
        private const val LOOK_AT_BOAT = 45f
        private const val HIT_DAMAGE = 10f
        private const val ROCK_TICKS = 10
        private const val BESIDE = 1.25
        private const val REACH_SHARE = 0.7
        private const val HOP = 0.25
        private const val KEEP_TICKS = 4
        private const val GIVE_UP_TICKS = 120
        private const val BURN_EVERY = 8
        private const val DIRE_BURN_EVERY = 4
        private const val DIRE_HEALTH = 5
        private const val TOPPLE_TICKS = 20
        private const val AWAY_TICKS = 40
        private const val SCATTER_MIN = 0.12
        private const val SCATTER_MAX = 0.3
        private const val DIRE_TICKS = 16
        private const val ESCAPE_TICKS = 8
        private const val ESCAPE_HOP = 0.8
        private const val EAT_TICKS = 32
        private const val BITE_EVERY = 4
        private const val THROW_TICKS = 8
        private const val SHATTER_TICKS = 13
        private const val SPLASH_SETTLE_TICKS = 10
        private const val THROW_HEIGHT = 1.3
        private const val THROW_SPEED = 0.15
        //? if > 1.8.9 {
        private const val INSTANT_SPLASH_EVENT = 2007
        private const val HEAL_COLOR = 0xF82423
        //?} else {
        /*private const val LEGACY_SPLASH_EVENT = 2002
        private const val LEGACY_HEAL_POTION = 16453
        *///?}
        private val REFUGE_REACH = listOf(1.75, 2.25, 2.75, 3.25, 4.0)
        private const val SPILL = 0.05
        private const val SPILL_UP = 0.2
        private const val SPILL_HEIGHT = 0.25
        private const val LAVA_SURFACE = 0.65
        private const val SCAN_DEPTH = 24
        private val HIT_GAPS = listOf(2, 3, 3, 4, 4, 4)
        //? if = 1.8.9
        /*private const val BOAT_ID = -0x424F4154*/
        //? if = 1.8.9
        /*private var nextItemId = -0x4954454D*/

        fun pickedUp() = play(Cue.PICKUP)

        private fun play(cue: Cue) {
            //? if > 1.8.9 {
            //? if >= 1.21.4 {
            val chew = SoundEvents.GENERIC_EAT.value()
            //?} else {
            /*val chew = SoundEvents.GENERIC_EAT
            *///?}
            val event = when (cue) {
                Cue.BUCKET_EMPTY -> SoundEvents.BUCKET_EMPTY
                Cue.BUCKET_FILL -> SoundEvents.BUCKET_FILL
                Cue.PUNCH -> SoundEvents.PLAYER_ATTACK_WEAK
                Cue.PICKUP -> SoundEvents.ITEM_PICKUP
                Cue.HURT -> SoundEvents.PLAYER_HURT_ON_FIRE
                Cue.BURNT -> SoundEvents.GENERIC_BURN
                Cue.EAT -> chew
                Cue.BURP -> SoundEvents.PLAYER_BURP
                Cue.THROW -> SoundEvents.SPLASH_POTION_THROW
                Cue.DEATH -> SoundEvents.PLAYER_DEATH
            }
            Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(event, cue.pitch(), cue.volume))
            //?} else {
            /*val name = cue.legacy ?: return
            Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(Identifier(name), cue.pitch(), cue.volume))
            *///?}
        }

        private fun netherScene(): Boolean = LobbySky.mood.realm == LobbyRealm.NETHER

        fun hazard(level: ClientLevel, from: Vec3): Vec3? {
            if (!netherScene()) return null
            val top = LobbyCompat.blockAt(from)
            for (depth in 0..SCAN_DEPTH) {
                val at = top.below(depth)
                val state = level.getBlockState(at)
                if (state.`is`(Blocks.LAVA)) return Vec3(from.x, at.y + LAVA_SURFACE, from.z)
                if (state.`is`(Blocks.FIRE) || state.`is`(Blocks.SOUL_FIRE)) return Vec3(from.x, at.y.toDouble(), from.z)
                if (!state.canBeReplaced()) return null
            }
            return null
        }

        fun plan(level: ClientLevel, avatar: LobbyAvatar, from: Vec3, to: Vec3, side: Vec3, burning: Boolean): LobbyClutch? {
            if (from.y - to.y <= LobbyEntrance.SAFE_FALL) return null
            //? if > 1.8.9
            if (!LobbyRegistries.componentsBound()) return null
            if (!burning) {
                val there = level.getBlockState(LobbyCompat.blockAt(to))
                if (!there.canBeReplaced() || !there.fluidState.isEmpty) return null
            }
            return LobbyClutch(level, avatar, to, netherScene(), side, burning)
        }
    }
}
//? if = 1.8.9 {
/*private class LobbyBoat(level: ClientLevel, at: Vec3) : BoatEntity(level, at.x, at.y, at.z) {
    fun burn(on: Boolean) = setFlag(0, on)
}
*///?}
