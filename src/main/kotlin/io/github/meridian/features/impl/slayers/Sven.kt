package io.github.meridian.features.impl.slayers

import io.github.meridian.Meridian
import io.github.meridian.features.types.ColorFeature
import io.github.meridian.features.types.SwitchFeature
import io.github.meridian.utils.ESP
import io.github.meridian.utils.SkyblockLocation
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand


object SvenSolver : SwitchFeature(
    name = "Sven T5 Solver",
    description = "Highlights your Sven Packmaster, and the wolf it possesses while it's hidden.",
    category = "Slayers",
    configKey = "sven_t5_solver",
    subcategory = "Sven",
) {
    private val MINION_NAME = Regex("(?:Warrior|Ranger|Howling|Explosive) Wolf")
    private val COLOR_CODES = Regex("\u00a7.")
    private val MINION_OWNER = Regex("(\\w+)'s?\\s+SLAYER BOSS", RegexOption.IGNORE_CASE)

    /** Squared horizontal distance per move packet above which a wolf counts as dashing. */
    private const val DASH_SQ = 0.22 * 0.22
    /** Ignore movement right after the boss hides; every minion jostles at that moment. */
    private const val HIDE_GRACE_MS = 300L
    private const val MINION_RANGE = 48.0
    /** How far below its "Spawned by" tag the boss wolf can stand. */
    private const val BOSS_TAG_DEPTH = 4.0

    private var boss: Wolf? = null
    private var possessed: Wolf? = null
    private var hiddenAt = 0L
    /** Our minions, mapped to how many fast moves in a row each has made. */
    private val minions = HashMap<Wolf, Int>()

    /** Boss is hidden and we don't know (or lost) which minion holds its soul. */
    private var searching = false

    init {
        val gate = SkyblockLocation.onSkyblockState

        onTick(gate) { update() }

        // Visibility flips arrive as entity data. Reacting here rather than on the next tick
        // starts the grace window before any of that tick's minion move packets are counted.
        onPacketApplied(ClientboundSetEntityDataPacket::class.java, gate) { packet ->
            val target = boss ?: return@onPacketApplied
            if (packet.id() != target.id) return@onPacketApplied
            if (!target.isInvisible) {
                possessed = null
                hiddenAt = 0L
                searching = false
                minions.replaceAll { _, _ -> 0 }
                return@onPacketApplied
            }
            if (hiddenAt != 0L) return@onPacketApplied
            hiddenAt = System.currentTimeMillis()
            if (possessed == null) searching = true
        }

        onPacket(ClientboundMoveEntityPacket::class.java, gate) { packet ->
            if (!searching || !packet.hasPosition()) return@onPacket
            if (System.currentTimeMillis() - hiddenAt <= HIDE_GRACE_MS) return@onPacket
            val wolf = packet.getEntity(Meridian.mc.level ?: return@onPacket) as? Wolf ?: return@onPacket
            val streak = minions[wolf] ?: return@onPacket
            if (!wolf.isAlive || wolf.isInvisible) return@onPacket

            val base = wolf.positionCodec.base
            val next = packet.positionDelta.decode(wolf.positionCodec).endPosition()
            val dx = next.x - base.x
            val dz = next.z - base.z

            when {
                dx * dx + dz * dz <= DASH_SQ -> minions[wolf] = 0
                streak == 0 -> minions[wolf] = 1
                else -> possess(wolf)
            }
        }

        onPacket(ClientboundLevelParticlesPacket::class.java, gate) { packet ->
            if (!searching) return@onPacket
            if (packet.particle().type != ParticleTypes.SOUL || packet.count() != 2) return@onPacket
            possess(minions.keys.firstOrNull { wolf ->
                wolf.isAlive && !wolf.isInvisible &&
                    wolf.distanceToSqr(packet.x(), packet.y() - 0.5, packet.z()) <= 1.0
            } ?: return@onPacket)
        }

        onRender(gate) { ctx ->
            val target = boss?.takeIf { it.isAlive } ?: return@onRender
            val wolf = if (target.isInvisible) possessed?.takeIf { it.isAlive } else target
            wolf ?: return@onRender
            val color = SvenSolverColor.color
            val p = wolf.getPosition(Meridian.mc.deltaTracker.getGameTimeDeltaPartialTick(true))
            ESP.drawBox(ctx, wolf, color)
            if (wolf !== target) ESP.drawTracer(ctx, p.x, p.y + wolf.bbHeight / 2, p.z, color)
        }
    }

    override fun onDeactivate() = reset()

    private fun update() {
        val level = Meridian.mc.level ?: return reset()
        val ign = Meridian.mc.player?.gameProfile?.name ?: return reset()

        val current = boss
        if (current == null || current.isRemoved || !current.isAlive) {
            reset()
            boss = findBoss(level.entitiesForRendering(), ign) ?: return
        }
        val target = boss ?: return

        // Host died while the boss is still hidden: the soul jumped, look for the new host.
        if (possessed?.let { it.isRemoved || !it.isAlive } == true) {
            possessed = null
            if (target.isInvisible) searching = true
        }
        minions.keys.removeIf { it.isRemoved || !it.isAlive }

        for (ent in level.entitiesForRendering()) {
            if (ent !is Wolf || ent === target || ent in minions) continue
            if (ent.distanceToSqr(target) > MINION_RANGE * MINION_RANGE) continue
            val lines = nameLines(ent)
            if (lines.none { MINION_NAME.containsMatchIn(it) }) continue
            if (lines.none { MINION_OWNER.find(it)?.groupValues?.get(1).equals(ign, ignoreCase = true) }) continue
            minions[ent] = 0
        }
    }


    private fun findBoss(entities: Iterable<Entity>, ign: String): Wolf? {
        // Boss tag reads "<ign>'s Slayer Boss"; "Spawned by: <ign>" kept as a fallback.
        val name = Regex.escape(ign)
        val owner = Regex(
            "\\b$name's?\\s+Slayer Boss|Spawned by:?\\s*\\b$name\\b",
            RegexOption.IGNORE_CASE,
        )
        val tags = entities.filter {
            it is ArmorStand && it.customName?.string?.replace(COLOR_CODES, "")?.let(owner::containsMatchIn) == true
        }
        val wolves = entities.filterIsInstance<Wolf>()
        // Minions may carry the same owner tag, so try every match until one sits on a non-minion wolf.
        return tags.firstNotNullOfOrNull { tag -> wolves
            .filter { wolf ->
                val dx = wolf.x - tag.x
                val dz = wolf.z - tag.z
                val dy = tag.y - wolf.y
                wolf.isAlive && dx * dx + dz * dz <= 2.25 && dy in -0.5..BOSS_TAG_DEPTH &&
                    nameLines(wolf).none { MINION_NAME.containsMatchIn(it) }
            }
            .minByOrNull { it.distanceToSqr(tag) }
        }
    }

    /** Text of the nametag stands floating above (or riding) [wolf], color codes stripped. */
    private fun nameLines(wolf: Wolf): List<String> {
        val stands = wolf.level().getEntitiesOfClass(ArmorStand::class.java, wolf.boundingBox.inflate(0.5, 3.0, 0.5))
        return (stands + wolf.passengers)
            .mapNotNull { it.customName?.string?.replace(COLOR_CODES, "") }
    }

    private fun possess(wolf: Wolf) {
        possessed = wolf
        searching = false
    }

    private fun reset() {
        boss = null
        possessed = null
        searching = false
        hiddenAt = 0L
        minions.clear()
    }
}

object SvenSolverColor : ColorFeature(
    name = "Sven T5 Solver Color",
    description = "",
    category = "Slayers",
    configKey = "sven_t5_solver_color",
    subcategory = "Sven",
    dependsOn = SvenSolver,
)
