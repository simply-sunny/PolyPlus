package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
//? if > 1.8.9 {
import com.mojang.authlib.GameProfile
import kotlinx.coroutines.launch
import net.minecraft.core.Direction
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.block.DirectionalBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.state.BlockState
import org.polyfrost.polyplus.client.PolyPlusClient
import org.polyfrost.polyplus.client.cosmetics.MojangSkinService
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.polyfrost.polyplus.client.cosmetics.access.PlayerEmotesAccess
import org.polyfrost.polyplus.client.emotes.Emote
import org.polyfrost.polyplus.client.emotes.EmoteBundles
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
//?}

/** Someone or something else catching the avatar, in place of the water bucket or boat */
internal interface LobbySave {
    /** Ticks before landing at which [deploy] runs */
    val lead: Int get() = 3

    /** How far above the ground the fall ends */
    val catchHeight: Double get() = 0.0

    val facing: Float? get() = null

    val moved: Boolean get() = false

    /** Set on impact when the fall killed the avatar */
    val lethal: Boolean get() = false

    fun deploy()

    fun falling(remaining: Int) = Unit

    fun impact()

    fun tick(after: Int): Boolean

    fun clear()
}

internal object LobbySaves {
    private const val FIRST_NPC_ID = 0x4E504300

    private val owned = HashSet<Entity>()

    var friends: List<LobbyAvatar> = emptyList()

    fun owns(entity: Entity): Boolean = entity in owned && entity !is LobbyAvatar

    fun roll(level: ClientLevel, avatar: LobbyAvatar, spot: Vec3, side: Vec3, lava: Boolean, burning: Boolean): LobbySave? {
        //? if > 1.8.9 {
        if (lava && LobbyOdds.roll("strider", LobbyOdds.striderSave)) return Strider(level, avatar, spot, side)
        if (burning) return null
        if (LobbyOdds.roll("Mumbo", LobbyOdds.mumboSave)) Redstoner.make(level, avatar, spot, side)?.let { return it }
        if (LobbyOdds.roll("Judelow", LobbyOdds.judelowSave)) return Trapper(level, avatar, spot, side)
        if (LobbyOdds.roll("iron golem", LobbyOdds.ironGolemSave)) return Golem(level, avatar, spot, side)
        val friend = friends.filter { it.arrival == LobbyAvatar.Arrival.LANDED && !it.spectral && !it.dismissed }
            .minByOrNull { hypot(it.position().x - spot.x, it.position().z - spot.z) }
        if (friend != null && LobbyOdds.roll("friend", LobbyOdds.friendSave)) return Friend(level, avatar, friend, spot, side)
        //?}
        return null
    }

    //? if > 1.8.9 {
    private val identities = ConcurrentHashMap<String, UUID>()
    private var nextId = FIRST_NPC_ID

    /** A bystander with that player's skin, or a default one until it loads */
    fun npc(level: ClientLevel, name: String, at: Vec3, yaw: Float): LobbyAvatar {
        // A repeated ID would be refused by the level
        val stand = UUID.randomUUID()
        if (!identities.containsKey(name)) PolyPlusClient.SCOPE.launch {
            MojangSkinService.uuidForName(name).getOrNull()?.let { identities[name] = it }
        }
        val made = LobbyAvatar(level, GameProfile(stand, name), name, false, LobbySlot(at, yaw)) {
            LobbyFriends.skin(LobbyFriend(identities[name] ?: stand, name))
        }
        made.id = nextId++
        LobbyCompat.snapEntity(made, at, yaw)
        level.addEntity(made)
        owned += made
        made.halt()
        return made
    }

    private fun run(who: LobbyAvatar, to: Vec3) = who.travel(LobbyFetch.WalkTo(LobbyScene.tick(), listOf(to)))

    private fun free(level: ClientLevel, pos: BlockPos): Boolean = level.getBlockState(pos).let { it.canBeReplaced() && it.fluidState.isEmpty }

    // Blocks set for a scene and put back the way they were
    private class Props(private val level: ClientLevel) {
        private val before = LinkedHashMap<BlockPos, BlockState>()

