package org.pkozak.util

import net.minecraft.util.math.Vec3d

class MathUtil {
    companion object {
        fun lengthSq(x: Double, y: Double, z: Double): Double {
            return (x * x) + (y * y) + (z * z)
        }

        fun lengthSq(x: Double, z: Double): Double {
            return (x * x) + (z * z)
        }

        /**
         * Generates the outline of a rectangle lying flat on the XZ plane.
         * The rectangle grows from [pos] towards the positive X and Z axes.
         *
         * @param width The length of the side along the X axis
         * @param length The length of the side along the Z axis
         */
        fun rectangleOutline(pos: Vec3d, width: Int, length: Int): MutableSet<Vec3d> {
            val positions = mutableSetOf<Vec3d>()

            for (x in 0 until width) {
                for (z in 0 until length) {
                    if (x == 0 || x == width - 1 || z == 0 || z == length - 1) {
                        positions.add(Vec3d(pos.x + x, pos.y, pos.z + z))
                    }
                }
            }

            return positions
        }
    }
}