package org.pkozak.util

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.world.phys.Vec3
import org.pkozak.shape.Shape
import kotlin.math.sqrt

/**
 * Emits phantom block geometry straight into a [VertexConsumer].
 *
 * Before 1.21.5 this class packed vertices into a cached `VertexBuffer` and drew it with a
 * hand-bound shader. That whole API is gone -- 26.2 renders through immutable `RenderPipeline`s
 * and a submit/collect pass, so geometry is now handed to the collector each frame via
 * `submitCustomGeometry` and the pipeline owns all the blend/depth state.
 *
 * All positions are emitted relative to [Shape.pos]; the caller is expected to have translated the
 * pose stack to the shape origin (camera-relative) beforehand.
 */
object RenderUtil {
    /** Width used for the outline render type. Vanilla block outlines use the same value. */
    private const val LINE_WIDTH = 2.0f

    /**
     * Emits the six faces of every phantom block as quads.
     * Expects a POSITION_COLOR / QUADS render type (`RenderTypes.debugQuads()`).
     */
    fun emitFaces(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        blocks: List<Vec3>,
        shape: Shape,
        blockSize: Float,
        alpha: Float
    ) {
        val red = shape.color.red / 255f
        val green = shape.color.green / 255f
        val blue = shape.color.blue / 255f

        forEachBlockBounds(blocks, shape, blockSize) { x1, y1, z1, x2, y2, z2 ->
            buildQuad(pose, buffer, red, green, blue, alpha, x1, y1, z1, x2, y2, z2)
        }
    }

    /**
     * Emits the twelve edges of every phantom block as line segments.
     * Expects a POSITION_COLOR_NORMAL_LINE_WIDTH / LINES render type (`RenderTypes.lines()`),
     * which is why each vertex carries a segment direction as its normal.
     */
    fun emitEdges(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        blocks: List<Vec3>,
        shape: Shape,
        blockSize: Float,
        alpha: Float
    ) {
        val red = shape.color.red / 255f
        val green = shape.color.green / 255f
        val blue = shape.color.blue / 255f

        forEachBlockBounds(blocks, shape, blockSize) { x1, y1, z1, x2, y2, z2 ->
            buildOutline(pose, buffer, red, green, blue, alpha, x1, y1, z1, x2, y2, z2)
        }
    }

    /**
     * Shared bounds maths: turns each block position into a shape-relative, [blockSize]-scaled box.
     */
    private inline fun forEachBlockBounds(
        blocks: List<Vec3>,
        shape: Shape,
        blockSize: Float,
        emit: (Float, Float, Float, Float, Float, Float) -> Unit
    ) {
        val halfSize = 0.5 * blockSize

        for (block in blocks) {
            val start = block.subtract(shape.pos)

            // Block centre, then grow back out by the configured block size
            val centerX = start.x + 0.5
            val centerY = start.y + 0.5
            val centerZ = start.z + 0.5

            emit(
                (centerX - halfSize).toFloat(),
                (centerY - halfSize).toFloat(),
                (centerZ - halfSize).toFloat(),
                (centerX + halfSize).toFloat(),
                (centerY + halfSize).toFloat(),
                (centerZ + halfSize).toFloat()
            )
        }
    }