        fun set(pos: BlockPos, state: BlockState) {
            before.putIfAbsent(pos, level.getBlockState(pos))
            LobbyKit.set(level, pos, state)
        }

        fun restore() {
            before.entries.reversed().forEach { LobbyKit.set(level, it.key, it.value) }
            before.clear()
        }
    }

    // Places a piston, a slime block and a redstone block; the piston shoves the slime under the avatar, who bounces
    private class Redstoner private constructor(
        private val level: ClientLevel,
        private val avatar: LobbyAvatar,
        private val spot: Vec3,
        private val side: Vec3,
        private val land: BlockPos,
        private val way: Direction,
    ) : LobbySave {
        private val props = Props(level)
        private var mumbo: LobbyAvatar? = null
        private val slime = land.relative(way)
        private val piston = land.relative(way, 2)
        private val power = land.relative(way, 3)
        private val post = Vec3(power.x + 0.5, land.y.toDouble(), power.z + 0.5).add(-side.z * 1.2, 0.0, side.x * 1.2)
        private var ticks = 0
        private var speed = 0.0
        private var height = 1.0
        private var bounces = 0
        private var rested = -1

        override val lead = Int.MAX_VALUE
        override val catchHeight = 1.0

        override var moved = false
            private set

        override fun deploy() {
            val from = post.add(way.stepX * ENTRANCE, 0.0, way.stepZ * ENTRANCE)
            mumbo = npc(level, "Mumbo", from, 0f).also { run(it, post) }
        }

        override fun falling(remaining: Int) {
            ticks++
            val builder = mumbo ?: return
            // Placed on a schedule, but all of it before the avatar arrives
            if (ticks == PISTON_AT || remaining <= SLIME_AT + 4) place(builder, piston, piston(false), ItemStack(Items.PISTON))
            if (ticks == SLIME_ON || remaining <= SLIME_AT + 2) place(builder, slime, Blocks.SLIME_BLOCK.defaultBlockState(), ItemStack(Items.SLIME_BLOCK))
            if (remaining <= SLIME_AT) fire(builder)
        }

        override fun impact() {
            fire(mumbo ?: return)
            speed = BOUNCE
            LobbyKit.play(LobbyKit.Cue.SLIME)
        }

        override fun tick(after: Int): Boolean {
            val builder = mumbo ?: return true
            val top = land.y + 1.0
            if (rested < 0) {
                speed = (speed - GRAVITY) * DRAG
                height += speed
                if (height <= 1.0) {
                    height = 1.0
                    speed = -speed * SPRING
                    LobbyKit.play(LobbyKit.Cue.SLIME)
                    if (++bounces >= BOUNCES) rested = after
                }
                avatar.place(Vec3(land.x + 0.5, land.y + height, land.z + 0.5), avatar.yBodyRot)
                return false
            }
            val since = after - rested
            if (since == 6) {
                val down = Vec3(land.x + 0.5 - way.stepX * 1.0, spot.y, land.z + 0.5 - way.stepZ * 1.0)
                avatar.place(down, avatar.yBodyRot)
                avatar.setOldPosAndRot()
                moved = true
                LobbyEntrance.wave(builder)
            }
            if (since == 6) avatar.place(Vec3(avatar.position().x, top - 1.0, avatar.position().z), avatar.yBodyRot)
            if (since == PACK_UP) {
                LobbyKit.swing(builder)
                LobbyKit.play(LobbyKit.Cue.PLACE)
                props.restore()
                builder.hand(null)
                run(builder, post.add(way.stepX * ENTRANCE, 0.0, way.stepZ * ENTRANCE))
            }
            return since >= LEAVE_AT
        }

        override fun clear() {
            props.restore()
            dismiss(level, mumbo)
            mumbo = null
        }

        private var fired = false

        private fun fire(builder: LobbyAvatar) {
            if (fired) return
            place(builder, piston, piston(false), ItemStack(Items.PISTON))
            place(builder, slime, Blocks.SLIME_BLOCK.defaultBlockState(), ItemStack(Items.SLIME_BLOCK))
            fired = true
            place(builder, power, Blocks.REDSTONE_BLOCK.defaultBlockState(), ItemStack(Items.REDSTONE_BLOCK))
            props.set(piston, piston(true))
            props.set(slime, Blocks.PISTON_HEAD.defaultBlockState().setValue(DirectionalBlock.FACING, way.opposite))
            props.set(land, Blocks.SLIME_BLOCK.defaultBlockState())
            LobbyKit.play(LobbyKit.Cue.PISTON)
        }

        private val laid = HashSet<BlockPos>()

        private fun place(builder: LobbyAvatar, pos: BlockPos, state: BlockState, item: ItemStack) {
            if (!laid.add(pos)) return
            builder.hand(item)
            LobbyKit.swing(builder)
            LobbyKit.play(LobbyKit.Cue.PLACE)
            props.set(pos, state)
        }

        private fun piston(out: Boolean): BlockState =
            Blocks.PISTON.defaultBlockState().setValue(DirectionalBlock.FACING, way.opposite).setValue(PistonBaseBlock.EXTENDED, out)

        companion object {
            private const val ENTRANCE = 4.0
            private const val PISTON_AT = 3
            private const val SLIME_ON = 6
            private const val SLIME_AT = 2
            private const val BOUNCE = 0.62
            private const val SPRING = 0.72
            private const val BOUNCES = 3
            private const val GRAVITY = 0.08
            private const val DRAG = 0.98
            private const val PACK_UP = 26
            private const val LEAVE_AT = 52

            fun make(level: ClientLevel, avatar: LobbyAvatar, spot: Vec3, side: Vec3): Redstoner? {
                val land = LobbyCompat.blockAt(spot.x, spot.y + 0.1, spot.z)
                val ways = Direction.Plane.HORIZONTAL.sortedBy { it.stepX * side.x + it.stepZ * side.z }
                val way = ways.firstOrNull { d -> (0..3).all { free(level, land.relative(d, it)) } } ?: return null
                return Redstoner(level, avatar, spot, side, land, way)
            }
        }
    }

