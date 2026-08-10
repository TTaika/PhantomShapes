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
 * here and done once:
 *
 *  - blocks are stored as flat, shape-relative floats instead of [Vec3] objects
 *  - each block gets a 6-bit mask of which faces are *not* touching another phantom block, so
 *    interior faces can be skipped at emit time
 *  - blocks are bucketed into [REGION_SIZE]-cubed regions with exact world-space bounds, so whole
 *    regions can be frustum-culled and depth-sorted instead of individual blocks
 *
 * Each region keeps its raw block list, so a single world edit can rebuild just the regions it
 * touches via [setBlockDrawn] instead of regenerating the whole shape.
 */
class ShapeMesh private constructor(
    private val origin: Vec3,
    val regions: List<Region>,
    private val regionsByKey: Long2ObjectOpenHashMap<Region>,
    /** Every position the shape geometry occupies, ignoring world occlusion. */
    private val covered: LongOpenHashSet,
    /** Positions currently drawn, i.e. those that passed the world-occlusion test. */
    private val active: LongOpenHashSet
) {
    val blockCount: Int get() = active.size

    /**
     * Whether the shape's geometry occupies [x],[y],[z].
     *
     * Used to decide if a world block change can affect this shape at all. The old `isInRange` test
     * was a 2D radius check, so for a radius-128 sphere any block placed within 128 blocks forced a
     * full rebuild.
     */
    fun coversBlock(x: Int, y: Int, z: Int): Boolean = covered.contains(BlockPos.asLong(x, y, z))

    /**
     * Marks the phantom block at [x],[y],[z] as drawn or hidden and rebuilds only the regions whose
     * geometry actually changed -- its own, plus any neighbouring region whose face masks referenced
     * it across a region boundary.
     *
     * @return the regions that were rebuilt, empty if nothing changed
     */
    fun setBlockDrawn(x: Int, y: Int, z: Int, drawn: Boolean): List<Region> {
        val key = BlockPos.asLong(x, y, z)
        if (!covered.contains(key)) return emptyList()
        if (drawn == active.contains(key)) return emptyList()

        if (drawn) active.add(key) else active.remove(key)

        // The block itself plus its six neighbours may sit in different regions, and all of their
        // face masks depend on this block's occupancy.
        val affected = LongOpenHashSet(7)
        affected.add(regionKey(x, y, z))
        for (o in OFFSETS) affected.add(regionKey(x + o[0], y + o[1], z + o[2]))

        val rebuilt = ArrayList<Region>(affected.size)
        val iter = affected.iterator()
        while (iter.hasNext()) {
            val region = regionsByKey.get(iter.nextLong()) ?: continue
            region.rebuild(active, origin)
            rebuilt.add(region)
        }
        return rebuilt
    }

    /**
     * One [REGION_SIZE]-cubed bucket of blocks.
     *
     * [version] increments on every rebuild so cached GPU buffers can tell they are stale.
     */
    class Region(val key: Long, private val raw: List<Vec3>) {
        var positions: FloatArray = FloatArray(0); private set
        var faceMasks: ByteArray = ByteArray(0); private set
        var bounds: AABB = EMPTY_BOUNDS; private set
        var center: Vec3 = Vec3.ZERO; private set
        var version: Int = 0; private set

        val blockCount: Int get() = faceMasks.size
        val isEmpty: Boolean get() = faceMasks.isEmpty()

        fun rebuild(active: LongOpenHashSet, origin: Vec3) {
            val drawn = raw.filter {
                active.contains(BlockPos.asLong(fastFloor(it.x), fastFloor(it.y), fastFloor(it.z)))
            }
            version++

            if (drawn.isEmpty()) {
                positions = FloatArray(0)
                faceMasks = ByteArray(0)
                bounds = EMPTY_BOUNDS
                center = Vec3.ZERO
                return
            }

            val count = drawn.size
            val pos = FloatArray(count * 3)
            val masks = ByteArray(count)

            var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE

            for ((i, block) in drawn.withIndex()) {
                pos[i * 3] = (block.x - origin.x).toFloat()
                pos[i * 3 + 1] = (block.y - origin.y).toFloat()
                pos[i * 3 + 2] = (block.z - origin.z).toFloat()

                val bx = fastFloor(block.x); val by = fastFloor(block.y); val bz = fastFloor(block.z)
                var mask = 0
                for (face in OFFSETS.indices) {
                    val o = OFFSETS[face]
                    if (!active.contains(BlockPos.asLong(bx + o[0], by + o[1], bz + o[2]))) {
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

            positions = pos
            faceMasks = masks
            // Blocks are drawn as unit cubes anchored at their position, so grow the far corner
            bounds = AABB(minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0)
            center = Vec3((minX + maxX + 1.0) / 2.0, (minY + maxY + 1.0) / 2.0, (minZ + maxZ + 1.0) / 2.0)
        }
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

        private val EMPTY_BOUNDS = AABB(0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

        private val OFFSETS = arrayOf(
            intArrayOf(0, 1, 0),  // up
            intArrayOf(0, -1, 0), // down
            intArrayOf(0, 0, 1),  // south
            intArrayOf(0, 0, -1), // north
            intArrayOf(1, 0, 0),  // east
            intArrayOf(-1, 0, 0)  // west
        )

        /**
         * @param blocks world-space positions of the raw shape geometry
         * @param origin the shape origin; positions are stored relative to it because the renderer
         *   translates to the shape origin before drawing
         * @param isVisible world-occlusion test; blocks failing it are hidden but still tracked, so
         *   breaking the covering block can reveal them again without regenerating the shape
         */
        fun build(blocks: Collection<Vec3>, origin: Vec3, isVisible: (Vec3) -> Boolean): ShapeMesh {
            val covered = LongOpenHashSet(blocks.size)
            val active = LongOpenHashSet(blocks.size)
            val buckets = Long2ObjectOpenHashMap<MutableList<Vec3>>(blocks.size / 64 + 16)

            for (block in blocks) {
                val bx = fastFloor(block.x); val by = fastFloor(block.y); val bz = fastFloor(block.z)
                covered.add(BlockPos.asLong(bx, by, bz))
                if (isVisible(block)) active.add(BlockPos.asLong(bx, by, bz))

                val key = regionKey(bx, by, bz)
                var list = buckets.get(key)
                if (list == null) {
                    list = ArrayList()
                    buckets.put(key, list)
                }
                list.add(block)
            }

            val regionsByKey = Long2ObjectOpenHashMap<Region>(buckets.size)
            val regions = ArrayList<Region>(buckets.size)
            for (entry in buckets.long2ObjectEntrySet()) {
                val region = Region(entry.longKey, entry.value)
                region.rebuild(active, origin)
                regionsByKey.put(entry.longKey, region)
                // Kept even when empty: breaking the block that hides it makes it non-empty later
                regions.add(region)
            }

            return ShapeMesh(origin, regions, regionsByKey, covered, active)
        }

        private fun regionKey(x: Int, y: Int, z: Int): Long = BlockPos.asLong(
            Math.floorDiv(x, REGION_SIZE), Math.floorDiv(y, REGION_SIZE), Math.floorDiv(z, REGION_SIZE)
        )

        private fun fastFloor(value: Double): Int = floor(value).toInt()
    }
}
