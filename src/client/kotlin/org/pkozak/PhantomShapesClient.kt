package org.pkozak

import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.client.renderer.rendertype.RenderTypes
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.InteractionResult
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import org.pkozak.screen.ShapesScreen
import org.pkozak.shape.Shape
import org.pkozak.util.GpuShapeBuffers
import org.pkozak.util.RenderUtil
import org.pkozak.util.ShapeMesh
import org.pkozak.util.SavedDataManager
import org.slf4j.Logger
import org.slf4j.LoggerFactory


object PhantomShapesClient : ClientModInitializer {
    private val client: Minecraft = Minecraft.getInstance()
    val logger: Logger = LoggerFactory.getLogger("phantomshapes")
    val options = Options()

    private var loaded = false
    var overwriteProtection = false

    private var shapes = mutableListOf<Shape>()
    private var shapeMeshCache = mutableMapOf<String, ShapeMesh>()
    private var gpuBufferCache = mutableMapOf<String, GpuShapeBuffers>()

    /** Set if the persistent-buffer path ever throws; we then stay on the submit path for good. */
    private var gpuPathFailed = false

    private fun gpuEnabled() = options.useGpuBuffers && !gpuPathFailed

    /**
     * World edits queued for re-evaluation. They are resolved on the next frame rather than in the
     * event itself because UseBlockCallback fires *before* the block is actually placed, so the
     * world does not yet hold the state we need to test.
     */
    private val pendingBlockUpdates = LongOpenHashSet()

    /**
     * Applies queued world edits to the affected shapes, rebuilding only the regions that changed
     * and dropping only those regions' GPU buffers. Placing one block used to regenerate the entire
     * shape and re-upload every vertex of it.
     */
    private fun processPendingBlockUpdates() {
        if (pendingBlockUpdates.isEmpty()) return
        val level = client.level ?: run { pendingBlockUpdates.clear(); return }

        val positions = pendingBlockUpdates.toLongArray()
        pendingBlockUpdates.clear()

        for (packed in positions) {
            val pos = BlockPos.of(packed)
            val state = level.getBlockState(pos)
            val drawn = options.drawOnBlocks || state.isAir || state.canBeReplaced()

            for (shape in shapes) {
                val mesh = shapeMeshCache[shape.name] ?: continue
                val changed = mesh.setBlockDrawn(pos.x, pos.y, pos.z, drawn)
                if (changed.isEmpty()) continue
                shape.blockAmount = mesh.blockCount
                gpuBufferCache[shape.name]?.invalidate(changed)
            }
        }
    }

    /** Queues a world edit if any shape's geometry occupies that position. */
    private fun queueBlockUpdate(pos: BlockPos) {
        for (shape in shapes) {
            val mesh = shapeMeshCache[shape.name] ?: continue
            if (mesh.coversBlock(pos.x, pos.y, pos.z)) {
                pendingBlockUpdates.add(pos.asLong())
                return
            }
        }
    }