    // Slips a stalagmite under the avatar, then crouches over it, pleased with himself
    private class Trapper(private val level: ClientLevel, private val avatar: LobbyAvatar, private val spot: Vec3, private val side: Vec3) : LobbySave {
        private val props = Props(level)
        private val land: BlockPos = LobbyCompat.blockAt(spot.x, spot.y + 0.1, spot.z)
        private val beside = spot.add(side.x * -BESIDE, 0.0, side.z * -BESIDE)
        private val away = spot.add(side.x * -ENTRANCE, 0.0, side.z * -ENTRANCE)
        private var judelow: LobbyAvatar? = null
        private var set = false
        private var fell = 0.0

        override val lead = Int.MAX_VALUE
        override val catchHeight = TIP

        override var lethal = false
            private set

        override var moved = false
            private set

        override fun deploy() {
            judelow = npc(level, "Judelow", away, 0f).also { run(it, beside) }
        }

        override fun falling(remaining: Int) {
            fell = maxOf(fell, avatar.position().y - spot.y)
            if (remaining <= SET_AT) arm()
        }

        override fun impact() {
            arm()
            // Vanilla stalagmites count the fall double
            val damage = ceil((fell + 2.0) * 2.0 - 2.0 - 1.0).toFloat().coerceAtLeast(1f)
            LobbyHealth.damage(damage)
            avatar.flinch()
            LobbyKit.play(LobbyKit.Cue.FELL)
            lethal = LobbyHealth.dead
        }

        override fun tick(after: Int): Boolean {
            val trapper = judelow ?: return true
            if (after == HOP_OFF) {
                avatar.place(spot.add(side.x * STEP_OFF, 0.0, side.z * STEP_OFF), avatar.yBodyRot)
                avatar.setOldPosAndRot()
                moved = true
                trapper.hand(null)
            }
            if (after in TAUNT_FROM until TAUNT_TO) trapper.pose = if (after / TAUNT_BEAT % 2 == 0) Pose.CROUCHING else Pose.STANDING
            if (after == TAUNT_TO) {
                trapper.pose = Pose.STANDING
                props.restore()
                run(trapper, away)
            }
            return after >= LEAVE_AT
        }

        override fun clear() {
            props.restore()
            dismiss(level, judelow)
            judelow = null
        }

