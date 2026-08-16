<a href="https://modrinth.com/mod/phantomshapes"><img src="https://raw.githubusercontent.com/Suiranoil/badges/main/assets/minecraft/platform/modrinth/mini/badge.svg" alt="Modrinth" height="32"></a>
![Example use of the arch shape](https://cdn.modrinth.com/data/TLvlCunx/images/02e31b8b5dc5b52f8fe67b268de6b24dbe03d8a1.webp)

# Phantom Shapes Mod

> **This is a fork.** Upstream [PhantomShapes](https://github.com/UltimateDoge5/PhantomShapes) by
> [UltimateDoge5](https://github.com/UltimateDoge5) targets Minecraft 1.21.2-1.21.4 and is not
> currently maintained. This fork ports it to **Minecraft 26.2** and optimises it for very large
> shapes. Licensed GPL-3.0, same as the original. See [Changes in this fork](#changes-in-this-fork).


The **Phantom Shapes Mod** for Minecraft introduces a tool for previewing 3D shapes.
With this mod, building 3D shapes becomes an ease, thanks to the inclusion of diverse shapes like cubes, spheres,
cylinders, and toruses.

Get the newest version on [Modrinth](https://modrinth.com/mod/phantomshapes).  
If you have any problems or have an idea for a new feature, please make
an [issue](https://github.com/UltimateDoge5/PhantomShapes/issues).

## Features

### Shape Variety

- Cubes
- Spheres
- Cylinders
- Arches
- Polygons
- Toruses
- Circles
- Squares
- Rectangles

Circles, squares and rectangles are flat outlines, drawn on a single layer. Rotate them to stand them up as walls or
windows.

#### Rotating Shapes

Shapes can be rotated in any direction, allowing players to create unique structures with ease.
For example, you can rotate a cylinder by 90 degrees in the X axis to create a tunnel.

### Intuitive Interface

- A user-friendly interface allows players to easily navigate through the different shape options.
- Convenient controls make shaping and resizing structures a breeze, giving players complete control over their shapes.
- Scrollable inputs allow for precise property adjustments. Hold shift or control to change the value by 10 or 100
  respectively.
- Options to change the color and transparency of the shapes or even the size of the blocks themselves.

### Compatibility

If you find any incompatibilities, please let me know by making
an [issue](https://github.com/UltimateDoge5/PhantomShapes/issues).

| Mod      | Compatibility |
|----------|---------------|
| Optifine | ❓Unknown      |
| Sodium   | ✅Compatible   |

## How to use

Upon loading into the game simply press `K` and the shape manager menu will show up.
You can change the key binds in the controls menu.
From that point, you should be able to use the interface to do anything.

Mod settings can be accessed using either the Settings button in the shapes menu
or [Mod Menu](https://modrinth.com/mod/modmenu)

## Required libraries

- [Fabric API](https://modrinth.com/mod/fabric-api)
- [Fabric language Kotlin](https://modrinth.com/mod/fabric-language-kotlin)
- [YetAnotherConfigLib](https://modrinth.com/mod/yacl)

### Special thanks

Special thanks to [kayaks00n](https://www.tumblr.com/kayaks00n) for making the icons
## Changes in this fork

Ported from Minecraft 1.21.4 to 26.2, and reworked so very large shapes stay usable.

### Porting to 26.2

26.2 is a large break for anything that draws in the world:

- **Mappings.** 26.1 was the first unobfuscated Minecraft release and Fabric discontinued Yarn, so
  every `net.minecraft` name moved to Mojang's own naming. Loom no longer takes a mappings
  dependency and mod jars are no longer remapped.
- **World rendering.** `VertexBuffer`, `GlUsage`, `Tessellator` and `RenderSystem.setShader` are
  gone. Geometry now goes through `LevelRenderEvents` and the submit/collect pass, with blend and
  depth state owned by the render type's pipeline. The old raw `GL11.GL_LEQUAL` call had to go as
  well, since 26.2 can run on a Vulkan backend.
- **GUI.** Screens moved to an extract-render-state model: `render` became `extractRenderState`,
  `renderWidget` became `extractWidgetRenderState`, and `DrawContext` became `GuiGraphicsExtractor`.
- **Fabric API.** `WorldRenderEvents` and `KeyBindingHelper` were removed, replaced by
  `LevelRenderEvents` and `KeyMappingHelper`. Key mappings now need a registered category.
- Toolchain: Loom 1.17, Gradle 9.5.1, Java 25, Kotlin 2.4.10.

### Large shape performance

A radius-128 sphere is about 172,000 blocks. Previously every frame re-sorted that entire list by
camera distance and re-emitted 4.1 million vertices.

- **Precomputed region mesh.** Blocks are stored as flat shape-relative floats, each with a mask of
  which faces are not touching another phantom block, bucketed into 16-cubed regions. Interior faces
  are skipped (about 40% fewer faces) and whole regions are frustum-culled and depth-sorted.
- **Persistent GPU buffers.** Region geometry is uploaded to VRAM once and redrawn, so a frame costs
  a frustum test plus one draw call per visible region. Can be turned off in the settings, and falls
  back automatically if it ever fails.
- **Incremental world edits.** Placing a block used to regenerate the whole shape. Shapes are now
  tested against their real geometry, and only the affected regions are rebuilt and re-uploaded.
- **Z-fighting.** Phantom blocks sitting against terrain shared a face plane with it and flickered;
  geometry is inset very slightly to break the tie.
