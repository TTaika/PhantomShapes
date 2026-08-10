package org.pkozak.util

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import org.pkozak.shape.Shape
import kotlin.math.sqrt

/**
 * Emits phantom block geometry straight into a [VertexConsumer].
 *
 * Before 1.21.5 this class packed vertices into a cached `VertexBuffer` and drew it with a
 * hand-bound shader. That whole API is gone -- 26.2 renders through immutable `RenderPipeline`s
 * and a submit/collect pass, so geometry is handed to the collector each frame via
 * `submitCustomGeometry` and the pipeline owns all the blend/depth state.
 *
 * Geometry is emitted one [ShapeMesh.Region] at a time so the caller can frustum-cull and
 * depth-sort at region granularity. All positions are relative to [Shape.pos]; the caller is
 * expected to have translated the pose stack to the shape origin beforehand.
 */
object RenderUtil {
    /** Width used for the outline render type. Vanilla block outlines use the same value. */
    private const val LINE_WIDTH = 2.0f

    /**
     * Shrinks each phantom block very slightly.
     *
     * A phantom block sitting next to real terrain has a face exactly coplanar with the terrain's
     * face, which makes the depth test flicker between them as the camera moves. Pulling the
     * geometry in by a hair breaks the tie. Adjacent phantom blocks stay coplanar with each other,
     * so the shape's surface does not crack, and the faces that would gap are interior ones that
     * get culled anyway.
     */
    private const val Z_FIGHT_INSET = 0.01f

    /**
     * Emits the faces of every block in [region] as quads.
     * Expects a POSITION_COLOR / QUADS render type (`RenderTypes.debugQuads()`).
     *
     * Faces touching another phantom block are skipped, but only when [blockSize] is a full block --
     * shrunken blocks leave gaps, so their interior faces genuinely are visible.
     */
    fun emitFaces(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        region: ShapeMesh.Region,
        shape: Shape,
        blockSize: Float,
        alpha: Float
    ) {
        val red = shape.color.red / 255f
        val green = shape.color.green / 255f
        val blue = shape.color.blue / 255f
        val cullInterior = blockSize >= 1.0f

        val half = 0.5f * blockSize - Z_FIGHT_INSET
        val positions = region.positions
        val masks = region.faceMasks

        for (i in masks.indices) {
            val cx = positions[i * 3] + 0.5f
            val cy = positions[i * 3 + 1] + 0.5f
            val cz = positions[i * 3 + 2] + 0.5f

            val x1 = cx - half; val y1 = cy - half; val z1 = cz - half
            val x2 = cx + half; val y2 = cy + half; val z2 = cz + half

            val mask = if (cullInterior) masks[i].toInt() else 0x3F

            if (mask and (1 shl ShapeMesh.FACE_UP) != 0) {
                vertex(pose, buffer, x1, y2, z1, red, green, blue, alpha)
                vertex(pose, buffer, x1, y2, z2, red, green, blue, alpha)
                vertex(pose, buffer, x2, y2, z2, red, green, blue, alpha)
                vertex(pose, buffer, x2, y2, z1, red, green, blue, alpha)
            }
            if (mask and (1 shl ShapeMesh.FACE_SOUTH) != 0) {
                vertex(pose, buffer, x1, y1, z2, red, green, blue, alpha)
                vertex(pose, buffer, x2, y1, z2, red, green, blue, alpha)
                vertex(pose, buffer, x2, y2, z2, red, green, blue, alpha)
                vertex(pose, buffer, x1, y2, z2, red, green, blue, alpha)
            }
            if (mask and (1 shl ShapeMesh.FACE_EAST) != 0) {
                vertex(pose, buffer, x2, y2, z2, red, green, blue, alpha)
                vertex(pose, buffer, x2, y1, z2, red, green, blue, alpha)
                vertex(pose, buffer, x2, y1, z1, red, green, blue, alpha)
                vertex(pose, buffer, x2, y2, z1, red, green, blue, alpha)
            }
            if (mask and (1 shl ShapeMesh.FACE_NORTH) != 0) {
                vertex(pose, buffer, x2, y2, z1, red, green, blue, alpha)
                vertex(pose, buffer, x2, y1, z1, red, green, blue, alpha)
                vertex(pose, buffer, x1, y1, z1, red, green, blue, alpha)
                vertex(pose, buffer, x1, y2, z1, red, green, blue, alpha)
            }
            if (mask and (1 shl ShapeMesh.FACE_WEST) != 0) {
                vertex(pose, buffer, x1, y2, z1, red, green, blue, alpha)
                vertex(pose, buffer, x1, y1, z1, red, green, blue, alpha)
                vertex(pose, buffer, x1, y1, z2, red, green, blue, alpha)
                vertex(pose, buffer, x1, y2, z2, red, green, blue, alpha)
            }
            if (mask and (1 shl ShapeMesh.FACE_DOWN) != 0) {
                vertex(pose, buffer, x1, y1, z1, red, green, blue, alpha)
                vertex(pose, buffer, x2, y1, z1, red, green, blue, alpha)
                vertex(pose, buffer, x2, y1, z2, red, green, blue, alpha)
                vertex(pose, buffer, x1, y1, z2, red, green, blue, alpha)
            }
        }
    }

    /**
     * Emits the twelve edges of every block in [region] as line segments.
     * Expects a POSITION_COLOR_NORMAL_LINE_WIDTH / LINES render type (`RenderTypes.lines()`),
     * which is why each vertex carries a segment direction as its normal.
     */
    fun emitEdges(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        region: ShapeMesh.Region,
        shape: Shape,
        blockSize: Float,
        alpha: Float
    ) {
        val red = shape.color.red / 255f
        val green = shape.color.green / 255f
        val blue = shape.color.blue / 255f

        val half = 0.5f * blockSize - Z_FIGHT_INSET
        val positions = region.positions

        for (i in 0 until region.blockCount) {
            val cx = positions[i * 3] + 0.5f
            val cy = positions[i * 3 + 1] + 0.5f
            val cz = positions[i * 3 + 2] + 0.5f

            val x1 = cx - half; val y1 = cy - half; val z1 = cz - half
            val x2 = cx + half; val y2 = cy + half; val z2 = cz + half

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
