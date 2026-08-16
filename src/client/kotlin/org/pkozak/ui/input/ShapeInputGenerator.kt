package org.pkozak.ui.input

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.layouts.GridLayout
import net.minecraft.core.Vec3i
import org.pkozak.shape.*

/**
 * This widget is responsible for generating the input fields for the shape properties.
 * It generates inputs for unique properties of each shape type
 * `Name`, `position` and `color` are common for all shapes.
 *
 * Rotation is technically not unique, but not shapes can practically benefit from it, so sometimes its omitted.
 * @param textRenderer Minecraft text renderer, retrieved from the context or the client
 */
class ShapeInputGenerator(private val textRenderer: Font) {
    var shapeType: ShapeType = ShapeType.CUBE

    // Store all the elements in a list so we can return them for the required overload
    private val elements = mutableListOf<ShapeInput>()

    var grid: GridLayout = GridLayout().columnSpacing(4).rowSpacing(20)
    private var adder = grid.createRowHelper(3)

    fun generateInputs(): GridLayout {
        grid = GridLayout().columnSpacing(4).rowSpacing(20) // Reset the grid
        adder = grid.createRowHelper(3) // Reset the adder

        elements.clear()

        when (shapeType) {
            ShapeType.CUBE -> {
                elements.add(ShapePropertyInput(textRenderer, "Width", "3").apply { label = "Dimensions" })
                elements.add(ShapePropertyInput(textRenderer, "Height", "3").apply { label = null })
                elements.add(ShapePropertyInput(textRenderer, "Depth", "3").apply { label = null })
            }

            ShapeType.CYLINDER -> {
                elements.add(ShapePropertyInput(textRenderer, "Radius", "5"))
                elements.add(ShapePropertyInput(textRenderer, "Height", "3"))
                addRotationInputs()
            }

            ShapeType.SPHERE -> {
                elements.add(ShapePropertyInput(textRenderer, "Radius", "5"))
            }

            ShapeType.ARCH -> {
                elements.add(ShapePropertyInput(textRenderer, "Radius", "6"))
                elements.add(ShapePropertyInput(textRenderer, "Height", "5"))
                addRotationInputs()
            }

            ShapeType.POLYGON -> {
                elements.add(ShapePropertyInput(textRenderer, "Radius", "5", ShapePropertyInput.Constraint(3, null)))
                elements.add(ShapePropertyInput(textRenderer, "Height", "1"))
                elements.add(ShapePropertyInput(textRenderer, "Sides", "6", ShapePropertyInput.Constraint(3, 12)))
                addRotationInputs()
            }

            ShapeType.TORUS -> {
                elements.add(ShapePropertyInput(
                    textRenderer, "Major r.", "6", ShapePropertyInput.Constraint(3, null)
                ).apply {
                    label = "Radii"
                    tooltipText = "Major radius (Distance of the ring from the center)"
                })
                elements.add(ShapePropertyInput(
                    textRenderer, "Minor r.", "5", ShapePropertyInput.Constraint(3, null)
                ).apply {
                    label = null
                    tooltipText = "Minor radius (Thickness of the ring)"
                })
                addRotationInputs()
            }

            ShapeType.CIRCLE -> {
                elements.add(ShapePropertyInput(textRenderer, "Radius", "5"))
                addRotationInputs()
            }

            ShapeType.SQUARE -> {
                elements.add(ShapePropertyInput(textRenderer, "Side", "5"))
                addRotationInputs()
            }

            ShapeType.RECTANGLE -> {
                elements.add(ShapePropertyInput(textRenderer, "Width", "5").apply { label = "Sides" })
                elements.add(ShapePropertyInput(textRenderer, "Length", "3").apply { label = null })
                addRotationInputs()
            }
        }

        // If there are rotation inputs, make sure they are in the next row, by making the last element of the first row take up more columns
        // We have 2 possible edge cases
        when (elements.size) {
            4 -> {
                adder.addChild(elements[0], 3)
                adder.addChild(elements[1])
                adder.addChild(elements[2])
                adder.addChild(elements[3])
            }

            5 -> {
                adder.addChild(elements[0])
                adder.addChild(elements[1], 2)
                adder.addChild(elements[2])
                adder.addChild(elements[3])
                adder.addChild(elements[4])
            }

            else -> {
                for (element in elements) {
                    adder.addChild(element)
                }
            }
        }

        return grid
    }

