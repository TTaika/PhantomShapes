package org.pkozak.ui

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import java.awt.Color

class ColorSquare(
    private var x: Int, private var y: Int, private val color: Color
) : AbstractWidget(x, y, 16, 16, Component.literal("")) {
    constructor(color: Color) : this(0, 0, color)

    override fun getX(): Int {
        return x
    }

    override fun getY(): Int {
        return y
    }

    override fun setX(x: Int) {
        this.x = x
    }

    override fun setY(y: Int) {
        this.y = y
    }

    override fun getWidth(): Int {
        return 16
    }

    override fun getHeight(): Int {
        return 16
    }

    override fun extractWidgetRenderState(
        extractor: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        extractor.outline(x, y, 16, 16, ARGB.color(140, 255, 255, 255))
        extractor.fill(x + 1, y + 1, x + 15, y + 15, color.rgb)
    }

    // We don't need to handle any mouse events
    override fun updateWidgetNarration(builder: NarrationElementOutput) {}
}
