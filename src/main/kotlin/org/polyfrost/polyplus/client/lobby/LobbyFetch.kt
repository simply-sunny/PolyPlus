package org.polyfrost.polyplus.client.lobby

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
//? if > 1.8.9 {
import net.minecraft.world.entity.item.ItemEntity
//?} else {
/*import net.minecraft.entity.ItemEntity
*///?}
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

internal class LobbyFetch(private val level: ClientLevel, val avatar: LobbyAvatar, loot: List<ItemEntity>, from: Vec3) {
    private val left = loot.toMutableList()
    private var target: ItemEntity? = null
    private var pause = 0

    init {
        avatar.place(from, avatar.rest.yaw)
        avatar.setOldPosAndRot()
        next()
    }

    fun step(): Boolean {
        if (pause > 0) {
            if (--pause > 0) return false
            avatar.hand(null)
            return next()
        }
        if (avatar.arrival != LobbyAvatar.Arrival.LANDED) return false
        avatar.consumeLanded()
        val item = target ?: return next()
        target = null
        avatar.hand(item.item)
        LobbyCompat.removeEntity(level, item)
        LobbyClutch.pickedUp()
        pause = HOLD_TICKS
        return false
    }

    fun discard() {
        (left + listOfNotNull(target)).forEach { LobbyCompat.removeEntity(level, it) }
        left.clear()
        target = null
        avatar.hand(null)
    }

    private fun next(): Boolean {
        val here = avatar.position()
        while (left.isNotEmpty()) {
            val item = left.minByOrNull { val at = it.position(); hypot(at.x - here.x, at.z - here.z) } ?: break
            left.remove(item)
            val way = path(here, item.position())
            if (way == null) {
                LobbyCompat.removeEntity(level, item)
                continue
            }
            target = item
            avatar.travel(WalkTo(LobbyScene.tick(), way))
            return false
        }
        return true
    }

    private fun path(from: Vec3, to: Vec3): List<Vec3>? {
        val start = LobbyCompat.blockAt(from.x, from.y + 0.5, from.z)
        val goal = LobbyCompat.blockAt(to.x, avatar.rest.pos.y + 0.5, to.z)
        val parents = HashMap<BlockPos, BlockPos>()
        val seen = hashSetOf(start)
        val queue = ArrayDeque(listOf(start))
        var visited = 0
        while (queue.isNotEmpty() && visited++ < SEARCH_LIMIT) {
            val cell = queue.removeAt(0)
            if (abs(cell.x - goal.x) + abs(cell.z - goal.z) <= 1 && abs(cell.y - goal.y) <= 2) {
                val cells = generateSequence(cell) { parents[it] }.toList().asReversed()
                val way = cells.drop(1).map { Vec3(it.x + 0.5, it.y.toDouble(), it.z + 0.5) }
                return if (walkable(goal)) way + Vec3(to.x, goal.y.toDouble(), to.z) else way
            }
            for ((dx, dz) in SIDES) {
                val next = listOf(0, 1, -1).map { cell.offset(dx, it, dz) }.firstOrNull(::walkable) ?: continue
                if (!seen.add(next)) continue
                parents[next] = cell
                queue.add(next)
            }
        }
        return null
    }

    private fun walkable(pos: BlockPos): Boolean {
        val here = level.getBlockState(pos)
        return LobbyStage.canStand(level, pos) && !here.`is`(Blocks.FIRE) && !here.`is`(Blocks.SOUL_FIRE)
    }

    private class WalkTo(start: Long, private val way: List<Vec3>) : LobbyMotion(start) {
        private var next = 0
        private var ticks = 0

        override fun advance(avatar: LobbyAvatar, elapsed: Long): Boolean {
            val from = avatar.position()
            val goal = way.getOrNull(next)
            if (goal == null || ++ticks > GIVE_UP_TICKS) {
                avatar.stride(null)
                return true
            }
            val dx = goal.x - from.x
            val dz = goal.z - from.z
            val distance = hypot(dx, dz)
            if (distance <= REACH) {
                next++
                return false
            }
            val pace = minOf(LobbyEntrance.RUN_SPEED, distance) / distance
            val step = Vec3(dx * pace, (goal.y - from.y) * CLIMB_SHARE, dz * pace)
            avatar.place(from.add(step), Math.toDegrees(atan2(-dx, dz)).toFloat())
            avatar.stride(step)
            return false
        }
    }

    private companion object {
        const val HOLD_TICKS = 5
        const val REACH = 0.3
        const val CLIMB_SHARE = 0.4
        const val GIVE_UP_TICKS = 100
        const val SEARCH_LIMIT = 2000
        val SIDES = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    }
}
