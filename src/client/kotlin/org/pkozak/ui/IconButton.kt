package org.pkozak.ui

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractButton
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.input.InputWithModifiers
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier

class IconButton(
    x: Int, y: Int, width: Int, height: Int, var icon: Identifier?, private var iconPressAction: (IconButton) -> Unit
) : AbstractButton(x, y, width, height, Component.literal("")) {
    /**
     * In 26.2 `extractWidgetRenderState` is final on `AbstractButton` and delegates here, so the
     * button background is no longer drawn for us -- `extractDefaultSprite` does that explicitly.
     */
    override fun extractContents(
        extractor: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        extractDefaultSprite(extractor)

        val currentIcon = icon
        if (currentIcon != null) {
            val iconX = x + width / 2 - 8
            val iconY = y + height / 2 - 8
            extractor.blitSprite(RenderPipelines.GUI_TEXTURED, currentIcon, iconX, iconY, 16, 16)
        }
    }

    override fun updateWidgetNarration(builder: NarrationElementOutput) {
        defaultButtonNarrationText(builder)
    }

    override fun onPress(input: InputWithModifiers) {
        iconPressAction(this)
    }

    class Builder(private val onPress: (IconButton) -> Unit) {
        private var tooltip: Tooltip? = null
        private var x = 0
        private var y = 0
        private var width = 150
        private var height = 20
        private var icon: Identifier? = null

        fun position(x: Int, y: Int): Builder {
            this.x = x
            this.y = y
            return this
        }

        fun width(width: Int): Builder {
            this.width = width
            return this
        }

        fun size(width: Int, height: Int): Builder {
            this.width = width
            this.height = height
            return this
        }

        fun icon(icon: Identifier): Builder {
            this.icon = icon
            return this
        }

        fun dimensions(x: Int, y: Int, width: Int, height: Int): Builder {
            return position(x, y).size(width, height)
        }

        fun tooltip(tooltip: Tooltip?): Builder {
            this.tooltip = tooltip
            return this
        }

        fun build(): IconButton {
            val iconButton = IconButton(
                this.x,
                this.y,
                this.width,
                this.height,
                this.icon,
                this.onPress
            )
            iconButton.setTooltip(tooltip)
            return iconButton
        }
    }
}
