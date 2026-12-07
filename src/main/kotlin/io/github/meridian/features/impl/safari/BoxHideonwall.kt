package io.github.meridian.features.impl.safari

import io.github.meridian.Meridian
import io.github.meridian.features.types.SwitchFeature
import io.github.meridian.utils.ESP
import io.github.meridian.utils.Island
import io.github.meridian.utils.SkyblockLocation
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.monster.Shulker

object BoxHideonwall : SwitchFeature(
    name = "Box Hideonwall",
    description = "",
    category = "Safari",
    configKey = "box_hideonwall",
    subcategory = "Haunted"
) {
    private val HAUNTED = Identifier.parse("hypixel:haunted")

    init {
        onRender(SkyblockLocation.on(Island.SAFARI)) { ctx ->
            val level = Meridian.mc.level ?: return@onRender
            val player = Meridian.mc.player ?: return@onRender
            if (!level.getBiome(player.blockPosition()).`is`(HAUNTED)) return@onRender
            val shulkers = level.entitiesForRendering().filterIsInstance<Shulker>()
            for (shulker in shulkers) {
                if (shulker.distanceToSqr(player.x, player.y, player.z) > 100 * 100) continue
                ESP.drawBox(ctx, shulker, w = 1.0, h = 1.0, wz = 1.0, yOffset = 0.0, argb = 0xFFA927F5.toInt())
            }
        }
    }
}