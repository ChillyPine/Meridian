package io.github.meridian.utils

import com.mojang.blaze3d.vertex.VertexConsumer
import io.github.meridian.Meridian
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.blockentity.BeaconRenderer
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Central ESP utility. Per-feature ESP code calls into here from a
 * LevelRenderEvents.COLLECT_SUBMITS handler. Geometry is submitted to the
 * frame's SubmitNodeCollector (26.3 has no immediate buffer source here), so
 * each draw callback runs later in the frame against a snapshot of the pose.
 *
 * Two styles:
 *   BOX        - wireframe AABB
 *   FILLED_BOX - translucent filled AABB plus its wireframe edge
 *
 * All draws are anchored to the entity's interpolated render position so
 * the box doesn't lag behind moving entities (entities tick at 20Hz, the
 * world renders at framerate).
 *
 * Depth:
 *   ESP.depth. When true (default) vanilla LINES / debugFilledBox render types
 *   are used (LEQUAL depth → LOS-gated). When false, the custom no-depth
 *   pipelines in [CustomRenderPipelines] are used, so boxes and tracers render
 *   through walls. The base mod ships no way to set it false (legit-only); an
 *   addon may install a provider via [setSeeThroughProvider].
 */
object ESP {

    enum class Style { BOX, FILLED_BOX }

    // Packed light for "ignore world lighting" draws (full block + sky light).
    private const val FULL_BRIGHT = 0xF000F0

    // Legit by default. An addon may install a provider that returns true to
    // enable see-through-walls; the base ships no provider, so depth is always
    // true (line-of-sight) here. This is the only switch for "cheat" rendering.
    @Volatile private var seeThroughProvider: (() -> Boolean)? = null

    fun setSeeThroughProvider(p: (() -> Boolean)?) { seeThroughProvider = p }

    val depth: Boolean get() = seeThroughProvider?.invoke() != true

    private fun partialTick(): Float =
        Meridian.mc.deltaTracker.getGameTimeDeltaPartialTick(true)

    // ---- Entity-anchored draws -------------------------------------------

    private fun renderBoundingBox(entity: Entity): net.minecraft.world.phys.AABB {
        val p = entity.getPosition(partialTick())
        return entity.boundingBox.move(p.x - entity.x, p.y - entity.y, p.z - entity.z)
    }

    /** Wireframe box around the entity's interpolated bounding box. */
    fun drawBox(ctx: LevelRenderContext, entity: Entity, argb: Int, depth: Boolean = ESP.depth, lineWidth: Float = 2f) {
        val bb = renderBoundingBox(entity)
        drawBoxAt(ctx, bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ, argb, depth, lineWidth)
    }

    /** Filled translucent box plus a wireframe edge. */
    fun drawFilled(ctx: LevelRenderContext, entity: Entity, argb: Int, depth: Boolean = ESP.depth, lineWidth: Float = 2f) {
        val bb = renderBoundingBox(entity)
        drawFilledAt(ctx, bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ, halfAlpha(argb), depth)
        drawBoxAt(ctx, bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ, argb, depth, lineWidth)
    }

    /**
     * Fixed-size wireframe box anchored to the entity's interpolated
     * position. Useful for armor-stand-anchored ESPs where the visible
     * mob isn't the armor stand itself.
     *
     * x/y/z is the box center-bottom; w/h/wz are full extents on each
     * axis; yOffset shifts the bottom up/down from the entity's feet.
     */
    fun drawBox(
        ctx: LevelRenderContext,
        entity: Entity,
        w: Double, h: Double, wz: Double,
        yOffset: Double = 0.0,
        argb: Int,
        depth: Boolean = ESP.depth,
        lineWidth: Float = 2f,
    ) {
        val p = entity.getPosition(partialTick())
        val cy = p.y + yOffset
        val hx = w / 2.0
        val hz = wz / 2.0
        drawBoxAt(ctx, p.x - hx, cy, p.z - hz, p.x + hx, cy + h, p.z + hz, argb, depth, lineWidth)
    }

    /** Fixed-size filled box variant of the above. */
    fun drawFilled(
        ctx: LevelRenderContext,
        entity: Entity,
        w: Double, h: Double, wz: Double,
        yOffset: Double = 0.0,
        argb: Int,
        depth: Boolean = ESP.depth,
    ) {
        val p = entity.getPosition(partialTick())
        val cy = p.y + yOffset
        val hx = w / 2.0
        val hz = wz / 2.0
        drawFilledAt(ctx, p.x - hx, cy, p.z - hz, p.x + hx, cy + h, p.z + hz, halfAlpha(argb), depth)
        drawBoxAt(ctx, p.x - hx, cy, p.z - hz, p.x + hx, cy + h, p.z + hz, argb, depth)
    }

