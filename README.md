# Model Dropper (Fabric, Minecraft Java 26.3)

## Build
1. Install JDK 25.
2. In this folder: `./gradlew build` (Windows: `gradlew.bat build`).
3. Copy `build/libs/modelmod-2.0.0.jar` into `.minecraft/mods`, together with Fabric API.
   Fabric Loader for 26.3 must be installed.

For testing without installing: `./gradlew runClient`.

## Use
Play in windowed mode. Press M, then drag an .obj or .glb onto the game window.
Keep its .mtl and .png textures in the same folder as the .obj.

| Key | Action |
|---|---|
| M | Model menu |
| G | Grab (follows your view) / drop |
| Arrows | Move horizontally |
| PageUp / PageDown | Move up / down |
| R / V / N | Yaw / pitch / roll (hold Shift to reverse) |
| = / - | Bigger / smaller |
| B | Freeze / unfreeze |

Keys can be changed under Options > Controls.

## Limits
- One model at a time; dropping another replaces it.
- Client-side: other players don't see it, and it isn't saved after you leave the world.
- No collision. OBJ and GLB only; convert FBX etc. with Blender.
- GLB: shown in its rest pose (no animation). Base color and its texture only. No Draco/meshopt compression.
- OBJ textures must be PNG; up to 200,000 triangles.