    private fun buildQuad(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        red: Float, green: Float, blue: Float, alpha: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float
    ) {
        // Top
        vertex(pose, buffer, x1, y2, z1, red, green, blue, alpha)
        vertex(pose, buffer, x1, y2, z2, red, green, blue, alpha)
        vertex(pose, buffer, x2, y2, z2, red, green, blue, alpha)
        vertex(pose, buffer, x2, y2, z1, red, green, blue, alpha)

        // South
        vertex(pose, buffer, x1, y1, z2, red, green, blue, alpha)
        vertex(pose, buffer, x2, y1, z2, red, green, blue, alpha)
        vertex(pose, buffer, x2, y2, z2, red, green, blue, alpha)
        vertex(pose, buffer, x1, y2, z2, red, green, blue, alpha)

        // East
        vertex(pose, buffer, x2, y2, z2, red, green, blue, alpha)
        vertex(pose, buffer, x2, y1, z2, red, green, blue, alpha)
        vertex(pose, buffer, x2, y1, z1, red, green, blue, alpha)
        vertex(pose, buffer, x2, y2, z1, red, green, blue, alpha)

        // North
        vertex(pose, buffer, x2, y2, z1, red, green, blue, alpha)
        vertex(pose, buffer, x2, y1, z1, red, green, blue, alpha)
        vertex(pose, buffer, x1, y1, z1, red, green, blue, alpha)
        vertex(pose, buffer, x1, y2, z1, red, green, blue, alpha)

        // West
        vertex(pose, buffer, x1, y2, z1, red, green, blue, alpha)
        vertex(pose, buffer, x1, y1, z1, red, green, blue, alpha)
        vertex(pose, buffer, x1, y1, z2, red, green, blue, alpha)
        vertex(pose, buffer, x1, y2, z2, red, green, blue, alpha)

        // Bottom
        vertex(pose, buffer, x1, y1, z1, red, green, blue, alpha)
        vertex(pose, buffer, x2, y1, z1, red, green, blue, alpha)
        vertex(pose, buffer, x2, y1, z2, red, green, blue, alpha)
        vertex(pose, buffer, x1, y1, z2, red, green, blue, alpha)
    }

    private fun buildOutline(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        red: Float, green: Float, blue: Float, alpha: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float
    ) {
        // Bottom face ring
        line(pose, buffer, x1, y1, z1, x1, y1, z2, red, green, blue, alpha)
        line(pose, buffer, x1, y1, z2, x2, y1, z2, red, green, blue, alpha)
        line(pose, buffer, x2, y1, z2, x2, y1, z1, red, green, blue, alpha)
        line(pose, buffer, x2, y1, z1, x1, y1, z1, red, green, blue, alpha)

        // Top face ring
        line(pose, buffer, x1, y2, z1, x1, y2, z2, red, green, blue, alpha)
        line(pose, buffer, x1, y2, z2, x2, y2, z2, red, green, blue, alpha)
        line(pose, buffer, x2, y2, z2, x2, y2, z1, red, green, blue, alpha)
        line(pose, buffer, x2, y2, z1, x1, y2, z1, red, green, blue, alpha)

        // Verticals
        line(pose, buffer, x1, y1, z1, x1, y2, z1, red, green, blue, alpha)
        line(pose, buffer, x2, y1, z1, x2, y2, z1, red, green, blue, alpha)
        line(pose, buffer, x2, y1, z2, x2, y2, z2, red, green, blue, alpha)
        line(pose, buffer, x1, y1, z2, x1, y2, z2, red, green, blue, alpha)
    }

    private fun vertex(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        x: Float, y: Float, z: Float,
        red: Float, green: Float, blue: Float, alpha: Float
    ) {
        buffer.addVertex(pose, x, y, z).setColor(red, green, blue, alpha)
    }

    /**
     * The lines render type wants a direction vector per vertex, so each segment carries its own
     * normalised direction rather than a face normal.
     */
    private fun line(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        red: Float, green: Float, blue: Float, alpha: Float
    ) {
        var nx = x2 - x1
        var ny = y2 - y1
        var nz = z2 - z1
        val length = sqrt(nx * nx + ny * ny + nz * nz)
        if (length != 0.0f) {
            nx /= length
            ny /= length
            nz /= length
        }

        buffer.addVertex(pose, x1, y1, z1)
            .setColor(red, green, blue, alpha)
            .setNormal(pose, nx, ny, nz)
            .setLineWidth(LINE_WIDTH)
        buffer.addVertex(pose, x2, y2, z2)
            .setColor(red, green, blue, alpha)
            .setNormal(pose, nx, ny, nz)
            .setLineWidth(LINE_WIDTH)
    }
}