    fun getLabels(): List<Label> {
        val labels = mutableListOf<Label>()
        for (element in elements) {
            val label = element.getLabel()
            if (label != null) {
                labels.add(label)
            }
        }
        return labels
    }

    private fun addRotationInputs() {
        elements.add(
            ShapeRotationInput(
                ShapeRotationInput.Axis.X, true
            )
        ) // Show the "Rotation" label only once and at the beginning
        elements.add(ShapeRotationInput(ShapeRotationInput.Axis.Y))
        elements.add(ShapeRotationInput(ShapeRotationInput.Axis.Z))
    }

    private fun addRotationListeners(editedShape: Shape) {
        val inputs = elements.slice(elements.size - 3 until elements.size)
        inputs[0].setInputValue(editedShape.rotation.x.toString())
        inputs[0].setResponder(fun(rotationX: String) {
            editedShape.rotation.x = rotationX.toInt()
            editedShape.shouldRerender = true
        })

        inputs[1].setInputValue(editedShape.rotation.y.toString())
        inputs[1].setResponder(fun(rotationY: String) {
            editedShape.rotation.y = rotationY.toInt()
            editedShape.shouldRerender = true
        })
        inputs[2].setInputValue(editedShape.rotation.z.toString())
        inputs[2].setResponder(fun(rotationZ: String) {
            editedShape.rotation.z = rotationZ.toInt()
            editedShape.shouldRerender = true
        })
    }

    fun checkForError(): String? {
        elements.forEach {
            val error = it.checkForError()
            if (error != null) {
                return error
            }

        }
        return null
    }