    // 26.2 requires key mappings to declare a registered category object rather than a raw string
    private val keyCategory: KeyMapping.Category =
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath("phantomshapes", "controls"))

    private var menuKeyBinding = KeyMappingHelper.registerKeyMapping(
        KeyMapping("key.phantomshapes.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, keyCategory)
    )

    private val toggleRenderKeyBinding = KeyMappingHelper.registerKeyMapping(
        KeyMapping(
            "key.phantomshapes.toggle_render", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, keyCategory
        )
    )

    private var rerenderShapesKeyBinding = KeyMappingHelper.registerKeyMapping(
        KeyMapping(
            "key.phantomshapes.rerender_shapes", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, keyCategory
        )
    )

    override fun onInitializeClient() {
        // 26.2 replaced WorldRenderEvents with a submit/collect pass -- geometry is handed to the
        // node collector here and drawn later by the render type's own pipeline.
        LevelRenderEvents.COLLECT_SUBMITS.register(LevelRenderEvents.CollectSubmits { context ->
            if (!options.renderShapes) return@CollectSubmits
            processPendingBlockUpdates()
            if (gpuEnabled()) return@CollectSubmits

            val camera = context.levelState().cameraRenderState
            val cameraPos = camera.pos
            val frustum = camera.cullFrustum
            val renderDistance = client.options.renderDistance().get() * 16

            if (options.drawMode != Options.DrawMode.EDGES) {
                // Sort shapes from farthest to nearest to ensure correct rendering order to retain correct
                // transparency when looking through multiple shapes
                shapes.sortWith { shape1, shape2 ->
                    val dist1: Double = shape1.pos.distanceTo(cameraPos)
                    val dist2: Double = shape2.pos.distanceTo(cameraPos)
                    dist2.compareTo(dist1)
                }
            }

            for (shape in shapes) {
                val distance = shape.pos.distanceTo(cameraPos)

                // Skip rendering if the shape is disabled or too far away
                if (!shape.enabled || distance > renderDistance) continue
                renderShape(context, shape, cameraPos, frustum)
            }
        })

        // The persistent-buffer path issues real draw commands, so it has to run at actual render
        // time rather than during the collect pass.
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(LevelRenderEvents.AfterTranslucentTerrain { context ->
            if (!options.renderShapes || !gpuEnabled()) return@AfterTranslucentTerrain
            processPendingBlockUpdates()

            val camera = context.levelState().cameraRenderState
            val cameraPos = camera.pos
            val frustum = camera.cullFrustum
            val renderDistance = client.options.renderDistance().get() * 16

            try {
                for (shape in shapes) {
                    if (!shape.enabled || shape.pos.distanceTo(cameraPos) > renderDistance) continue
                    val mesh = meshFor(shape) ?: continue
                    if (mesh.regions.isEmpty()) continue

                    val signature = GpuShapeBuffers.signatureOf(shape, options)
                    var buffers = gpuBufferCache[shape.name]
                    if (buffers == null || buffers.signature != signature) {
                        buffers?.close()
                        buffers = GpuShapeBuffers.create(shape, options)
                        gpuBufferCache[shape.name] = buffers
                    }
                    buffers.render(mesh, shape, options, cameraPos, frustum)
                }
            } catch (e: Throwable) {
                // Never take the game down over an optimisation -- drop back to the path we know works.
                gpuPathFailed = true
                releaseGpuBuffers()
                logger.error("GPU buffer rendering failed, falling back to per-frame geometry", e)
            }
        })

        // Listen for block break events to update rendered shape blocks
        ClientPlayerBlockBreakEvents.AFTER.register { _, _, blockPos, _ ->
            if (!options.renderShapes || options.drawOnBlocks) return@register
            queueBlockUpdate(blockPos)
        }

        // Listen for block place events to update rendered shape blocks
        UseBlockCallback.EVENT.register { _, _, _, hitResult ->
            if (!options.renderShapes || options.drawOnBlocks) return@register InteractionResult.PASS
            queueBlockUpdate(hitResult.blockPos)
            return@register InteractionResult.PASS
        }

        // Singleplayer runs a local server, so joining covers both cases
        ClientPlayConnectionEvents.JOIN.register(ClientPlayConnectionEvents.Join { _, _, _ -> loadShapes() })

        ClientPlayConnectionEvents.DISCONNECT.register(ClientPlayConnectionEvents.Disconnect { _, _ ->
            logger.info("Disconnected from server, clearing shapes")
            shapes.clear()
            shapeMeshCache.clear()
            releaseGpuBuffers()
            overwriteProtection = false
            loaded = false
        })

        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick { minecraft: Minecraft ->
            while (menuKeyBinding.consumeClick()) {
                minecraft.gui.setScreen(ShapesScreen(minecraft.gui.screen(), shapes))
            }

            while (toggleRenderKeyBinding.consumeClick()) {
                options.renderShapes = !options.renderShapes
                minecraft.gui.hud.setOverlayMessage(
                    Component.literal(
                        if (options.renderShapes) "Shapes are now visible"
                        else "Shapes are now hidden"
                    ), false
                )
            }

            while (rerenderShapesKeyBinding.consumeClick()) {
                rerenderAllShapes()
                minecraft.gui.hud.setOverlayMessage(Component.literal("Re-rendered all shapes"), false)
            }
        })
    }


    /**
     * Rebuilds the mesh only when the shape actually changed. This covers shape generation, the
     * air/replaceable filter, interior-face culling and region bucketing -- all of which used to
     * happen (or be re-sorted) per frame and made large shapes unusable.
     */
    private fun meshFor(shape: Shape): ShapeMesh? {
        if (shape.shouldRerender || !shapeMeshCache.containsKey(shape.name)) {
            val blockList: Collection<Vec3> = shape.generateTransformedBlocks()

            val mesh = ShapeMesh.build(blockList, shape.pos) { block ->
                if (options.drawOnBlocks) return@build true
                val blockPos = BlockPos(block.x.toInt(), block.y.toInt(), block.z.toInt())
                val blockState = client.level?.getBlockState(blockPos) ?: return@build false
                blockState.isAir || blockState.canBeReplaced()
            }
            shapeMeshCache[shape.name] = mesh
            shape.blockAmount = mesh.blockCount
            shape.shouldRerender = false

            // Geometry changed, so any uploaded buffers for it are stale
            gpuBufferCache.remove(shape.name)?.close()
        }
        return shapeMeshCache[shape.name]
    }

    private fun renderShape(context: LevelRenderContext, shape: Shape, cameraPos: Vec3, frustum: Frustum?) {
        val mesh = meshFor(shape) ?: return
        if (mesh.regions.isEmpty()) return

        // Only the regions the camera can actually see get emitted. For a radius-128 sphere this is
        // roughly a sixth of ~1160 regions rather than all 172k blocks.
        var visible = mesh.regions.filter { !it.isEmpty && (frustum == null || frustum.isVisible(it.bounds)) }
        if (visible.isEmpty()) return

        if (options.drawMode != Options.DrawMode.EDGES) {
            // Back-to-front so translucent faces blend correctly. Sorting a few hundred regions is
            // trivial next to sorting every block, which is what this replaced.
            visible = visible.sortedByDescending { it.center.distanceToSqr(cameraPos) }
        }

        val poseStack = context.poseStack()
        val collector = context.submitNodeCollector()

        poseStack.pushPose()
        // Vertices are emitted relative to the shape origin, so move into camera-relative world space
        poseStack.translate(
            shape.pos.x - cameraPos.x,
            shape.pos.y - cameraPos.y,
            shape.pos.z - cameraPos.z
        )

        for (region in visible) {
            if (options.drawMode != Options.DrawMode.EDGES) {
                collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads()) { pose, buffer ->
                    RenderUtil.emitFaces(pose, buffer, region, shape, options.blockSize, options.fillOpacity)
                }
            }

            if (options.drawMode != Options.DrawMode.FACES) {
                collector.submitCustomGeometry(poseStack, RenderTypes.lines()) { pose, buffer ->
                    RenderUtil.emitEdges(pose, buffer, region, shape, options.blockSize, options.outlineOpacity)
                }
            }
        }

        poseStack.popPose()
    }



    fun rerenderAllShapes() {
        if (client.level == null) return
        for (shape in shapes) {
            shape.shouldRerender = true
        }
    }

    /** Get rid of stale cache entries when a shape's name got changed */
    fun cleanupBuffers() {
        val shapeNames = shapes.map { it.name }
        shapeMeshCache.keys.removeIf { it !in shapeNames }
        gpuBufferCache.keys.filter { it !in shapeNames }.forEach { gpuBufferCache.remove(it)?.close() }
    }

    /** Frees every uploaded buffer. Safe to call repeatedly. */
    private fun releaseGpuBuffers() {
        gpuBufferCache.values.forEach { it.close() }
        gpuBufferCache.clear()
    }

    private fun loadShapes() {
        if (loaded) return
        try {
            shapes = SavedDataManager.loadShapes()
            logger.info("Loaded ${shapes.size} shapes from file")
        } catch (e: Exception) {
            logger.error("Failed to load shapes from file", e)
            logger.info("Locking the file to prevent overwriting it")
            overwriteProtection = true
        }

        for (shape in shapes) {
            shape.shouldRerender = true
        }
        loaded = true
    }
}
