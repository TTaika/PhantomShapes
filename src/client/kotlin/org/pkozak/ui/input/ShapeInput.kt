package org.pkozak.ui.input

import net.minecraft.client.gui.layouts.LayoutElement
import java.util.function.Consumer


/**
 * Interface for all shape inputs used in the ShapeInputGenerator, used for validation and getting the value.
 *
 * The accessors are deliberately named `inputValue` rather than `value`: [ShapePropertyInput] now extends
 * vanilla's `EditBox`, which already exposes a `getValue`/`setValue` pair, and reusing those names here
 * would collide with it.
 *
 * @see ShapeInputGenerator
 */
interface ShapeInput : LayoutElement {
    fun checkForError(): String?
    fun getLabel(): Label?
    fun getInputValue(): String
    fun setInputValue(value: String)
    fun setResponder(listener: Consumer<String>)
}

data class Label(val text: String, val x: Int, val y: Int)
