package io.github.meridian.features.impl.slayers

import io.github.meridian.Meridian
import io.github.meridian.features.types.ColorFeature
import io.github.meridian.features.types.SwitchFeature
import io.github.meridian.utils.ESP
import io.github.meridian.utils.SkyblockLocation
import io.github.meridian.utils.userIGN
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB

/*
 * T5 Sven: the boss turns invisible and its soul possesses one of its four pups; that pup has to
 * die before the boss can be hit again. While the boss is hidden, the possessed pup gives itself
 * away two ways:
 *   - the possession animation: the pup dashes, i.e. consecutive move packets that are each
 *     unusually long horizontally (normal pup movement never strings two together);
 *   - a SOUL particle packet with count 2 at the pup's body (the only sign on later possessions,
 *     which skip the animation).
 * Whichever comes first wins. When the boss becomes visible again the possession is over.
 */
object SvenSolver : SwitchFeature(
    name = "Sven Solver",
    description = "Shows you which wolf to kill for Sven slayer.",
    category = "Slayers",
    configKey = "sven_solver",
    subcategory = "Sven",
) {
    private val COLOR_CODES = Regex("§.")
    private val BOSS_NAME = Regex("Sven Packmaster|Packmaster Soul")
    private val PUP_NAME = Regex("(?:Warrior|Ranger|Howling|Explosive) Wolf")
    // "<ign>'s SLAYER BOSS" — on the boss and on each of its pups.
    private val OWNER_TAG = Regex("'s?\\s+SLAYER BOSS")

    private const val DASH_SQ = 0.22 * 0.22
    // Every pup jostles the moment the boss vanishes; those moves aren't the possession.
    private const val HIDE_GRACE_MS = 300L
    private const val PUP_RANGE_SQ = 48.0 * 48.0
    private const val LINE_WIDTH = 4f

    private var boss: Wolf? = null
    private var possessed: Wolf? = null
    private var hiddenAt = 0L
    private var searching = false
    /** Our boss's pups → how many dash-length moves in a row each has just made. */
    private val pups = HashMap<Wolf, Int>()

    init {
        val gate = SkyblockLocation.onSkyblockState

        onTick(gate) { update() }

        onPacket(ClientboundMoveEntityPacket::class.java, gate) { packet ->
            val level = Meridian.mc.level ?: return@onPacket
            syncVisibility(boss ?: return@onPacket)
            if (!searching || !packet.hasPosition()) return@onPacket
            if (System.currentTimeMillis() - hiddenAt <= HIDE_GRACE_MS) return@onPacket
            val wolf = packet.getEntity(level) as? Wolf ?: return@onPacket
            val streak = pups[wolf] ?: return@onPacket
            if (!wolf.isAlive || wolf.isInvisible) return@onPacket

            // Fired before the packet is applied, so the codec's base is still the old position.
            val codec = wolf.positionCodec
            val from = codec.base
            val to = packet.positionDelta.decode(codec).endPosition()
            val dx = to.x - from.x
            val dz = to.z - from.z
            when {
                dx * dx + dz * dz <= DASH_SQ -> pups[wolf] = 0
                streak == 0 -> pups[wolf] = 1
                else -> possess(wolf)
            }
        }

        onPacket(ClientboundLevelParticlesPacket::class.java, gate) { packet ->
            syncVisibility(boss ?: return@onPacket)
            if (!searching) return@onPacket
            if (packet.particle().type != ParticleTypes.SOUL || packet.count() != 2) return@onPacket
            val pup = pups.keys.firstOrNull {
                it.isAlive && !it.isInvisible &&
                    it.distanceToSqr(packet.x(), packet.y() - 0.5, packet.z()) <= 1.0
            } ?: return@onPacket
            possess(pup)
        }

        onRender(gate) { ctx ->
            val target = boss?.takeIf { it.isAlive } ?: return@onRender
            val color = SvenSolverColor.color
            if (!target.isInvisible) {
                drawWolfBox(ctx, target, color)
                return@onRender
            }
            val pup = possessed?.takeIf { it.isAlive } ?: return@onRender
            val p = pup.getPosition(Meridian.mc.deltaTracker.getGameTimeDeltaPartialTick(true))
            drawWolfBox(ctx, pup, color)
            ESP.drawTracer(ctx, p.x, p.y + pup.bbHeight / 2, p.z, color)
        }
    }

    override fun onDeactivate() = reset()

    private fun update() {
        val level = Meridian.mc.level ?: return reset()
        val ign = userIGN ?: return reset()

        val current = boss
        if (current == null || current.isRemoved || !current.isAlive) {
            if (current != null) reset()
            boss = level.entitiesForRendering().firstNotNullOfOrNull { (it as? Wolf)?.takeIf { w -> isOurBoss(w, ign) } }
                ?: return
        }
        val target = boss ?: return
        syncVisibility(target)

        // The host died with the boss still hidden: the soul moved on, find the next host.
        possessed?.let {
            if (it.isRemoved || !it.isAlive) {
                possessed = null
                searching = target.isInvisible
            }
        }
        pups.keys.removeIf { it.isRemoved || !it.isAlive }

        for (ent in level.entitiesForRendering()) {
            if (ent !is Wolf || ent === target || ent in pups || !ent.isAlive) continue
            if (ent.distanceToSqr(target) > PUP_RANGE_SQ) continue
            val lines = tagLines(ent)
            if (lines.none { PUP_NAME in it } || owner(lines) != ign) continue
            pups[ent] = 0
        }
    }

    /**
     * Picks up visibility flips. Called from every hook rather than only on tick: entity data is
     * applied in packet order, so the first move packet after the boss vanishes already sees it
     * invisible, and the hide grace window opens before that move is counted.
     */
    private fun syncVisibility(target: Wolf) {
        if (!target.isInvisible) {
            if (hiddenAt != 0L) {
                hiddenAt = 0L
                possessed = null
                searching = false
            }
            return
        }
        if (hiddenAt != 0L) return
        hiddenAt = System.currentTimeMillis()
        possessed = null
        searching = true
        pups.replaceAll { _, _ -> 0 }
    }

    private fun drawWolfBox(ctx: LevelRenderContext, wolf: Wolf, color: Int) =
        ESP.drawBox(ctx, wolf, color, lineWidth = LINE_WIDTH)

    private fun possess(wolf: Wolf) {
        possessed = wolf
        searching = false
    }

    private fun isOurBoss(wolf: Wolf, ign: String): Boolean {
        if (!wolf.isAlive) return false
        val lines = tagLines(wolf)
        // A pup standing under the hovering boss also picks up the boss's tags.
        return lines.any { BOSS_NAME in it } && lines.none { PUP_NAME in it } && owner(lines) == ign
    }

    private fun owner(lines: List<String>): String? =
        lines.firstOrNull { OWNER_TAG in it }?.substringBefore("'")?.trim()

    /** Nametag stand lines stacked above [mob], color codes stripped. */
    private fun tagLines(mob: Entity): List<String> {
        val box = AABB(mob.x - 0.5, mob.y, mob.z - 0.5, mob.x + 0.5, mob.y + 3.5, mob.z + 0.5)
        return mob.level().getEntitiesOfClass(ArmorStand::class.java, box)
            .mapNotNull { it.customName?.string?.replace(COLOR_CODES, "") }
    }

    private fun reset() {
        boss = null
        possessed = null
        hiddenAt = 0L
        searching = false
        pups.clear()
    }
}

object SvenSolverColor : ColorFeature(
    name = "Sven Solver Color",
    description = "",
    category = "Slayers",
    configKey = "sven_solver_color",
    subcategory = "Sven",
    dependsOn = SvenSolver,
)