    /**
     * Eye-to-target tracer.
     *
     * GPU depth-testing doesn't work reliably for MC's line geometry (lines are
     * expanded to screen-space quads, fragments near the camera always pass the
     * depth test). So we always render lines through the no-depth pipeline and
     * gate visibility ourselves with a CPU raycast: when depth=true and the
     * target is occluded by a block, the tracer is skipped.
     */
    fun drawTracer(
        ctx: LevelRenderContext,
        x: Double, y: Double, z: Double,
        argb: Int,
        depth: Boolean = ESP.depth,
    ) {
        if (depth && !hasLineOfSight(x, y, z)) return
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera()
        val camPos = cam.position()
        val look = cam.forwardVector()
        val sx = camPos.x + look.x() * 0.2
        val sy = camPos.y + look.y() * 0.2
        val sz = camPos.z + look.z() * 0.2
        val dx = (x - sx).toFloat()
        val dy = (y - sy).toFloat()
        val dz = (z - sz).toFloat()
        val len = kotlin.math.sqrt((dx * dx + dy * dy + dz * dz).toDouble())
            .toFloat().coerceAtLeast(1e-4f)
        val nx = dx / len
        val ny = dy / len
        val nz = dz / len
        pose.pushPose()
        pose.translate(-camPos.x, -camPos.y, -camPos.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, CustomRenderPipelines.LINES_NO_DEPTH_TYPE) { last, buf ->
            val m = last.pose()
            buf.addVertex(m, sx.toFloat(), sy.toFloat(), sz.toFloat())
                .setColor(argb).setNormal(last, nx, ny, nz).setLineWidth(2f)
            buf.addVertex(m, x.toFloat(), y.toFloat(), z.toFloat())
                .setColor(argb).setNormal(last, nx, ny, nz).setLineWidth(2f)
        }
        pose.popPose()
    }

    // ---- Low-level primitives --------------------------------------------

    private fun linesType(depth: Boolean) =
        if (depth) RenderTypes.lines() else CustomRenderPipelines.LINES_NO_DEPTH_TYPE

    private fun filledBoxType(depth: Boolean) =
        if (depth) RenderTypes.debugFilledBox() else CustomRenderPipelines.DEBUG_FILLED_BOX_NO_DEPTH_TYPE

    private fun hasLineOfSight(x: Double, y: Double, z: Double): Boolean {
        val mc = Meridian.mc
        val level = mc.level ?: return true
        val player = mc.player ?: return true
        val camPos = mc.gameRenderer.mainCamera().position()
        val ctx = ClipContext(
            Vec3(camPos.x, camPos.y, camPos.z),
            Vec3(x, y, z),
            ClipContext.Block.VISUAL,
            ClipContext.Fluid.NONE,
            player,
        )
        return level.clip(ctx).type == HitResult.Type.MISS
    }

    /** Wireframe box at fixed world coordinates (not entity-anchored). */
    fun drawWorldBox(
        ctx: LevelRenderContext,
        x0: Double, y0: Double, z0: Double,
        x1: Double, y1: Double, z1: Double,
        argb: Int,
        depth: Boolean = ESP.depth,
    ) = drawBoxAt(ctx, x0, y0, z0, x1, y1, z1, argb, depth)

    /**
     * Filled translucent box (alpha halved, like [drawFilled]) plus a wireframe
     * edge, at fixed world coordinates.
     */
    fun drawWorldFilled(
        ctx: LevelRenderContext,
        x0: Double, y0: Double, z0: Double,
        x1: Double, y1: Double, z1: Double,
        argb: Int,
        depth: Boolean = ESP.depth,
    ) {
        drawFilledAt(ctx, x0, y0, z0, x1, y1, z1, halfAlpha(argb), depth)
        drawBoxAt(ctx, x0, y0, z0, x1, y1, z1, argb, depth)
    }

