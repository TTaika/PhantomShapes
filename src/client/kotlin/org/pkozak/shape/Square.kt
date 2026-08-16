package org.pkozak.shape

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import org.pkozak.util.MathUtil
import java.awt.Color

/**
 * A flat square outline, lying on the XZ plane.
 * Just like the cube, it grows from its position towards the positive X and Z axes.
 * Use the rotation to stand it up.
 */
class Square(
    override var name: String, override var color: Color, override var pos: Vec3d, var size: Int
) : Shape() {
    override val type = ShapeType.SQUARE

    override fun generateBlocks(): MutableSet<Vec3d> {
        return MathUtil.rectangleOutline(pos, size, size)
    }

    override fun isInRange(x: Int, z: Int): Boolean {
        return x >= pos.x && x <= pos.x + size && z >= pos.z && z <= pos.z + size
    }

    override fun getBoundingBox(): Box {
        return Box(pos.x, pos.y, pos.z, pos.x + size, pos.y + 1, pos.z + size)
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
            put("size", size)
            put("enabled", enabled)
            put("rotation", rotation.toJsonObject())
        }

        return json
    }
}
