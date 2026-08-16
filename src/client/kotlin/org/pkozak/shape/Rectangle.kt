package org.pkozak.shape

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.pkozak.util.MathUtil
import java.awt.Color

/**
 * A flat rectangle outline, lying on the XZ plane.
 * Just like the cube, it grows from its position towards the positive X and Z axes.
 * Use the rotation to stand it up.
 *
 * @param width The length of the side along the X axis
 * @param length The length of the side along the Z axis
 */
class Rectangle(
    override var name: String, override var color: Color, override var pos: Vec3, var width: Int, var length: Int
) : Shape() {
    override val type = ShapeType.RECTANGLE

    override fun generateBlocks(): MutableSet<Vec3> {
        return MathUtil.rectangleOutline(pos, width, length)
    }

    override fun isInRange(x: Int, z: Int): Boolean {
        return x >= pos.x && x <= pos.x + width && z >= pos.z && z <= pos.z + length
    }

    override fun getBoundingBox(): AABB {
        return AABB(pos.x, pos.y, pos.z, pos.x + width, pos.y + 1, pos.z + length)
    }

    override fun toJsonObject(): JsonObject {
        val json = buildJsonObject {
            put("name", name)
            put("type", type.toString())
            put("color", color.rgb)
            put("pos", buildJsonObject {
                put("x", pos.x)
                put("y", pos.y)
                put("z", pos.z)
            })
            put("width", width)
            put("length", length)
            put("enabled", enabled)
            put("rotation", rotation.toJsonObject())
        }

        return json
    }
}
