package io.github.meridian.utils

import com.mojang.blaze3d.platform.InputConstants
import io.github.meridian.Meridian
import io.github.meridian.features.impl.farming.PestPlotTpKeybind
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.KeyMapping
import net.minecraft.resources.Identifier

/**
 * Meridian's entries in the vanilla Controls screen. Names here are translation
 * keys — every mapping needs a matching line in `assets/meridian/lang/en_us.json`,
 * and the category label key is `key.category.meridian.<path>`.
 *
 * Poll a mapping with `consumeClick()` from a tick handler. Drain it every tick
 * even when the feature can't act on it, otherwise a press made outside the
 * feature's window fires the moment the window opens.
 */
object Keybinds {
    private val CATEGORY: KeyMapping.Category =
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath(Meridian.MOD_ID, "main"))

    val beeheemothWarp = KeyMapping(
        "key.meridian.beeheemoth_warp",
        InputConstants.Type.KEYBOARD,
        InputConstants.UNKNOWN.value,
        CATEGORY,
    )
    val pestSetSpawn = KeyMapping(
        "key.meridian.pest_set_spawn",
        InputConstants.Type.KEYBOARD,
        InputConstants.UNKNOWN.value,
        CATEGORY,
    )
    val pestPlotTp = KeyMapping(
        "key.meridian.pest_quick_warp",
        InputConstants.Type.KEYBOARD,
        InputConstants.UNKNOWN.value,
        CATEGORY,
    )
    val warpToFarm = KeyMapping(
        "key.meridian.back_to_farm",
        InputConstants.Type.KEYBOARD,
        InputConstants.UNKNOWN.value,
        CATEGORY,
    )

    // Null for non-devs: constructing a KeyMapping adds it to vanilla's global key map even if never registered.
    val devHudDecimals: KeyMapping? = if (isDeveloper) KeyMapping(
        "key.meridian.dev_hud_decimals",
        InputConstants.Type.KEYBOARD,
        InputConstants.KEY_RCONTROL,
        CATEGORY,
    ) else null
    val devInspectEntity: KeyMapping? = if (isDeveloper) KeyMapping(
        "key.meridian.dev_inspect_entity",
        InputConstants.Type.KEYBOARD,
        InputConstants.KEY_I,
        CATEGORY,
    ) else null

    private val all = listOfNotNull(beeheemothWarp, pestSetSpawn, pestPlotTp, warpToFarm, devHudDecimals, devInspectEntity)

    fun init() {
        all.forEach { KeyMappingHelper.registerKeyMapping(it) }
    }

    /** The bound key as shown in the Controls screen, e.g. "H" — for use in titles/HUDs. */
    fun KeyMapping.boundKeyLabel(): String = translatedKeyMessage.string
}
