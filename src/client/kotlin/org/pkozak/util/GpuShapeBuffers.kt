package org.pkozak.util

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferBuilder
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.pkozak.Options
import org.pkozak.shape.Shape
import java.util.Optional
import java.util.OptionalDouble

/**
 * Persistent GPU-side geometry for one shape.
 *
 * The submit/collect path re-sends every vertex each frame. That is fine for ordinary shapes but
 * still costs hundreds of thousands of vertices per frame on something like a radius-128 sphere.
 * Here the geometry is uploaded to VRAM once and afterwards only redrawn, so per-frame cost drops
 * to a frustum test plus one draw call per visible region.
 *
 * Vertex colour and block size are baked into the buffers, so the buffers carry the [signature]
 * they were built with and are discarded when any of those options change.
 */
class GpuShapeBuffers private constructor(
    private val faceDraws: List<RegionDraw>,
    private val edgeDraws: List<RegionDraw>,
    val signature: String
) : AutoCloseable {

    class RegionDraw(
        val buffer: GpuBuffer,
        val indexCount: Int,
        val bounds: AABB,
        val center: Vec3
    ) : AutoCloseable {
        override fun close() = buffer.close()
    }

    /**
     * Issues the draws for this shape. Returns the number of regions actually drawn.
     *
     * One render pass covers the whole shape; regions differ only by which slice of geometry they
     * bind, and they all share the same model transform because region positions are stored
     * relative to the shape origin.
     */
    fun render(shape: Shape, cameraPos: Vec3, frustum: net.minecraft.client.renderer.culling.Frustum?, drawMode: Options.DrawMode): Int {
        var drawn = 0
        if (drawMode != Options.DrawMode.EDGES) {
            drawn += renderPass(faceDraws, shape, cameraPos, frustum, PrimitiveTopology.QUADS, true)
        }
        if (drawMode != Options.DrawMode.FACES) {
            drawn += renderPass(edgeDraws, shape, cameraPos, frustum, PrimitiveTopology.LINES, false)
        }
        return drawn
    }

    private fun renderPass(
        draws: List<RegionDraw>,
        shape: Shape,
        cameraPos: Vec3,
        frustum: net.minecraft.client.renderer.culling.Frustum?,
        topology: PrimitiveTopology,
        faces: Boolean
    ): Int {
        if (draws.isEmpty()) return 0

        var visible = draws.filter { frustum == null || frustum.isVisible(it.bounds) }
        if (visible.isEmpty()) return 0
        if (faces) {
            // Back-to-front for correct alpha blending between regions
            visible = visible.sortedByDescending { it.center.distanceToSqr(cameraPos) }
        }

        val maxIndices = visible.maxOf { it.indexCount }
        val sequential = RenderSystem.getSequentialBuffer(topology)
        val indexBuffer = sequential.getBuffer(maxIndices)

        // Model transform: current level modelview, shifted to the shape origin in camera space
        val modelViewStack = RenderSystem.getModelViewStack()
        modelViewStack.pushMatrix()
        modelViewStack.translate(
            (shape.pos.x - cameraPos.x).toFloat(),
            (shape.pos.y - cameraPos.y).toFloat(),
            (shape.pos.z - cameraPos.z).toFloat()
        )
        val transform = RenderSystem.getDynamicUniforms().writeTransform(Matrix4f(modelViewStack))
        modelViewStack.popMatrix()

        val target = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val pipeline = if (faces) RenderPipelines.DEBUG_QUADS else RenderPipelines.LINES

        // Empty optionals mean "keep what is already in the colour and depth attachments" -- we are
        // drawing on top of the world, not starting a new frame.
        RenderSystem.getDevice().createCommandEncoder().createRenderPass(
            { "phantomshapes:${shape.name}" },
            target.colorTextureView!!,
            Optional.empty(),
            target.depthTextureView!!,
            OptionalDouble.empty()
        ).use { pass ->
            pass.setPipeline(pipeline)
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("DynamicTransforms", transform)
            pass.setIndexBuffer(indexBuffer, sequential.type())

            for (draw in visible) {
                pass.setVertexBuffer(0, draw.buffer.slice())
                pass.drawIndexed(draw.indexCount, 1, 0, 0, 0)
            }
        }
        return visible.size
    }

    override fun close() {
        faceDraws.forEach { it.close() }
        edgeDraws.forEach { it.close() }
    }

    companion object {
        /** Options that are baked into the vertex data and therefore force a re-upload. */
        fun signatureOf(shape: Shape, options: Options): String =
            "${shape.color.rgb}|${options.blockSize}|${options.fillOpacity}|${options.outlineOpacity}|${options.drawMode}"

        fun build(mesh: ShapeMesh, shape: Shape, options: Options): GpuShapeBuffers {
            val faceDraws = ArrayList<RegionDraw>()
            val edgeDraws = ArrayList<RegionDraw>()

            for (region in mesh.regions) {
                if (options.drawMode != Options.DrawMode.EDGES) {
                    upload(region, DefaultVertexFormat.POSITION_COLOR, PrimitiveTopology.QUADS) { pose, buffer ->
                        RenderUtil.emitFaces(pose, buffer, region, shape, options.blockSize, options.fillOpacity)
                    }?.let { faceDraws.add(it) }
                }
                if (options.drawMode != Options.DrawMode.FACES) {
                    upload(region, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH, PrimitiveTopology.LINES) { pose, buffer ->
                        RenderUtil.emitEdges(pose, buffer, region, shape, options.blockSize, options.outlineOpacity)
                    }?.let { edgeDraws.add(it) }
                }
            }

            return GpuShapeBuffers(faceDraws, edgeDraws, signatureOf(shape, options))
        }

        private inline fun upload(
            region: ShapeMesh.Region,
            format: VertexFormat,
            topology: PrimitiveTopology,
            emit: (com.mojang.blaze3d.vertex.PoseStack.Pose, BufferBuilder) -> Unit
        ): RegionDraw? {
            // Geometry is emitted in shape-relative space with an identity pose; the camera-relative
            // offset is applied later through the model transform uniform.
            val identity = com.mojang.blaze3d.vertex.PoseStack().last()

            ByteBufferBuilder(region.blockCount * 24 * format.vertexSize).use { scratch ->
                val builder = BufferBuilder(scratch, topology, format)
                emit(identity, builder)
                val mesh = builder.build() ?: return null
                mesh.use {
                    val gpuBuffer = RenderSystem.getDevice().createBuffer(
                        { "phantomshapes:region" },
                        GpuBuffer.USAGE_VERTEX,
                        it.vertexBuffer()
                    )
                    return RegionDraw(gpuBuffer, it.drawState().indexCount(), region.bounds, region.center)
                }
            }
        }
    }
}
