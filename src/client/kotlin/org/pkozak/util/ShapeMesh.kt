package org.pkozak.util

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.floor

/**
 * Precomputed, spatially bucketed representation of a shape's phantom blocks.
 *
 * A radius-128 sphere is ~172k blocks. Rebuilding and sorting that list every frame is what makes
 * large shapes unusable, so all the per-block work that does not depend on the camera is hoisted
 * here and done once per shape change:
 *
 *  - blocks are stored as flat, shape-relative floats instead of [Vec3] objects
 *  - each block gets a 6-bit mask of which faces are *not* touching another phantom block, so
 *    interior faces can be skipped at emit time
 *  - blocks are bucketed into [REGION_SIZE]-cubed regions with exact world-space bounds, so whole
 *    regions can be frustum-culled and depth-sorted instead of individual blocks
 *
 * Per frame the renderer then only walks the regions the camera can actually see.
 */
class ShapeMesh private constructor(
    val regions: List<Region>,
    val blockCount: Int,
    /** Every position the shape geometry occupies, world-space, ignoring world occlusion. */
    private val coveredKeys: LongOpenHashSet
) {
    /**
     * Whether the shape's geometry actually occupies [pos].
     *
     * Used to decide if a world block change can affect this shape. The old `isInRange` test was a
     * 2D radius check, so for a radius-128 sphere *any* block placed within 128 blocks triggered a
     * full rebuild. A hollow shell occupies a vanishingly small fraction of that volume, so testing
     * the real geometry turns "rebuild constantly" into "rebuild only when you build on the shape".
     */
    fun coversBlock(x: Int, y: Int, z: Int): Boolean = coveredKeys.contains(BlockPos.asLong(x, y, z))

    /**
     * One [REGION_SIZE]-cubed bucket of blocks.
     *
     * @param positions flat x,y,z triples relative to the shape origin
     * @param faceMasks one byte per block; bit N set means face N has no neighbouring phantom block
     * @param bounds world-space bounds, used for frustum culling
     * @param center world-space centre, used for back-to-front sorting
     */
    class Region(
        val positions: FloatArray,
        val faceMasks: ByteArray,
        val bounds: AABB,
        val center: Vec3
    ) {
        val blockCount: Int get() = faceMasks.size
    }

    companion object {
        const val REGION_SIZE = 16

        // Face bit assignments, matching the emit order in RenderUtil
        const val FACE_UP = 0
        const val FACE_DOWN = 1
        const val FACE_SOUTH = 2
        const val FACE_NORTH = 3
        const val FACE_EAST = 4
        const val FACE_WEST = 5

        private val OFFSETS = arrayOf(
            intArrayOf(0, 1, 0),  // up
            intArrayOf(0, -1, 0), // down
            intArrayOf(0, 0, 1),  // south
            intArrayOf(0, 0, -1), // north
            intArrayOf(1, 0, 0),  // east
            intArrayOf(-1, 0, 0)  // west
        )

        /**
         * @param blocks world-space block positions of the raw shape geometry
         * @param origin the shape origin; positions are stored relative to it because the renderer
         *   translates the pose stack there before emitting
         * @param isVisible world-occlusion test; blocks failing it are excluded from the drawn mesh
         *   but still counted as covered, so world edits on them can be detected
         */
        fun build(blocks: Collection<Vec3>, origin: Vec3, isVisible: (Vec3) -> Boolean): ShapeMesh {
            val covered = LongOpenHashSet(blocks.size)
            for (block in blocks) {
                covered.add(BlockPos.asLong(fastFloor(block.x), fastFloor(block.y), fastFloor(block.z)))
            }
            if (blocks.isEmpty()) return ShapeMesh(emptyList(), 0, covered)

            val drawn = blocks.filter(isVisible)
            if (drawn.isEmpty()) return ShapeMesh(emptyList(), 0, covered)

            // Occupancy set for neighbour lookups. Rotated shapes land on non-integer coordinates,
            // so keys are rounded -- culling is then approximate for them, which is visually
            // irrelevant and still conservative enough not to punch holes in a shape.
            val occupied = LongOpenHashSet(drawn.size)
            for (block in drawn) {
                occupied.add(BlockPos.asLong(fastFloor(block.x), fastFloor(block.y), fastFloor(block.z)))
            }

            // Bucket blocks by region. fastutil's primitive map avoids boxing a Long key per block,
            // which dominated build time on shapes this size.
            val buckets = Long2ObjectOpenHashMap<MutableList<Vec3>>(drawn.size / 64 + 16)
            for (block in drawn) {
                val rx = Math.floorDiv(fastFloor(block.x), REGION_SIZE)
                val ry = Math.floorDiv(fastFloor(block.y), REGION_SIZE)
                val rz = Math.floorDiv(fastFloor(block.z), REGION_SIZE)
                val key = BlockPos.asLong(rx, ry, rz)
                var list = buckets.get(key)
                if (list == null) {
                    list = ArrayList()
                    buckets.put(key, list)
                }
                list.add(block)
            }

            val regions = ArrayList<Region>(buckets.size)
            for (bucket in buckets.values) {
                val count = bucket.size
                val positions = FloatArray(count * 3)
                val masks = ByteArray(count)

                var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
                var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE

                for ((i, block) in bucket.withIndex()) {
                    positions[i * 3] = (block.x - origin.x).toFloat()
                    positions[i * 3 + 1] = (block.y - origin.y).toFloat()
                    positions[i * 3 + 2] = (block.z - origin.z).toFloat()

                    val bx = fastFloor(block.x)
                    val by = fastFloor(block.y)
                    val bz = fastFloor(block.z)

                    var mask = 0
                    for (face in OFFSETS.indices) {
                        val o = OFFSETS[face]
                        if (!occupied.contains(BlockPos.asLong(bx + o[0], by + o[1], bz + o[2]))) {
                            mask = mask or (1 shl face)
                        }
                    }
                    masks[i] = mask.toByte()

                    if (block.x < minX) minX = block.x
                    if (block.y < minY) minY = block.y
                    if (block.z < minZ) minZ = block.z
                    if (block.x > maxX) maxX = block.x
                    if (block.y > maxY) maxY = block.y
                    if (block.z > maxZ) maxZ = block.z
                }

                // Blocks are drawn as unit cubes anchored at their position, so grow the far corner
                val bounds = AABB(minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0)
                val center = Vec3((minX + maxX + 1.0) / 2.0, (minY + maxY + 1.0) / 2.0, (minZ + maxZ + 1.0) / 2.0)
                regions.add(Region(positions, masks, bounds, center))
            }

            return ShapeMesh(regions, drawn.size, covered)
        }

        private fun fastFloor(value: Double): Int = floor(value).toInt()
    }
}