    /**
     * Vanilla beacon beam rising from the given block up to the render limit.
     * Submits the same geometry the beacon block entity does (bright core plus
     * translucent glow shell), so it also thickens with distance like vanilla's.
     * [argb] tints the beam; alpha is respected by the beacon render type.
     */
    fun drawBeaconBeam(ctx: LevelRenderContext, x: Int, y: Int, z: Int, argb: Int) {
        val level = Meridian.mc.level ?: return
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        val dx = x + 0.5 - cam.x
        val dz = z + 0.5 - cam.z
        // BeaconRenderer.BEAM_SCALE_THRESHOLD is private; 96 blocks is its value.
        val scale = maxOf(1.0, sqrt(dx * dx + dz * dz) / 96.0).toFloat()
        // Texture scroll is a 40-tick loop — mirrors BeaconRenderer.extract.
        val animationTime = Math.floorMod(level.gameTime, 40).toFloat() + partialTick()

        val pose = ctx.poseStack()
        pose.pushPose()
        pose.translate(x - cam.x, y - cam.y, z - cam.z)
        BeaconRenderer.submitBeaconBeam(
            pose,
            ctx.submitNodeCollector(),
            BeaconRenderer.BEAM_LOCATION,
            1.0f,
            animationTime,
            0,
            BeaconRenderer.MAX_RENDER_Y,
            argb,
            BeaconRenderer.SOLID_BEAM_RADIUS * scale,
            BeaconRenderer.BEAM_GLOW_RADIUS * scale,
        )
        pose.popPose()
    }

    /**
     * Camera-facing text at a world position, like a nameplate. Scaled with
     * distance so it stays legible from far away instead of shrinking to a dot.
     */
    fun drawWorldLabel(
        ctx: LevelRenderContext,
        text: String,
        x: Double, y: Double, z: Double,
        argb: Int = 0xFFFFFFFF.toInt(),
        seeThrough: Boolean = true,
    ) {
        val mc = Meridian.mc
        val font = mc.font
        val camera = mc.gameRenderer.mainCamera()
        val cam = camera.position()
        val dx = x - cam.x
        val dy = y - cam.y
        val dz = z - cam.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        // 0.025 is vanilla's nameplate scale at arm's length.
        val scale = 0.025f * maxOf(1.0, dist / 10.0).toFloat()

        val pose = ctx.poseStack()
        pose.pushPose()
        pose.translate(dx, dy, dz)
        pose.rotate(camera.rotation())
        pose.scale(scale, -scale, scale)
        // submitText(pose, x, y, text, shadow, mode, light, color, backgroundColor, outlineColor)
        ctx.submitNodeCollector().submitText(
            pose,
            -font.width(text) / 2f,
            0f,
            Component.literal(text).visualOrderText,
            false,
            if (seeThrough) Font.DisplayMode.SEE_THROUGH else Font.DisplayMode.NORMAL,
            FULL_BRIGHT,
            argb,
            0,
            0,
        )
        pose.popPose()
    }

