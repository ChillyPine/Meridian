package io.github.meridian.features.impl.safari

import io.github.meridian.Meridian
import io.github.meridian.features.types.SwitchFeature
import io.github.meridian.utils.ESP
import io.github.meridian.utils.Island
import io.github.meridian.utils.SkyblockLocation
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.player.Player

object HideyHoSolver : SwitchFeature(
    name = "HideyHo Solver",
    description = "Shows you the location of HideyHo before and after he hides.",
    category = "Safari",
    configKey = "hideyho_solver",
    subcategory = "Haunted"
) {

    private const val COLOR = 0xFFFFAA00.toInt()
    private val HAUNTED = Identifier.parse("hypixel:haunted")

    init {
        onRender(SkyblockLocation.on(Island.SAFARI)) { ctx ->
            val level = Meridian.mc.level ?: return@onRender
            val player = Meridian.mc.player ?: return@onRender
            if (!level.getBiome(player.blockPosition()).`is`(HAUNTED)) return@onRender
            for (ent in level.entitiesForRendering()) {
                if (ent !is Player || ent === player) continue
                // Hypixel pads the NPC profile name with a trailing space ("Hideyho ").
                if (ent.gameProfile.name().trim() != "Hideyho") continue
                val p = ent.getPosition(Meridian.mc.deltaTracker.getGameTimeDeltaPartialTick(true))
                ESP.drawBox(ctx, ent, COLOR)
                ESP.drawTracer(ctx, p.x, p.y + ent.bbHeight / 2, p.z, COLOR)
            }
        }
    }
}