        private fun arm() {
            if (set || !free(level, land)) return
            val trapper = judelow ?: return
            set = true
            trapper.hand(ItemStack(Items.POINTED_DRIPSTONE))
            LobbyKit.swing(trapper)
            LobbyKit.play(LobbyKit.Cue.PLACE)
            props.set(land, Blocks.POINTED_DRIPSTONE.defaultBlockState())
        }

        private companion object {
            const val BESIDE = 1.4
            const val ENTRANCE = 5.0
            const val SET_AT = 4
            const val TIP = 0.7
            const val STEP_OFF = 0.9
            const val HOP_OFF = 12
            const val TAUNT_FROM = 16
            const val TAUNT_TO = 44
            const val TAUNT_BEAT = 3
            const val LEAVE_AT = 66
        }
    }

    private fun summon(level: ClientLevel, id: String, at: Vec3, yaw: Float): Entity? {
        val tag = CompoundTag()
        tag.putString("id", id)
        val made = runCatching { LobbyEntities.create(level, tag) }.getOrNull() ?: return null
        LobbyCompat.snapEntity(made, at, yaw)
        // Entities hash by ID, which entering assigns
        LobbyEntities.enter(level, made)
        owned += made
        return made
    }

    private fun dismiss(level: ClientLevel, entity: Entity?) {
        if (entity == null) return
        owned -= entity
        LobbyCompat.removeEntity(level, entity)
    }

    // Moved and ticked here, not by the level, so its legs see the movement
    private fun drive(entity: Entity, to: Vec3, yaw: Float) {
        entity.setOldPosAndRot()
        entity.setPos(to)
        entity.setYRot(yaw)
        entity.setYBodyRot(yaw)
        entity.setYHeadRot(yaw)
        entity.tickCount++
        entity.tick()
        entity.setPos(to)
    }

    private fun yawTo(from: Vec3, to: Vec3): Float = Math.toDegrees(atan2(-(to.x - from.x), to.z - from.z)).toFloat()

    private fun toward(from: Vec3, to: Vec3, pace: Double): Vec3 {
        val distance = hypot(to.x - from.x, to.z - from.z)
        if (distance <= pace) return to
        val share = pace / distance
        return Vec3(from.x + (to.x - from.x) * share, from.y + (to.y - from.y) * share, from.z + (to.z - from.z) * share)
    }

    private val cradled: Emote? by lazy {
        val json = """
            {
              "format_version": "1.8.0",
              "animations": {
                "animation.lobby.cradled": {
                  "loop": true,
                  "animation_length": 1.0,
                  "bones": {
                    "root": {"rotation": [0, 0, 78]},
                    "rightArm": {"rotation": [-30, 0, 40]},
                    "leftArm": {"rotation": [-30, 0, -40]},
                    "rightLeg": {"rotation": [-35, 0, 0]},
                    "leftLeg": {"rotation": [-15, 0, 0]}
                  }
                }
              }
            }
        """.trimIndent()
        EmoteBundles.fromAnimations(json) { Identifier.fromNamespaceAndPath("polyplus", "lobby/cradled") }["animation.lobby.cradled"]
    }

    private fun emotes(avatar: LobbyAvatar) = (avatar as PlayerEmotesAccess).`polyplus$emoteController`()

    // Runs in under the avatar, cradles it, dips with the weight, sets it down and offers a poppy
    private class Golem(private val level: ClientLevel, private val avatar: LobbyAvatar, private val spot: Vec3, private val side: Vec3) : LobbySave {
        // Toward the camera: the golem stands behind the avatar and faces front
        private val front = Vec3(-side.z, 0.0, side.x)
        private val stand = spot.add(-front.x * BEHIND, 0.0, -front.z * BEHIND)
        private val start = stand.add(side.x * RUN_IN, 0.0, side.z * RUN_IN)
        private val faceFront = yawTo(stand, stand.add(front))
        private var golem: Entity? = null
        private var at = start

        override val lead = Int.MAX_VALUE
        override val catchHeight = ARMS

        override var facing: Float? = null
            private set

        override var moved = false
            private set

        override fun deploy() {
            golem = summon(level, "minecraft:iron_golem", start, yawTo(start, stand))
        }

