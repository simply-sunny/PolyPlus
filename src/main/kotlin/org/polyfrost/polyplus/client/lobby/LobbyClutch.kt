package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
//? if > 1.8.9 {
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.vehicle.VehicleEntity
//?} else {
/*import net.minecraft.entity.ItemEntity
import net.minecraft.entity.vehicle.BoatEntity
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
*///?}
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.random.Random

internal class LobbyClutch private constructor(
    private val level: ClientLevel,
    private val avatar: LobbyAvatar,
    private val spot: Vec3,
    private val nether: Boolean,
    private val side: Vec3,
    private val burning: Boolean,
    private val fall: Double,
    private val cart: Boolean,
) {
    // 326
    private val fumbled = !burning && LobbyOdds.roll("fumbled clutch", LobbyOdds.CLUTCH_FUMBLE)
    private val mistake = !cart && !nether && !burning && !fumbled && LobbyOdds.roll("lava bucket instead of water", LobbyOdds.LAVA_BUCKET_MISTAKE)

    private val pos: BlockPos = LobbyCompat.blockAt(spot)
    private var covered: BlockState? = null
    private var boat: Entity? = null
    private var deployed = false
    private var hits = 0
    private var item: Entity? = null
    private var stand = spot

    val lead = Random.nextInt(1, 4)

    private val ride: Boolean = nether || cart

    private val scoopAt = Random.nextInt(1, FLOW_DELAY - lead)
    private val stowAt = scoopAt + Random.nextInt(3, 6)
    private val dismountAt = Random.nextInt(6, 11)
    private var wear = 0f
    private var hitAt = -1
    private var nextHit = dismountAt + Random.nextInt(2, 5)
    private var burn: LobbyBurn? = null

    val died: Boolean get() = burn?.died == true
    private val itemWait = Random.nextInt(10, 13)
    private var flown = 0
    private var mined = 0
    private val pickaxe by lazy { LobbyPickaxe.roll() }
    private var brokenAt = -1
    private var collectedAt = -1

    private var turned: Float? = null
    private var stepped = false

    val facing: Float? get() = burn?.facing ?: turned

    val moved: Boolean get() = burn?.moved ?: stepped

    fun pitch(after: Int): Float? {
        val burning = burn
        return when {
            burning != null -> burning.pitch()
            after < 0 -> LOOK_DOWN
            !ride -> LOOK_DOWN.takeIf { after < scoopAt }
            else -> LOOK_AT_BOAT.takeIf { after >= dismountAt && (collectedAt < 0 || (cart && covered != null)) }
        }
    }

    fun draw() = hold(tool())

    fun deploy() {
        if (deployed || fumbled) return
        deployed = true
        if (ride) {
            if (cart) {
                covered = level.getBlockState(pos)
                set(Blocks.RAIL.defaultBlockState())
                railSound(LobbyKit.Rail.PLACE)
            }
            boat = launch()
            hold(null)
        } else {
            covered = level.getBlockState(pos)
            set(if (mistake) Blocks.LAVA.defaultBlockState() else Blocks.WATER.defaultBlockState())
            hold(ItemStack(Items.BUCKET))
            sound(if (mistake) LobbyKit.Cue.LAVA_EMPTY else LobbyKit.Cue.BUCKET_EMPTY)
        }
        swing()
    }

    fun impact() {
        if (fumbled) {
            LobbyHealth.damage(ceil(fall - LobbyEntrance.SAFE_FALL).toFloat())
            if (LobbyHealth.dead) LobbyHealth.restore()
            avatar.flinch()
            hold(null)
            sound(LobbyKit.Cue.FELL)
            return
        }
        if (!burning && !mistake) {
            if (ride) boat?.let(::board) else LobbyKit.splash(level, spot, fall)
            return
        }
        if (level.getBlockState(LobbyCompat.blockAt(spot.x, spot.y, spot.z)).`is`(Blocks.LAVA)) discard() else boat?.let(::board)
        burn = LobbyBurn(level, avatar, spot, side, nether, ::abandonBoat, ::scoopLava, kit())
    }

    private fun abandonBoat() {
        dismount()
        discard()
    }

    private fun scoopLava() {
        if (!mistake || covered == null) return
        drain()
        swing()
        sound(LobbyKit.Cue.LAVA_FILL)
    }

    private fun kit(): List<ItemStack> =
        listOf(ItemStack(Items.WATER_BUCKET), tool(), LobbyMeal.STEAK.stack(), LobbyMeal.GOLDEN_APPLE.stack())

    fun takeLoot(): List<ItemEntity> = burn?.takeLoot().orEmpty()

    fun tick(after: Int): Boolean {
        val burning = burn
        return when {
            fumbled -> after >= FUMBLE_TICKS
            burning != null -> burning.tick(after)
            !ride -> {
                if (after == scoopAt) scoop()
                after >= stowAt
            }
            else -> reclaim(after)
        }
    }

    fun clear() {
        burn?.clear()
        crack(NO_CRACK)
        drain()
        dismount()
        discard()
        item?.let { LobbyCompat.removeEntity(level, it) }
        item = null
        hold(null)
    }

    private fun reclaim(after: Int): Boolean {
        if (after == dismountAt) stepOff()
        if (brokenAt < 0) {
            if (after >= nextHit) punch(after)
            return after >= GIVE_UP_TICKS
        }
        if (collectedAt < 0) {
            if (after >= brokenAt + itemWait) reach(after)
            return after >= GIVE_UP_TICKS
        }
        if (cart && covered != null) {
            if (after == collectedAt + 1) equip()
            if (after >= collectedAt + KEEP_TICKS) mine(after)
            return after >= GIVE_UP_TICKS
        }
        return after >= collectedAt + KEEP_TICKS
    }

    private fun mine(after: Int) {
        if (mined % SWING_TICKS == 0) {
            swing()
            if (pickaxe.railTicks > 1) railSound(LobbyKit.Rail.HIT)
        }
        mined++
        if (mined < pickaxe.railTicks) {
            crack(mined * CRACK_STAGES / pickaxe.railTicks)
            return
        }
        crack(NO_CRACK)
        railSound(LobbyKit.Rail.BREAK)
        LobbyKit.shatter(level, pos, level.getBlockState(pos))
        drain()
        //? if > 1.8.9
        item = spill(ItemStack(Items.RAIL))
        brokenAt = after
        collectedAt = -1
        flown = 0
    }

    private fun equip() {
        //? if > 1.8.9
        hold(pickaxe.stack())
    }

    private fun crack(stage: Int) {
        if (mined > 0) LobbyKit.crack(level, avatar, pos, stage)
    }

    private fun railSound(rail: LobbyKit.Rail) = LobbyKit.rail(rail)

    private fun scoop() {
        drain()
        draw()
        swing()
        sound(LobbyKit.Cue.BUCKET_FILL)
    }

    private fun stepOff() {
        val vehicle = boat ?: return
        dismount()
        stand = listOf(side.scale(-1.0), side).map { spot.add(it.x * BESIDE, 0.0, it.z * BESIDE) }.firstOrNull(::open) ?: spot
        val yaw = Math.toDegrees(atan2(-(vehicle.x - stand.x), vehicle.z - stand.z)).toFloat()
        turned = yaw.takeIf { stand != spot }
        stepped = stand != spot
        avatar.place(stand, turned ?: avatar.yBodyRot)
        avatar.setOldPosAndRot()
    }

    private fun reach(after: Int) {
        val drop = item ?: run {
            collectedAt = after
            return
        }
        val dx = drop.x - stand.x
        val dz = drop.z - stand.z
        val distance = hypot(dx, dz)
        if (distance > PICKUP_RANGE) {
            val pace = minOf(WALK_PACE, distance - PICKUP_RANGE + REACH_SLACK) / distance
            val step = Vec3(dx * pace, 0.0, dz * pace)
            stand = stand.add(step.x, 0.0, step.z)
            stepped = true
            turned = Math.toDegrees(atan2(-dx, dz)).toFloat()
            avatar.place(stand, turned ?: avatar.yBodyRot)
            avatar.stride(step)
            return
        }
        avatar.stride(null)
        flown++
        if (flown < PICKUP_TICKS) {
            val share = 1.0 / (PICKUP_TICKS - flown + 1)
            LobbyKit.move(drop, drop.x - dx * share, drop.y + (stand.y + CHEST - drop.y) * share, drop.z - dz * share)
            return
        }
        LobbyCompat.removeEntity(level, drop)
        item = null
        flown = 0
        collectedAt = after
        if (mined == 0) draw()
        sound(LobbyKit.Cue.PICKUP)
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
        val charge = charge(after)
        if (hitAt >= 0) wear = (wear - (after - hitAt)).coerceAtLeast(0f)
        wear += (BASE_SHARE + charge * charge * (1f - BASE_SHARE)) * HIT_DAMAGE
        hitAt = after
        sound(if (charge > FULL_STRENGTH) LobbyKit.Cue.PUNCH_FULL else LobbyKit.Cue.PUNCH)
        nextHit = after + HIT_GAPS.random()
        if (wear <= BREAK_DAMAGE) {
            rock(vehicle)
            return
        }
        brokenAt = after
        discard()
        item = spill(tool())
    }

    private fun charge(after: Int): Float {
        //? if > 1.8.9 {
        if (hitAt < 0) return 1f
        return ((after - hitAt + HALF_TICK) / ATTACK_DELAY).coerceAtMost(1f)
        //?} else {
        /*return 1f
        *///?}
    }

    private fun rock(vehicle: Entity) {
        val direction = if (hits % 2 == 0) 1 else -1
        //? if > 1.8.9 {
        val hull = vehicle as? VehicleEntity ?: return
        hull.hurtDir = direction
        hull.hurtTime = ROCK_TICKS
        hull.damage = wear
        //?} else {
        /*val hull = vehicle as? BoatEntity ?: return
        hull.damagedSwingDirection = direction
        hull.damagedTimer = ROCK_TICKS
        hull.damage = wear
        *///?}
    }

    private fun spill(stack: ItemStack): Entity =
        LobbyKit.drop(level, stack, spot.x, spot.y + SPILL_HEIGHT, spot.z, Random.nextDouble(-SPILL, SPILL), SPILL_UP, Random.nextDouble(-SPILL, SPILL))

    private fun tool(): ItemStack {
        val bucket = if (mistake) Items.LAVA_BUCKET else Items.WATER_BUCKET
        //? if > 1.8.9 {
        if (cart) return ItemStack(Items.MINECART)
        return ItemStack(if (nether) Items.OAK_BOAT else bucket)
        //?} else {
        /*return ItemStack(if (nether) Items.BOAT else bucket)
        *///?}
    }

    private fun launch(): Entity? {
        //? if > 1.8.9 {
        val tag = CompoundTag()
        //? if >= 1.21.4 {
        tag.putString("id", if (cart) "minecraft:minecart" else "minecraft:oak_boat")
        //?} else {
        /*tag.putString("id", if (cart) "minecraft:minecart" else "minecraft:boat")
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

    private fun set(state: BlockState) = LobbyKit.set(level, pos, state)

    private fun hold(stack: ItemStack?) = avatar.hand(stack)

    private fun swing() = LobbyKit.swing(avatar)

    private fun sound(cue: LobbyKit.Cue) = LobbyKit.play(cue)

    companion object {
        private const val LOOK_DOWN = 80f
        private const val LOOK_AT_BOAT = 45f
        private const val HIT_DAMAGE = 10f
        private const val BREAK_DAMAGE = 40f
        private const val BASE_SHARE = 0.2f
        private const val HALF_TICK = 0.5f
        private const val ATTACK_DELAY = 5f
        private const val FULL_STRENGTH = 0.9f
        private const val FLOW_DELAY = 5
        private const val ROCK_TICKS = 10
        private const val BESIDE = 1.25
        private const val PICKUP_RANGE = 1.3
        private const val REACH_SLACK = 0.05
        private const val WALK_PACE = 0.2158
        private const val PICKUP_TICKS = 3
        private const val CHEST = 0.8
        private const val SWING_TICKS = 4
        private const val CRACK_STAGES = 10
        private const val NO_CRACK = -1
        private const val KEEP_TICKS = 4
        private const val GIVE_UP_TICKS = 200
        private const val SPILL = 0.1
        private const val SPILL_UP = 0.2
        private const val SPILL_HEIGHT = 0.25
        private const val LAVA_SURFACE = 0.65
        private const val SCAN_DEPTH = 384
        private const val FUMBLE_TICKS = 20
        private val HIT_GAPS = listOf(2, 3, 3, 4, 4, 4)
        //? if = 1.8.9
        /*private const val BOAT_ID = -0x424F4154*/

        fun pickedUp() = LobbyKit.play(LobbyKit.Cue.PICKUP)

        private fun railFits(level: ClientLevel, at: Vec3): Boolean {
            //? if > 1.8.9 {
            val below = LobbyCompat.blockAt(at.x, at.y, at.z).below()
            return !level.getBlockState(below).getCollisionShape(level, below).isEmpty && LobbyOdds.roll("minecart", LobbyOdds.minecartSave)
            //?} else {
            /*return false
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
            return LobbyClutch(level, avatar, to, netherScene(), side, burning, from.y - to.y, !burning && railFits(level, to))
        }
    }
}
//? if = 1.8.9 {
/*private class LobbyBoat(level: ClientLevel, at: Vec3) : BoatEntity(level, at.x, at.y, at.z) {
    fun burn(on: Boolean) = setFlag(0, on)
}
*///?}
