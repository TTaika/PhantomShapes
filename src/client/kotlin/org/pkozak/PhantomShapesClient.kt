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
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.InteractionResult
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import org.pkozak.screen.ShapesScreen
import org.pkozak.shape.Shape
import org.pkozak.util.RenderUtil
import org.pkozak.util.SavedDataManager
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import kotlin.math.abs


object PhantomShapesClient : ClientModInitializer {
    private val client: Minecraft = Minecraft.getInstance()
    val logger: Logger = LoggerFactory.getLogger("phantomshapes")
    val options = Options()

    private var loaded = false
    var overwriteProtection = false

    private var shapes = mutableListOf<Shape>()
    private var shapeBlockCache = mutableMapOf<String, List<Vec3>>()

    private const val POSITION_THRESHOLD: Double = 0.04 // Minimum distance change to trigger re-sort
    private const val ROTATION_THRESHOLD: Double = 0.5 // Minimum rotation angle change to trigger re-sort

    private var lastCameraPosition: Vec3? = null
    private var lastCameraYaw = 0f
    private var lastCameraPitch = 0f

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

            val camera = context.levelState().cameraRenderState
            val cameraPos = camera.pos
            val renderDistance = client.options.renderDistance().get() * 16

            if (options.drawMode != Options.DrawMode.EDGES && needsResort(cameraPos, camera.yRot, camera.xRot)) {
                // Sort shapes from farthest to nearest to ensure correct rendering order to retain correct
                // transparency when looking through multiple shapes
                shapes.sortWith { shape1, shape2 ->
                    val dist1: Double = shape1.pos.distanceTo(cameraPos)
                    val dist2: Double = shape2.pos.distanceTo(cameraPos)
                    dist2.compareTo(dist1)
                }

                val frustum = camera.cullFrustum
                for (shape in shapes) {
                    val distance = shape.pos.distanceTo(cameraPos)

                    // Skip rendering if the shape is disabled or too far away
                    if (!shape.enabled || distance > renderDistance) continue

                    // Check if the shape is visible in the frustum
                    if (frustum != null && !frustum.isVisible(shape.getBoundingBox())) continue
                    shape.shouldReorder = true
                }
            }

            for (shape in shapes) {
                val distance = shape.pos.distanceTo(cameraPos)

                // Skip rendering if the shape is disabled or too far away
                if (!shape.enabled || distance > renderDistance) continue
                renderShape(context, shape, cameraPos)
            }

            updateLastCameraState(cameraPos, camera.yRot, camera.xRot)
        })

        // Listen for block break events to update rendered shape blocks
        ClientPlayerBlockBreakEvents.AFTER.register { _, _, blockPos, _ ->
            if (!options.renderShapes || options.drawOnBlocks) return@register
            for (shape in shapes) {
                if (shape.isInRange(blockPos.x, blockPos.z)) {
                    shape.shouldRerender = true
                }
            }
        }

        // Listen for block place events to update rendered shape blocks
        UseBlockCallback.EVENT.register { _, _, _, hitResult ->
            if (!options.renderShapes || options.drawOnBlocks) return@register InteractionResult.PASS
            val blockPos = hitResult.blockPos
            for (shape in shapes) {
                if (shape.isInRange(blockPos.x, blockPos.z)) {
                    shape.shouldRerender = true
                }
            }

            return@register InteractionResult.PASS
        }

        // Singleplayer runs a local server, so joining covers both cases
        ClientPlayConnectionEvents.JOIN.register(ClientPlayConnectionEvents.Join { _, _, _ -> loadShapes() })

        ClientPlayConnectionEvents.DISCONNECT.register(ClientPlayConnectionEvents.Disconnect { _, _ ->
            logger.info("Disconnected from server, clearing shapes")
            shapes.clear()
            shapeBlockCache.clear()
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

    private fun renderShape(context: LevelRenderContext, shape: Shape, cameraPos: Vec3) {
        // Regenerate the block list only when the shape actually changed; this is the expensive part
        // (shape generation plus the air/replaceable filter), so it stays cached across frames.
        if (shape.shouldRerender || !shapeBlockCache.containsKey(shape.name)) {
            var blockList = shape.generateTransformedBlocks().toList()

            if (!options.drawOnBlocks) {
                blockList = blockList.filter { block ->
                    val blockPos = BlockPos(block.x.toInt(), block.y.toInt(), block.z.toInt())
                    val blockState = client.level?.getBlockState(blockPos) ?: return@filter false
                    blockState.isAir || blockState.canBeReplaced()
                }
            }

            shapeBlockCache[shape.name] = blockList
            shape.blockAmount = blockList.size
            shape.shouldRerender = false
            shape.shouldReorder = true
        }

        // Re-sort against the camera only when it has actually moved enough to matter
        if (shape.shouldReorder) {
            shapeBlockCache[shape.name] =
                shapeBlockCache[shape.name]!!.sortedBy { it.distanceToSqr(cameraPos) }
            shape.shouldReorder = false
        }

        val blocks = shapeBlockCache[shape.name] ?: return
        if (blocks.isEmpty()) return

        val poseStack = context.poseStack()
        val collector = context.submitNodeCollector()

        poseStack.pushPose()
        // Vertices are emitted relative to the shape origin, so move into camera-relative world space
        poseStack.translate(
            shape.pos.x - cameraPos.x,
            shape.pos.y - cameraPos.y,
            shape.pos.z - cameraPos.z
        )

        if (options.drawMode != Options.DrawMode.EDGES) {
            collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads()) { pose, buffer ->
                RenderUtil.emitFaces(pose, buffer, blocks, shape, options.blockSize, options.fillOpacity)
            }
        }

        if (options.drawMode != Options.DrawMode.FACES) {
            collector.submitCustomGeometry(poseStack, RenderTypes.lines()) { pose, buffer ->
                RenderUtil.emitEdges(pose, buffer, blocks, shape, options.blockSize, options.outlineOpacity)
            }
        }

        poseStack.popPose()
    }

    private fun needsResort(currentPos: Vec3, currentYaw: Float, currentPitch: Float): Boolean {
        val last = lastCameraPosition
        if (last == null) {
            updateLastCameraState(currentPos, currentYaw, currentPitch)
            return false
        }
        val distanceMoved = currentPos.distanceTo(last)
        val yawChange = abs(currentYaw - lastCameraYaw)
        val pitchChange = abs(currentPitch - lastCameraPitch)

        return distanceMoved > POSITION_THRESHOLD || yawChange > ROTATION_THRESHOLD || pitchChange > ROTATION_THRESHOLD
    }

    private fun updateLastCameraState(position: Vec3, yaw: Float, pitch: Float) {
        this.lastCameraPosition = position
        this.lastCameraYaw = yaw
        this.lastCameraPitch = pitch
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
        shapeBlockCache.keys.removeIf { it !in shapeNames }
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