        override fun falling(remaining: Int) {
            val body = golem ?: return
            val pace = maxOf(STRIDE, hypot(stand.x - at.x, stand.z - at.z) / maxOf(1, remaining))
            val next = toward(at, stand, pace)
            drive(body, next, if (next == stand) faceFront else yawTo(at, stand))
            at = next
            raise()
        }

        override fun impact() {
            cradled?.let(emotes(avatar)::play)
            LobbyKit.play(LobbyKit.Cue.PLACE)
        }

        override fun tick(after: Int): Boolean {
            val body = golem ?: return true
            if (after <= HOLD_TICKS) {
                val dip = sin(Math.PI * (after.toDouble() / DIP_TICKS).coerceAtMost(1.0)) * DIP
                drive(body, stand.add(0.0, -dip * GOLEM_DIP_SHARE, 0.0), faceFront)
                raise()
                // The cradle lies across the arms, feet to one side
                avatar.place(spot.add(side.x * LIE_SHIFT, ARMS - dip, side.z * LIE_SHIFT), faceFront)
                return false
            }
            if (after == HOLD_TICKS + 1) {
                emotes(avatar).stop()
                val down = spot.add(front.x * SET_DOWN, 0.0, front.z * SET_DOWN)
                avatar.place(down, yawTo(down, stand))
                avatar.setOldPosAndRot()
                facing = yawTo(down, stand)
                moved = true
            }
            if (after == OFFER_AT) event(body, OFFER_POPPY)
            if (after == TAKE_AT) {
                event(body, STOP_OFFERING)
                avatar.hand(ItemStack(Items.POPPY))
                LobbyKit.play(LobbyKit.Cue.PICKUP)
                facing = null
            }
            if (after < LEAVE_AT) {
                drive(body, stand, faceFront)
                return false
            }
            val next = toward(at, start, STRIDE)
            drive(body, next, yawTo(at, start))
            at = next
            return after >= LEAVE_AT + LEAVE_TICKS
        }

        override fun clear() {
            dismiss(level, golem)
            golem = null
            emotes(avatar).stop()
        }

        private fun raise() {
            golem?.let { event(it, SWING_ARMS) }
        }

        private fun event(entity: Entity, id: Byte) = entity.handleEntityEvent(id)

        private companion object {
            const val SWING_ARMS: Byte = 4
            const val OFFER_POPPY: Byte = 11
            const val STOP_OFFERING: Byte = 34
            const val BEHIND = 0.9
            const val RUN_IN = 6.0
            const val STRIDE = 0.22
            const val ARMS = 1.0
            const val LIE_SHIFT = 0.8
            const val DIP = 0.35
            const val GOLEM_DIP_SHARE = 0.3
            const val DIP_TICKS = 12
            const val HOLD_TICKS = 24
            const val SET_DOWN = 0.5
            const val OFFER_AT = 32
            const val TAKE_AT = 52
            const val LEAVE_AT = 62
            const val LEAVE_TICKS = 28
        }
    }

    // Waits on the lava, takes the avatar on its back and walks it ashore
    private class Strider(private val level: ClientLevel, private val avatar: LobbyAvatar, private val spot: Vec3, private val side: Vec3) : LobbySave {
        private var strider: Entity? = null
        private var at = spot
        private var shore = spot
        private var landed = 0

        override val lead = Int.MAX_VALUE
        override val catchHeight = SADDLE

        override var moved = false
            private set

        override fun deploy() {
            shore = ashore() ?: spot
            strider = summon(level, "minecraft:strider", spot, yawTo(spot, shore))
        }

        override fun falling(remaining: Int) {
            strider?.let { drive(it, spot, yawTo(spot, shore)) }
        }

        override fun impact() {
            val mount = strider ?: return
            //? if >= 1.21.10 {
            avatar.startRiding(mount, true, false)
            //?} else {
            /*avatar.startRiding(mount, true)
            *///?}
        }

