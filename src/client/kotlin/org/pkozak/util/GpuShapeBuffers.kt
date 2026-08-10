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
    private val faceDraws: HashMap<ShapeMesh.Region, RegionDraw>,
    private val edgeDraws: HashMap<ShapeMesh.Region, RegionDraw>,
    val signature: String
) : AutoCloseable {

    /** [version] is the region version this buffer was uploaded from; a mismatch means re-upload. */
    class RegionDraw(
        val buffer: GpuBuffer,
        val indexCount: Int,
        val bounds: AABB,
        val center: Vec3,
        val version: Int
    ) : AutoCloseable {
        override fun close() = buffer.close()
    }

    /**
     * Drops the cached buffers for [regions] so they are re-uploaded on the next frame.
     *
     * Placing one block used to invalidate the whole shape, which meant re-uploading millions of
     * vertices for a single edit. Only the regions that actually changed are dropped now.
     */
    fun invalidate(regions: Collection<ShapeMesh.Region>) {
        for (region in regions) {
            faceDraws.remove(region)?.close()
            edgeDraws.remove(region)?.close()
        }
    }

    /**
     * Issues the draws for this shape. Returns the number of regions actually drawn.
     *
     * One render pass covers the whole shape; regions differ only by which slice of geometry they
     * bind, and they all share the same model transform because region positions are stored
     * relative to the shape origin.
     */
    fun render(
        mesh: ShapeMesh,
        shape: Shape,
        options: Options,
        cameraPos: Vec3,
        frustum: net.minecraft.client.renderer.culling.Frustum?
    ): Int {
        var drawn = 0
        if (options.drawMode != Options.DrawMode.EDGES) {
            val draws = collect(mesh, shape, options, frustum, faceDraws, true)
            drawn += renderPass(draws, shape, cameraPos, PrimitiveTopology.QUADS, true)
        }
        if (options.drawMode != Options.DrawMode.FACES) {
            val draws = collect(mesh, shape, options, frustum, edgeDraws, false)
            drawn += renderPass(draws, shape, cameraPos, PrimitiveTopology.LINES, false)
        }
        return drawn
    }

    /**
     * Frustum-culls the mesh and lazily uploads any visible region that is missing or stale, so the
     * upload cost of an edit is paid only for regions you can actually see.
     */
    private fun collect(
        mesh: ShapeMesh,
        shape: Shape,
        options: Options,
        frustum: net.minecraft.client.renderer.culling.Frustum?,
        cache: HashMap<ShapeMesh.Region, RegionDraw>,
        faces: Boolean
    ): List<RegionDraw> {
        val result = ArrayList<RegionDraw>()
        for (region in mesh.regions) {
            if (region.isEmpty) continue
            if (frustum != null && !frustum.isVisible(region.bounds)) continue

            var draw = cache[region]
            if (draw == null || draw.version != region.version) {
                draw?.close()
                draw = if (faces) {
                    upload(region, DefaultVertexFormat.POSITION_COLOR, PrimitiveTopology.QUADS) { pose, buffer ->
                        RenderUtil.emitFaces(pose, buffer, region, shape, options.blockSize, options.fillOpacity)
                    }
                } else {
                    upload(region, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH, PrimitiveTopology.LINES) { pose, buffer ->
                        RenderUtil.emitEdges(pose, buffer, region, shape, options.blockSize, options.outlineOpacity)
                    }
                }
                if (draw == null) continue
                cache[region] = draw
            }
            result.add(draw)
        }
        return result
    }

    private fun renderPass(
        draws: List<RegionDraw>,
        shape: Shape,
        cameraPos: Vec3,
        topology: PrimitiveTopology,
        faces: Boolean
    ): Int {
        if (draws.isEmpty()) return 0

        var visible = draws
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
        faceDraws.values.forEach { it.close() }
        edgeDraws.values.forEach { it.close() }
        faceDraws.clear()
        edgeDraws.clear()
    }

    companion object {
        /** Options that are baked into the vertex data and therefore force a re-upload. */
        fun signatureOf(shape: Shape, options: Options): String =
            "${shape.color.rgb}|${options.blockSize}|${options.fillOpacity}|${options.outlineOpacity}|${options.drawMode}"

        /** Buffers start empty; regions upload themselves the first frame they are visible. */
        fun create(shape: Shape, options: Options): GpuShapeBuffers =
            GpuShapeBuffers(HashMap(), HashMap(), signatureOf(shape, options))

        private fun upload(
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
                    return RegionDraw(
                        gpuBuffer, it.drawState().indexCount(), region.bounds, region.center, region.version
                    )
                }
            }
        }
    }
}
