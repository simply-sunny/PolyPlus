package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
//? if > 1.8.9 {
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.LayeredCauldronBlock
//?} else {
/*import net.minecraft.block.Blocks as FeatherBlocks
import net.minecraft.block.CauldronBlock
import net.minecraft.entity.ItemEntity
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
*///?}
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

internal class LobbyBurn(
    private val level: ClientLevel,
    private val avatar: LobbyAvatar,
    private val spot: Vec3,
    private val side: Vec3,
    private val nether: Boolean,
    private val dropBoat: () -> Unit,
    private val scoopLava: () -> Unit,
    private val kit: List<ItemStack>,
) {
    private enum class Phase { TOUCH, DRINK, SWIM, CAULDRON, BUILD, HOP, RECOVER }

    private class Roof(val blocks: List<BlockPos>, val ends: List<Vec3>)

    private val drinks = LobbyOdds.roll("fire resistance in lava", LobbyOdds.DRINK_FIRE_RESISTANCE_IN_LAVA)
    private val cauldrons = LobbyOdds.roll("cauldron douse", LobbyOdds.CAULDRON_DOUSE)
    private var phase = Phase.TOUCH
    private var phaseAt = 0
    private var burnUntil = 0
    private var hurtAt = -HURT_GAP
    private var diedAt = 0
    private var shore = spot
    private var goal: Vec3? = null
    private var goalTicks = 0
    private var end = 0
    private var roof: Roof? = null
    private val built = ArrayList<Pair<BlockPos, BlockState>>()
    private var cauldron: BlockPos? = null
    private var meal: LobbyMeal? = null
    private var mealAt = 0
    private var nextMealAt = 0
    private var thrown: ItemEntity? = null
    private var preferred: LobbyMeal? = null
    private var ran: Vec3? = null
    private val loot = ArrayList<ItemEntity>()

    var facing: Float? = null
        private set

    var moved = false
        private set

    var died = false
        private set

    fun takeLoot(): List<ItemEntity> = loot.toList().also { loot.clear() }

    fun pitch(): Float? = when {
        meal == LobbyMeal.HEALING -> LOOK_DOWN
        phase == Phase.BUILD -> LOOK_UP
        phase == Phase.SWIM || phase == Phase.HOP || phase == Phase.CAULDRON -> 0f
        else -> null
    }

    fun tick(after: Int): Boolean {
        if (died) return die(after)
        if (after == FIRE_BREAK_TICKS) dropBoat()
        expose(after)
        if (LobbyHealth.dead) {
            diedAt = after
            return die(after)
        }
        val since = after - phaseAt
        when (phase) {
            Phase.TOUCH -> if (!avatar.riding) enter(if (drinks && !LobbyHealth.fireproof) Phase.DRINK else Phase.SWIM, after)
            Phase.DRINK -> if (drink(since)) enter(Phase.SWIM, after)
            Phase.SWIM -> if (swim(since)) enter(afterSwim(after), after)
            Phase.CAULDRON -> if (douse(since, after)) enter(Phase.RECOVER, after)
            Phase.BUILD -> if (build(since)) enter(Phase.HOP, after)
            Phase.HOP -> when {
                burningOut(after) -> enter(Phase.RECOVER, after)
                molten(avatar.position()) -> enter(Phase.SWIM, after)
                else -> hop(after)
            }
            Phase.RECOVER -> return recover(since, after)
        }
        return false
    }

    fun clear() {
        built.asReversed().forEach { (pos, state) -> LobbyKit.set(level, pos, state) }
        built.clear()
        cauldron = null
        thrown?.let { LobbyCompat.removeEntity(level, it) }
        thrown = null
        loot.forEach { LobbyCompat.removeEntity(level, it) }
        loot.clear()
        avatar.burn(false)
        avatar.isSprinting = false
        avatar.keel(0)
        avatar.gone = false
        avatar.hand(null)
    }

    private fun enter(next: Phase, after: Int) {
        phase = next
        phaseAt = after + 1
        facing = null
        goal = null
        goalTicks = 0
        avatar.isSprinting = false
        if (next == Phase.SWIM) {
            shore = refuge()
            moved = true
        }
        if (phase != Phase.TOUCH && phase != Phase.DRINK && phase != Phase.SWIM) scoopLava()
        if (next == Phase.CAULDRON || next == Phase.BUILD) {
            meal = null
            avatar.hand(null)
        }
    }

    private fun burningOut(after: Int): Boolean = after >= burnUntil || LobbyHealth.fireproof

    private fun afterSwim(after: Int): Phase {
        if (burningOut(after)) return Phase.RECOVER
        if (built.isNotEmpty()) return Phase.HOP
        if (cauldrons) {
            cauldron = beside()
            if (cauldron != null) return Phase.CAULDRON
        }
        if (burnUntil - after < WORTH_BUILDING) return Phase.HOP
        roof = site()
        return if (roof != null) Phase.BUILD else Phase.HOP
    }

    private fun expose(after: Int) {
        val at = avatar.position()
        val lava = molten(at)
        val fire = alight(at)
        if (lava) burnUntil = after + LAVA_BURN_TICKS
        if (fire) burnUntil = maxOf(burnUntil, after + FIRE_BURN_TICKS)
        val burning = after < burnUntil
        val gap = if (lava || fire) HURT_GAP else AFTERBURN_GAP
        if (!LobbyHealth.fireproof && burning && after - hurtAt >= gap) {
            hurtAt = after
            if (lava) LobbyKit.play(LobbyKit.Cue.BURNT)
            LobbyHealth.damage(if (lava) LAVA_DAMAGE else FIRE_DAMAGE)
            avatar.flinch()
            LobbyKit.play(LobbyKit.Cue.HURT)
        }
        avatar.burn(burning)
    }

    private fun molten(at: Vec3): Boolean = level.getBlockState(LobbyCompat.blockAt(at.x, at.y + FEET, at.z)).`is`(Blocks.LAVA)

    private fun alight(at: Vec3): Boolean {
        val state = level.getBlockState(LobbyCompat.blockAt(at.x, at.y + FEET, at.z))
        return state.`is`(Blocks.FIRE) || state.`is`(Blocks.SOUL_FIRE)
    }

    private fun drink(since: Int): Boolean {
        if (since == 0) avatar.hand(LobbyMeal.FIRE_RESISTANCE.stack())
        avatar.paddle(avatar.yBodyRot, 0f, molten(avatar.position()))
        if (since % BITE_EVERY == 0 && since < EAT_TICKS) LobbyKit.play(LobbyKit.Cue.DRINK)
        if (since < EAT_TICKS) return false
        LobbyMeal.FIRE_RESISTANCE.consume()
        avatar.hand(null)
        return true
    }

    private fun swim(since: Int): Boolean {
        val at = avatar.position()
        val wading = molten(at)
        if (!wading && !alight(at) && avatar.grounded && distance(at, shore) <= ARRIVE) return true
        if (since >= SWIM_LIMIT) {
            avatar.place(shore, avatar.yBodyRot)
            return true
        }
        steerTo(shore, 1f, wading)
        return false
    }

    private fun steerTo(target: Vec3, pace: Float, lift: Boolean) {
        val at = avatar.position()
        val yaw = Math.toDegrees(atan2(-(target.x - at.x), target.z - at.z)).toFloat()
        facing = yaw
        avatar.paddle(yaw, pace, lift)
    }

    private fun distance(from: Vec3, to: Vec3): Double = hypot(to.x - from.x, to.z - from.z)

    private fun hop(after: Int) {
        chew(after)
        val eating = meal != null
        val at = avatar.position()
        var target = goal
        if (target == null || ++goalTicks > GOAL_TICKS || distance(at, target) <= ARRIVE) {
            val under = roof
            target = if (under != null) under.ends[end++ % under.ends.size] else spots().filter { clearTo(at, it) }.randomOrNull() ?: return
            goal = target
            goalTicks = 0
        }
        val sprinting = !eating
        avatar.isSprinting = sprinting
        if (sprinting && (roof != null || avatar.bumped || Random.nextDouble() < HOP_CHANCE) && avatar.leapUp()) {
            LobbyHealth.exhaust(SPRINT_JUMP_EXHAUSTION)
        }
        val before = ran
        if (sprinting && before != null) LobbyHealth.exhaust(distance(before, at).toFloat() * SPRINT_EXHAUSTION)
        ran = at
        steerTo(target, if (eating) EATING_PACE else 1f, false)
    }

    private fun chew(after: Int) {
        val current = meal
        if (current == null) {
            if (after < nextMealAt || LobbyHealth.full) return
            nextMealAt = after + MEAL_GAP
            val next = preferred ?: LobbyMeal.roll(LobbyHealth.health <= DIRE_HEALTH)
            if (!next.edible) return
            meal = next
            mealAt = after
        }
        val eating = meal ?: return
        val since = after - mealAt
        if (if (eating == LobbyMeal.HEALING) splash(eating, since) else eat(eating, since)) {
            meal = null
            nextMealAt = after + MEAL_GAP
        }
    }

    private fun eat(food: LobbyMeal, since: Int): Boolean {
        if (since == 0) avatar.hand(food.stack())
        if (since < EAT_TICKS && since % BITE_EVERY == 0) {
            if (!food.drunk) avatar.crumbs(food.stack())
            LobbyKit.play(if (food.drunk) LobbyKit.Cue.DRINK else LobbyKit.Cue.EAT)
        }
        if (since < EAT_TICKS) return false
        food.consume()
        avatar.hand(null)
        if (!food.drunk) LobbyKit.play(LobbyKit.Cue.BURP)
        return true
    }

    private fun splash(potion: LobbyMeal, since: Int): Boolean {
        if (since == 0) avatar.hand(potion.stack())
        if (since == THROW_TICKS) {
            LobbyKit.swing(avatar)
            avatar.hand(null)
            LobbyKit.play(LobbyKit.Cue.THROW)
            val at = avatar.position()
            thrown = LobbyKit.drop(level, potion.stack(), at.x, at.y + THROW_HEIGHT, at.z, 0.0, -THROW_SPEED, 0.0)
        }
        if (since < SHATTER_TICKS) return false
        thrown?.let { LobbyCompat.removeEntity(level, it) }
        thrown = null
        shatter()
        potion.consume()
        return true
    }

    private fun shatter() {
        val at = LobbyCompat.blockAt(avatar.position())
        //? if > 1.8.9 {
        level.levelEvent(INSTANT_SPLASH_EVENT, at, HEAL_COLOR)
        //?} else {
        /*level.doEvent(LEGACY_SPLASH_EVENT, at, LEGACY_HEAL_POTION)
        *///?}
    }

    private fun site(): Roof? {
        val step = if (abs(side.x) >= abs(side.z)) 1 to 0 else 0 to 1
        val length = Random.nextInt(3, 5)
        val at = avatar.position()
        val ground = ceil(spot.y)
        val near = (-SITE_REACH..SITE_REACH).flatMap { x ->
            (-SITE_REACH..SITE_REACH).map { z -> Vec3(floor(at.x) + x + 0.5, ground, floor(at.z) + z + 0.5) }
        }
        fun far(base: Vec3) = Vec3(base.x + step.first * (length - 1), base.y, base.z + step.second * (length - 1))
        val home = avatar.rest.pos
        fun behind(cell: Vec3): Boolean = (cell.x - home.x) * side.z - (cell.z - home.z) * side.x >= -IN_FRONT
        val found = near.sortedBy { distance(at, it) }.firstOrNull { base ->
            behind(Vec3(base.x - step.first, base.y, base.z - step.second)) && behind(far(base)) &&
                (clearTo(at, base) || clearTo(at, far(base))) &&
                (-1..length).all { i -> (0..ROOF_HEIGHT).all { up -> open(Vec3(base.x + step.first * i, base.y, base.z + step.second * i), up) } }
        } ?: return null
        fun cell(i: Int, up: Int) = LobbyCompat.blockAt(found.x + step.first * i, found.y + up + FEET, found.z + step.second * i)
        val pillar = (0..ROOF_HEIGHT).map { cell(-1, it) }
        val roofing = (0 until length).map { cell(it, ROOF_HEIGHT) }
        val ends = listOf(far(found), found).let { if (clearTo(at, it.first())) it else it.reversed() }
        return Roof(pillar + roofing, ends)
    }

    private fun build(since: Int): Boolean {
        val blocks = roof?.blocks ?: return true
        if (since == 0) avatar.hand(roofing())
        if (since % PLACE_EVERY != 0) return false
        val pos = blocks.getOrNull(since / PLACE_EVERY) ?: run {
            avatar.hand(null)
            return true
        }
        place(pos, if (nether) Blocks.NETHERRACK.defaultBlockState() else Blocks.COBBLESTONE.defaultBlockState())
        val at = avatar.position()
        facing = Math.toDegrees(atan2(-(pos.x + 0.5 - at.x), pos.z + 0.5 - at.z)).toFloat()
        return false
    }

    private fun roofing(): ItemStack {
        //? if > 1.8.9 {
        return ItemStack(if (nether) Blocks.NETHERRACK else Blocks.COBBLESTONE)
        //?} else {
        /*return ItemStack(if (nether) FeatherBlocks.NETHERRACK else FeatherBlocks.COBBLESTONE)
        *///?}
    }

    private fun place(pos: BlockPos, state: BlockState) {
        built += pos to level.getBlockState(pos)
        LobbyKit.set(level, pos, state)
        LobbyKit.swing(avatar)
        LobbyKit.play(LobbyKit.Cue.PLACE)
    }

    private fun mine(): Boolean {
        val (pos, state) = built.removeLastOrNull() ?: return false
        LobbyKit.set(level, pos, state)
        LobbyKit.swing(avatar)
        LobbyKit.play(LobbyKit.Cue.PLACE)
        return true
    }

    private fun beside(): BlockPos? {
        val at = avatar.position()
        return listOf(side, side.scale(-1.0))
            .map { Vec3(at.x + it.x * BESIDE, ceil(spot.y), at.z + it.z * BESIDE) }
            .firstOrNull(::open)
            ?.let { LobbyCompat.blockAt(it.x, it.y + FEET, it.z) }
    }

    private fun douse(since: Int, after: Int): Boolean {
        val pos = cauldron ?: return true
        val middle = Vec3(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5)
        if (since == 0) avatar.hand(ItemStack(Items.CAULDRON))
        if (since == PLACE_EVERY) place(pos, Blocks.CAULDRON.defaultBlockState())
        if (since == PLACE_EVERY * 2) avatar.hand(ItemStack(Items.WATER_BUCKET))
        if (since == PLACE_EVERY * 3) {
            LobbyKit.set(level, pos, water(FULL_CAULDRON))
            avatar.hand(ItemStack(Items.BUCKET))
            LobbyKit.swing(avatar)
            LobbyKit.play(LobbyKit.Cue.BUCKET_EMPTY)
        }
        if (since <= PLACE_EVERY * 4) return false
        if (since < DOUSE_TICKS) {
            avatar.hand(null)
            if (distance(avatar.position(), middle) > ARRIVE) {
                avatar.leapUp()
                steerTo(middle, 0.6f, false)
            }
            return false
        }
        if (since == DOUSE_TICKS) {
            avatar.place(middle.add(0.0, CAULDRON_FLOOR, 0.0), avatar.yBodyRot)
            burnUntil = after
            avatar.burn(false)
            LobbyKit.set(level, pos, water(FULL_CAULDRON - 1))
            LobbyKit.play(LobbyKit.Cue.EXTINGUISH)
        }
        return since >= DOUSE_TICKS + SOAK_TICKS
    }

    private fun water(amount: Int): BlockState {
        //? if > 1.8.9 {
        return Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, amount)
        //?} else {
        /*return FeatherBlocks.CAULDRON.defaultState().set(CauldronBlock.LEVEL, amount)
        *///?}
    }

    private fun recover(since: Int, after: Int): Boolean {
        if (built.isNotEmpty()) {
            if (since % PLACE_EVERY == 0) mine()
            return false
        }
        cauldron = null
        if (since < SETTLE) return false
        if (meal == null && (LobbyHealth.full || since > SETTLE + EAT_TICKS)) return true
        chew(after)
        return meal == null && since > SETTLE + MEAL_GAP
    }

    private fun die(after: Int): Boolean {
        val since = after - diedAt
        if (since == 0) {
            died = true
            LobbyHealth.restore()
            dropBoat()
            meal = null
            avatar.hand(null)
            LobbyKit.play(LobbyKit.Cue.DEATH)
            scatter()
        }
        if (since <= TOPPLE_TICKS) avatar.keel(since)
        if (since == TOPPLE_TICKS) {
            avatar.poof()
            avatar.gone = true
            avatar.burn(false)
        }
        consumeLoot()
        return since >= TOPPLE_TICKS + AWAY_TICKS
    }

    private fun scatter() {
        val at = avatar.position()
        kit.forEach { stack ->
            val angle = Random.nextDouble(0.0, 2.0 * PI)
            val speed = Random.nextDouble(SCATTER_MIN, SCATTER_MAX)
            loot += LobbyKit.drop(level, stack, at.x, at.y + THROW_HEIGHT, at.z, cos(angle) * speed, SPILL_UP, sin(angle) * speed)
        }
    }

    private fun consumeLoot() {
        loot.removeAll { item ->
            val here = level.getBlockState(LobbyCompat.blockAt(item.position()))
            val burnt = here.`is`(Blocks.LAVA) || here.`is`(Blocks.FIRE) || here.`is`(Blocks.SOUL_FIRE)
            if (burnt) {
                LobbyCompat.removeEntity(level, item)
                LobbyKit.play(LobbyKit.Cue.BURNT)
            }
            burnt
        }
    }

    private fun refuge(): Vec3 {
        val at = avatar.position()
        val ground = ceil(spot.y)
        val cells = (-SHORE_SEARCH..SHORE_SEARCH).flatMap { x ->
            (-SHORE_SEARCH..SHORE_SEARCH).map { z -> Vec3(floor(spot.x) + x + 0.5, ground, floor(spot.z) + z + 0.5) }
        }
        return cells.filter(::open).minByOrNull { distance(at, it) } ?: spot
    }

    private fun spots(): List<Vec3> {
        val home = avatar.rest.pos
        return (-ROAM..ROAM).flatMap { x ->
            (-ROAM..ROAM).map { z -> Vec3(floor(home.x) + x + 0.5, home.y, floor(home.z) + z + 0.5) }
        }.filter(::open)
    }

    private fun clearTo(from: Vec3, to: Vec3): Boolean = (1..PATH_SAMPLES).all {
        val share = it.toDouble() / PATH_SAMPLES
        open(Vec3(from.x + (to.x - from.x) * share, to.y, from.z + (to.z - from.z) * share))
    }

    private fun open(at: Vec3): Boolean = open(at, 0)

    private fun open(at: Vec3, up: Int): Boolean {
        val here = LobbyCompat.blockAt(at.x, at.y + up + FEET, at.z)
        val state = level.getBlockState(here)
        val alight = state.`is`(Blocks.FIRE) || state.`is`(Blocks.SOUL_FIRE)
        if (alight || !state.canBeReplaced() || !state.fluidState.isEmpty) return false
        return up > 0 || !level.getBlockState(here.below()).canBeReplaced()
    }

    private companion object {
        const val LAVA_DAMAGE = 4f
        const val FIRE_DAMAGE = 1f
        const val HURT_GAP = 10
        const val AFTERBURN_GAP = 20
        const val LAVA_BURN_TICKS = 300
        const val FIRE_BURN_TICKS = 160
        const val FIRE_BREAK_TICKS = 5
        const val FEET = 0.1
        const val ARRIVE = 0.45
        const val SHORE_SEARCH = 5
        const val SWIM_LIMIT = 300
        const val EAT_TICKS = 32
        const val BITE_EVERY = 4
        const val EATING_PACE = 0.35f
        const val MEAL_GAP = 40
        const val DIRE_HEALTH = 5f
        const val ROAM = 3
        const val GOAL_TICKS = 30
        const val HOP_CHANCE = 0.12
        const val PATH_SAMPLES = 8
        const val ROOF_HEIGHT = 2
        const val SITE_REACH = 4
        const val IN_FRONT = 0.5
        const val PLACE_EVERY = 4
        const val WORTH_BUILDING = 100
        const val SPRINT_JUMP_EXHAUSTION = 0.2f
        const val SPRINT_EXHAUSTION = 0.1f
        const val BESIDE = 1.25
        const val FULL_CAULDRON = 3
        const val DOUSE_TICKS = 36
        const val SOAK_TICKS = 16
        const val CAULDRON_FLOOR = 0.3
        const val SETTLE = 6
        const val LOOK_DOWN = 80f
        const val LOOK_UP = -25f
        const val THROW_TICKS = 8
        const val SHATTER_TICKS = 13
        const val THROW_HEIGHT = 1.3
        const val THROW_SPEED = 0.15
        const val TOPPLE_TICKS = 20
        const val AWAY_TICKS = 40
        const val SCATTER_MIN = 0.12
        const val SCATTER_MAX = 0.3
        const val SPILL_UP = 0.2
        //? if > 1.8.9 {
        const val INSTANT_SPLASH_EVENT = 2007
        const val HEAL_COLOR = 0xF82423
        //?} else {
        /*const val LEGACY_SPLASH_EVENT = 2002
        const val LEGACY_HEAL_POTION = 16453
        *///?}
    }
}