        override fun tick(after: Int): Boolean {
            val mount = strider ?: return true
            if (landed == 0) {
                val next = if (after < SETTLE) spot else toward(at, shore, PACE)
                drive(mount, next, yawTo(spot, shore))
                at = next
                if (avatar.riding) {
                    avatar.setOldPosAndRot()
                    mount.positionRider(avatar)
                }
                if (next == shore && after >= SETTLE) {
                    landed = after
                    avatar.stopRiding()
                    val off = shore.add(side.x * -STEP_OFF, 0.0, side.z * -STEP_OFF)
                    avatar.place(off, yawTo(off, shore))
                    avatar.setOldPosAndRot()
                    moved = true
                }
                return after >= GIVE_UP
            }
            val next = toward(at, spot, PACE)
            drive(mount, next, yawTo(at, spot))
            at = next
            return next == spot || after >= landed + LEAVE_TICKS
        }

        override fun clear() {
            if (avatar.riding) avatar.stopRiding()
            dismiss(level, strider)
            strider = null
        }

        private fun ashore(): Vec3? {
            val y = ceil(spot.y)
            return (-REACH..REACH).flatMap { x -> (-REACH..REACH).map { z -> Vec3(floor(spot.x) + x + 0.5, y, floor(spot.z) + z + 0.5) } }
                .filter(::firm)
                .minByOrNull { hypot(it.x - spot.x, it.z - spot.z) }
        }

        private fun firm(at: Vec3): Boolean {
            val here = LobbyCompat.blockAt(at.x, at.y + 0.1, at.z)
            val state = level.getBlockState(here)
            return state.isAir && !level.getBlockState(here.below()).getCollisionShape(level, here.below()).isEmpty
        }

        private companion object {
            const val SADDLE = 1.6
            const val SETTLE = 10
            const val PACE = 0.09
            const val STEP_OFF = 0.9
            const val REACH = 5
            const val GIVE_UP = 200
            const val LEAVE_TICKS = 50
        }
    }

    // A party member sprints over, pours water under the avatar, scoops it up and goes back
    private class Friend(
        private val level: ClientLevel,
        private val avatar: LobbyAvatar,
        private val friend: LobbyAvatar,
        private val spot: Vec3,
        private val side: Vec3,
    ) : LobbySave {
        private val beside = spot.add(side.x * -BESIDE, 0.0, side.z * -BESIDE)
        private val pos: BlockPos = LobbyCompat.blockAt(spot)
        private var covered = level.getBlockState(pos)
        private var poured = false

        override val lead = Int.MAX_VALUE

        override fun deploy() {
            friend.hand(ItemStack(Items.WATER_BUCKET))
            friend.travel(LobbyFetch.WalkTo(LobbyScene.tick(), listOf(beside)))
        }

        override fun falling(remaining: Int) {
            if (remaining <= POUR_LEAD) pour()
        }

        override fun impact() = Unit

        override fun tick(after: Int): Boolean {
            if (after == SCOOP_AT && poured) {
                LobbyKit.set(level, pos, covered)
                poured = false
                friend.hand(ItemStack(Items.WATER_BUCKET))
                LobbyKit.swing(friend)
                LobbyKit.play(LobbyKit.Cue.BUCKET_FILL)
            }
            if (after == WAVE_AT) LobbyEntrance.wave(friend)
            if (after < LEAVE_AT) return false
            friend.hand(null)
            LobbyScene.strollHome(friend)
            return true
        }

        override fun clear() {
            if (poured) LobbyKit.set(level, pos, covered)
            poured = false
        }

        // Too far away to make it means no water: they only watch
        private fun pour() {
            if (poured || hypot(friend.position().x - spot.x, friend.position().z - spot.z) > POUR_REACH) return
            covered = level.getBlockState(pos)
            if (!covered.canBeReplaced() || avatar.position().y < spot.y) return
            poured = true
            LobbyKit.set(level, pos, Blocks.WATER.defaultBlockState())
            friend.hand(ItemStack(Items.BUCKET))
            LobbyKit.swing(friend)
            LobbyKit.play(LobbyKit.Cue.BUCKET_EMPTY)
        }

        private companion object {
            const val BESIDE = 1.2
            const val POUR_LEAD = 3
            const val POUR_REACH = 2.6
            const val SCOOP_AT = 8
            const val WAVE_AT = 14
            const val LEAVE_AT = 30
        }
    }
    //?}
}