    fun editShape(editedShape: Shape): GridLayout {
        this.shapeType = editedShape.type
        val grid = generateInputs()

        // Load in the current values, we know what the order is of the inputs based on the generate function
        when (shapeType) {
            ShapeType.CUBE -> {
                val listener = fun(_: String) {
                    // We still need to check for errors, because the listener groups all the inputs together
                    if (elements.slice(0..2).any { it.checkForError() !== null }) return
                    val vec = Vec3i(
                        elements[0].getInputValue().toInt(), elements[1].getInputValue().toInt(), elements[2].getInputValue().toInt()
                    )
                    (editedShape as Cube).dimensions = vec
                    editedShape.shouldRerender = true
                }

                elements[0].setInputValue((editedShape as Cube).dimensions.x.toString())
                elements[1].setInputValue(editedShape.dimensions.y.toString())
                elements[2].setInputValue(editedShape.dimensions.z.toString())

                elements[0].setResponder(listener)
                elements[1].setResponder(listener)
                elements[2].setResponder(listener)
            }

            ShapeType.SPHERE -> {
                elements[0].setInputValue((editedShape as Sphere).radius.toString())
                elements[0].setResponder(fun(radius: String) {
                    editedShape.radius = radius.toInt()
                    editedShape.shouldRerender = true
                })
            }

            ShapeType.CYLINDER -> {
                elements[0].setInputValue((editedShape as Cylinder).radius.toString())
                elements[0].setResponder(fun(radius: String) {
                    editedShape.radius = radius.toInt()
                    editedShape.shouldRerender = true
                })

                elements[1].setInputValue(editedShape.height.toString())
                elements[1].setResponder(fun(height: String) {
                    editedShape.height = height.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }

            ShapeType.ARCH -> {
                elements[0].setInputValue((editedShape as Arch).radius.toString())
                elements[0].setResponder(fun(radius: String) {
                    editedShape.radius = radius.toInt()
                    editedShape.shouldRerender = true
                })

                elements[1].setInputValue(editedShape.width.toString())
                elements[1].setResponder(fun(width: String) {
                    editedShape.width = width.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }

            ShapeType.POLYGON -> {
                elements[0].setInputValue((editedShape as Polygon).radius.toString())
                elements[0].setResponder(fun(radius: String) {
                    editedShape.radius = radius.toInt()
                    editedShape.shouldRerender = true
                })

                elements[1].setInputValue(editedShape.height.toString())
                elements[1].setResponder(fun(height: String) {
                    editedShape.height = height.toInt()
                    editedShape.shouldRerender = true
                })

                elements[2].setInputValue(editedShape.sides.toString())
                elements[2].setResponder(fun(sides: String) {
                    editedShape.sides = sides.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }

            ShapeType.TORUS -> {
                elements[0].setInputValue((editedShape as Torus).radius.toString())
                elements[0].setResponder(fun(radius: String) {
                    editedShape.radius = radius.toInt()
                    editedShape.shouldRerender = true
                })

                elements[1].setInputValue(editedShape.minorRadius.toString())
                elements[1].setResponder(fun(minorRadius: String) {
                    editedShape.minorRadius = minorRadius.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }

            ShapeType.CIRCLE -> {
                elements[0].setInputValue((editedShape as Circle).radius.toString())
                elements[0].setResponder(fun(radius: String) {
                    editedShape.radius = radius.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }

            ShapeType.SQUARE -> {
                elements[0].setInputValue((editedShape as Square).size.toString())
                elements[0].setResponder(fun(size: String) {
                    editedShape.size = size.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }

            ShapeType.RECTANGLE -> {
                elements[0].setInputValue((editedShape as Rectangle).width.toString())
                elements[0].setResponder(fun(width: String) {
                    editedShape.width = width.toInt()
                    editedShape.shouldRerender = true
                })

                elements[1].setInputValue(editedShape.length.toString())
                elements[1].setResponder(fun(length: String) {
                    editedShape.length = length.toInt()
                    editedShape.shouldRerender = true
                })
                addRotationListeners(editedShape)
            }
        }

        return grid
    }

    /**
     * Get the shape properties from the input fields
     */
    fun <T : Shape> getShapeProperties(shape: T): T {
        when (shapeType) {
            ShapeType.CUBE -> {
                val width = elements[0].getInputValue().toInt()
                val height = elements[1].getInputValue().toInt()
                val depth = elements[2].getInputValue().toInt()
                (shape as Cube).dimensions = Vec3i(width, height, depth)
                return shape
            }

            ShapeType.SPHERE -> {
                val radius = elements[0].getInputValue().toInt()
                (shape as Sphere).radius = radius
                return shape
            }

            ShapeType.CYLINDER -> {
                val radius = elements[0].getInputValue().toInt()
                val height = elements[1].getInputValue().toInt()
                (shape as Cylinder).radius = radius
                shape.height = height
                return shape
            }

            ShapeType.ARCH -> {
                val radius = elements[0].getInputValue().toInt()
                val width = elements[1].getInputValue().toInt()
                (shape as Arch).radius = radius
                shape.width = width
                return shape
            }

            ShapeType.POLYGON -> {
                val radius = elements[0].getInputValue().toInt()
                val height = elements[1].getInputValue().toInt()
                val sides = elements[2].getInputValue().toInt()
                (shape as Polygon).radius = radius
                shape.height = height
                shape.sides = sides
                return shape
            }

            ShapeType.TORUS -> {
                val radius = elements[0].getInputValue().toInt()
                val minorRadius = elements[1].getInputValue().toInt()
                (shape as Torus).radius = radius
                shape.minorRadius = minorRadius
                return shape
            }

            ShapeType.CIRCLE -> {
                val radius = elements[0].getInputValue().toInt()
                (shape as Circle).radius = radius
                return shape
            }

            ShapeType.SQUARE -> {
                val size = elements[0].getInputValue().toInt()
                (shape as Square).size = size
                return shape
            }

            ShapeType.RECTANGLE -> {
                val width = elements[0].getInputValue().toInt()
                val length = elements[1].getInputValue().toInt()
                (shape as Rectangle).width = width
                shape.length = length
                return shape
            }
        }
    }
}
