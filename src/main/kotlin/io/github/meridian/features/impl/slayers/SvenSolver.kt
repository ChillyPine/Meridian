package io.github.meridian.features.impl.slayers

import io.github.meridian.Meridian
import io.github.meridian.features.types.ColorFeature
import io.github.meridian.features.types.SwitchFeature
import io.github.meridian.utils.ESP
import io.github.meridian.utils.SkyblockLocation
import io.github.meridian.utils.userIGN
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB


object SvenSolver : SwitchFeature(
    name = "Sven Solver",
    description = "Boxes your Sven Packmaster for the whole fight, even while it's invisible.",
    category = "Slayers",
    configKey = "sven_solver",
    subcategory = "Sven",
) {
    private val COLOR_CODES = Regex("§.")
    private val BOSS_NAME = Regex("Sven Packmaster|Packmaster Soul")
    private val PUP_NAME = Regex("(?:Warrior|Ranger|Howling|Explosive) Wolf")
    private val OWNER_TAG = Regex("'s?\\s+SLAYER BOSS")

    private const val LINE_WIDTH = 4f

    private var boss: Wolf? = null

    init {
        val gate = SkyblockLocation.onSkyblockState

        onTick(gate) { update() }

        onRender(gate) { ctx ->
            val target = boss?.takeIf { it.isAlive } ?: return@onRender
            val color = SvenSolverColor.color
            ESP.drawFilled(ctx, target, color, lineWidth = LINE_WIDTH)
            if (SvenSolverTracer.enabled) {
                val p = target.getPosition(Meridian.mc.deltaTracker.getGameTimeDeltaPartialTick(true))
                ESP.drawTracer(ctx, p.x, p.y + target.bbHeight / 2, p.z, color)
            }
        }
    }

    override fun onDeactivate() {
        boss = null
    }

    private fun update() {
        val level = Meridian.mc.level ?: run { boss = null; return }
        val ign = userIGN ?: run { boss = null; return }

        val current = boss
        if (current != null && !current.isRemoved && current.isAlive) return
        boss = level.entitiesForRendering().firstNotNullOfOrNull { (it as? Wolf)?.takeIf { w -> isOurBoss(w, ign) } }
    }

    private fun isOurBoss(wolf: Wolf, ign: String): Boolean {
        if (!wolf.isAlive || wolf.isInvisible) return false
        val lines = tagLines(wolf)
        return lines.any { BOSS_NAME in it } && lines.none { PUP_NAME in it } && owner(lines) == ign
    }

    private fun owner(lines: List<String>): String? =
        lines.firstOrNull { OWNER_TAG in it }?.substringBefore("'")?.trim()

    private fun tagLines(mob: Entity): List<String> {
        val box = AABB(mob.x - 0.5, mob.y, mob.z - 0.5, mob.x + 0.5, mob.y + 3.5, mob.z + 0.5)
        return mob.level().getEntitiesOfClass(ArmorStand::class.java, box)
            .mapNotNull { it.customName?.string?.replace(COLOR_CODES, "") }
    }
}

object SvenSolverTracer : SwitchFeature(
    name = "Sven Solver Tracer",
    description = "Draws a line to your Sven Packmaster.",
    category = "Slayers",
    configKey = "sven_solver_tracer",
    subcategory = "Sven",
    dependsOn = SvenSolver,
)

object SvenSolverColor : ColorFeature(
    name = "Sven Solver Color",
    description = "",
    category = "Slayers",
    configKey = "sven_solver_color",
    subcategory = "Sven",
    dependsOn = SvenSolver,
)