    /**
     * Flat horizontal ring of line segments centered on (cx, cz) at height cy.
     * Floor marker for "stand here" spots — no height, like a drawCyl with
     * height 0 in line mode.
     */
    fun drawWorldCircle(
        ctx: LevelRenderContext,
        cx: Double, cy: Double, cz: Double,
        radius: Double,
        argb: Int,
        segments: Int = 48,
        depth: Boolean = ESP.depth,
        lineWidth: Float = 2f,
    ) {
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, linesType(depth)) { last, buf ->
            val m = last.pose()
            val y = cy.toFloat()
            for (i in 0 until segments) {
                val a0 = i.toDouble() / segments * 2.0 * Math.PI
                val a1 = (i + 1).toDouble() / segments * 2.0 * Math.PI
                val ax = (cx + radius * cos(a0)).toFloat()
                val az = (cz + radius * sin(a0)).toFloat()
                val bx = (cx + radius * cos(a1)).toFloat()
                val bz = (cz + radius * sin(a1)).toFloat()
                var nx = bx - ax
                var nz = bz - az
                val len = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-4f)
                nx /= len; nz /= len
                buf.addVertex(m, ax, y, az).setColor(argb).setNormal(last, nx, 0f, nz).setLineWidth(lineWidth)
                buf.addVertex(m, bx, y, bz).setColor(argb).setNormal(last, nx, 0f, nz).setLineWidth(lineWidth)
            }
        }
        pose.popPose()
    }

    /**
     * Closed loop of line segments on a flat XZ plane at height [y]. Like
     * [drawWorldCircle] but for an arbitrary polygon outline. [pts] are
     * absolute world (x, z) pairs; the loop closes back to the first point.
     */
    fun drawWorldFlatLoop(
        ctx: LevelRenderContext,
        y: Double,
        pts: List<Pair<Double, Double>>,
        argb: Int,
        depth: Boolean = ESP.depth,
        lineWidth: Float = 2f,
    ) {
        if (pts.size < 2) return
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, linesType(depth)) { last, buf ->
            val m = last.pose()
            val fy = y.toFloat()
            for (i in pts.indices) {
                val a = pts[i]
                val b = pts[(i + 1) % pts.size]
                var nx = (b.first - a.first).toFloat()
                var nz = (b.second - a.second).toFloat()
                val len = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-4f)
                nx /= len; nz /= len
                buf.addVertex(m, a.first.toFloat(), fy, a.second.toFloat())
                    .setColor(argb).setNormal(last, nx, 0f, nz).setLineWidth(lineWidth)
                buf.addVertex(m, b.first.toFloat(), fy, b.second.toFloat())
                    .setColor(argb).setNormal(last, nx, 0f, nz).setLineWidth(lineWidth)
            }
        }
        pose.popPose()
    }

    /**
     * Flat translucent quads on the XZ plane at height [y]. Each rect is
     * [x0, z0, x1, z1] in absolute world coords; each quad is emitted with
     * both windings so it's visible from above and below. Alpha is used as
     * given — unlike [drawFilledAt]'s callers this does not halve it.
     */
    fun drawWorldFlatFill(
        ctx: LevelRenderContext,
        y: Double,
        rects: List<DoubleArray>,
        argb: Int,
        depth: Boolean = ESP.depth,
    ) {
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, filledBoxType(depth)) { last, buf ->
            val m = last.pose()
            val fy = y.toFloat()
            for (r in rects) {
                val x0 = r[0].toFloat(); val z0 = r[1].toFloat()
                val x1 = r[2].toFloat(); val z1 = r[3].toFloat()
                buf.addVertex(m, x0, fy, z0).setColor(argb)
                buf.addVertex(m, x0, fy, z1).setColor(argb)
                buf.addVertex(m, x1, fy, z1).setColor(argb)
                buf.addVertex(m, x1, fy, z0).setColor(argb)
                buf.addVertex(m, x1, fy, z0).setColor(argb)
                buf.addVertex(m, x1, fy, z1).setColor(argb)
                buf.addVertex(m, x0, fy, z1).setColor(argb)
                buf.addVertex(m, x0, fy, z0).setColor(argb)
            }
        }
        pose.popPose()
    }

    /**
     * Closed loop of line segments through arbitrary 3D world points. Unlike
     * [drawWorldFlatLoop] the points aren't constrained to one Y plane, so this
     * can outline a square lying on a vertical block face. [pts] are absolute
     * world coords; the loop closes back to the first point.
     */
    fun drawWorldLineLoop(
        ctx: LevelRenderContext,
        pts: List<Vec3>,
        argb: Int,
        depth: Boolean = ESP.depth,
        lineWidth: Float = 2f,
    ) {
        if (pts.size < 2) return
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, linesType(depth)) { last, buf ->
            val m = last.pose()
            for (i in pts.indices) {
                val a = pts[i]
                val b = pts[(i + 1) % pts.size]
                var nx = (b.x - a.x).toFloat()
                var ny = (b.y - a.y).toFloat()
                var nz = (b.z - a.z).toFloat()
                val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
                nx /= len; ny /= len; nz /= len
                buf.addVertex(m, a.x.toFloat(), a.y.toFloat(), a.z.toFloat())
                    .setColor(argb).setNormal(last, nx, ny, nz).setLineWidth(lineWidth)
                buf.addVertex(m, b.x.toFloat(), b.y.toFloat(), b.z.toFloat())
                    .setColor(argb).setNormal(last, nx, ny, nz).setLineWidth(lineWidth)
            }
        }
        pose.popPose()
    }

    /**
     * Fills an arbitrary quad given its four corners in order (winding-agnostic:
     * emitted both ways so it shows from either side). Unlike [drawWorldFlatFill]
     * the corners aren't constrained to one Y plane, so this fills a square lying
     * on a vertical block face. Alpha is used as given.
     */
    fun drawWorldQuadFill(
        ctx: LevelRenderContext,
        pts: List<Vec3>,
        argb: Int,
        depth: Boolean = ESP.depth,
    ) {
        if (pts.size < 4) return
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, filledBoxType(depth)) { last, buf ->
            val m = last.pose()
            fun v(p: Vec3) { buf.addVertex(m, p.x.toFloat(), p.y.toFloat(), p.z.toFloat()).setColor(argb) }
            v(pts[0]); v(pts[1]); v(pts[2]); v(pts[3])
            v(pts[3]); v(pts[2]); v(pts[1]); v(pts[0])
        }
        pose.popPose()
    }

    private fun drawBoxAt(
        ctx: LevelRenderContext,
        x0: Double, y0: Double, z0: Double,
        x1: Double, y1: Double, z1: Double,
        argb: Int,
        depth: Boolean,
        lineWidth: Float = 2f,
    ) {
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, linesType(depth)) { last, buf ->
            drawWireBox(buf, last, x0.toFloat(), y0.toFloat(), z0.toFloat(), x1.toFloat(), y1.toFloat(), z1.toFloat(), argb, lineWidth)
        }
        pose.popPose()
    }

    private fun drawFilledAt(
        ctx: LevelRenderContext,
        x0: Double, y0: Double, z0: Double,
        x1: Double, y1: Double, z1: Double,
        argb: Int,
        depth: Boolean,
    ) {
        val pose = ctx.poseStack()
        val cam = Meridian.mc.gameRenderer.mainCamera().position()
        pose.pushPose()
        pose.translate(-cam.x, -cam.y, -cam.z)
        ctx.submitNodeCollector().submitCustomGeometry(pose, filledBoxType(depth)) { last, buf ->
            val m = last.pose()
            val fx0 = x0.toFloat(); val fy0 = y0.toFloat(); val fz0 = z0.toFloat()
            val fx1 = x1.toFloat(); val fy1 = y1.toFloat(); val fz1 = z1.toFloat()
            fun v(px: Float, py: Float, pz: Float) { buf.addVertex(m, px, py, pz).setColor(argb) }
            v(fx0, fy0, fz0); v(fx1, fy0, fz0); v(fx1, fy0, fz1); v(fx0, fy0, fz1)        // -Y
            v(fx0, fy1, fz0); v(fx0, fy1, fz1); v(fx1, fy1, fz1); v(fx1, fy1, fz0)        // +Y
            v(fx0, fy0, fz0); v(fx0, fy1, fz0); v(fx1, fy1, fz0); v(fx1, fy0, fz0)        // -Z
            v(fx0, fy0, fz1); v(fx1, fy0, fz1); v(fx1, fy1, fz1); v(fx0, fy1, fz1)        // +Z
            v(fx0, fy0, fz0); v(fx0, fy0, fz1); v(fx0, fy1, fz1); v(fx0, fy1, fz0)        // -X
            v(fx1, fy0, fz0); v(fx1, fy1, fz0); v(fx1, fy1, fz1); v(fx1, fy0, fz1)        // +X
        }
        pose.popPose()
    }

    private fun drawWireBox(
        buf: VertexConsumer,
        last: com.mojang.blaze3d.vertex.PoseStack.Pose,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        argb: Int,
        lw: Float,
    ) {
        val m = last.pose()
        fun line(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, nx: Float, ny: Float, nz: Float) {
            buf.addVertex(m, ax, ay, az).setColor(argb).setNormal(last, nx, ny, nz).setLineWidth(lw)
            buf.addVertex(m, bx, by, bz).setColor(argb).setNormal(last, nx, ny, nz).setLineWidth(lw)
        }
        line(x0, y0, z0, x1, y0, z0, 1f, 0f, 0f)
        line(x1, y0, z0, x1, y0, z1, 0f, 0f, 1f)
        line(x1, y0, z1, x0, y0, z1, -1f, 0f, 0f)
        line(x0, y0, z1, x0, y0, z0, 0f, 0f, -1f)
        line(x0, y1, z0, x1, y1, z0, 1f, 0f, 0f)
        line(x1, y1, z0, x1, y1, z1, 0f, 0f, 1f)
        line(x1, y1, z1, x0, y1, z1, -1f, 0f, 0f)
        line(x0, y1, z1, x0, y1, z0, 0f, 0f, -1f)
        line(x0, y0, z0, x0, y1, z0, 0f, 1f, 0f)
        line(x1, y0, z0, x1, y1, z0, 0f, 1f, 0f)
        line(x1, y0, z1, x1, y1, z1, 0f, 1f, 0f)
        line(x0, y0, z1, x0, y1, z1, 0f, 1f, 0f)
    }

    private fun halfAlpha(argb: Int): Int {
        val a = ((argb ushr 24) and 0xFF) / 2
        return (a shl 24) or (argb and 0x00FFFFFF)
    }
}
