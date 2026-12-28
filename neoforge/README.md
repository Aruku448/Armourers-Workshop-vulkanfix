# Minecraft 26.2 on NeoForge

Use JDK 25 and the repository's Gradle wrapper. The build targets NeoForge 26.2.0.84. Run these commands from the repository root.

```sh
./gradlew -p neoforge clean build
./gradlew -p neoforge runClient
```

Use this standalone build directly. Running the root version switcher on `versions/26.2` is unsupported.

The first command runs the regression checks and builds the full mod in `neoforge/build/libs/`. All Armourer's Workshop classes and assets come from the checkout. No previous mod JAR is needed.

The second command starts a development client in `neoforge/run/` with the Vulkan backend selected. On this NeoForge version, the FML early window can create an OpenGL context before Minecraft sets its Vulkan window hints. The launch task seeds `earlyWindowControl = false` in a new development directory. For an existing instance that reports `GLFW_NO_API`, close Minecraft and set that option in the instance's `config/fml.toml`. The mod leaves the player's graphics backend and configuration unchanged.

## GPU checks

```sh
./gradlew -p neoforge runClient -PskinSmokeTest
```

This opt-in run requires a Vulkan device with presentation support. It starts a separate client in `neoforge/build/smoke-run/`, renders test geometry offscreen and exits without opening a world. The fixture is a separate source set and is excluded from the mod JAR.

- The skin check compiles cube and triangle pipelines, draws solid, emissive and translucent materials, checks outline output and tests reuse of one vertex buffer at different poses.
- Dispatch four extra item slots before the final readback to exercise multiple instance buffers in one frame.
- Submit five solid poses in mesh order A A B A A followed by two translucent poses. Verify three solid draws, two sorted draws, state reuse and all seven positions before and after resource reload.
- Hidden parts must request all four meshes without uploading vertices or submitting draws. A resource reload must retire the previous buffer. The two readbacks in `skin-0.png` and `skin-1.png` must have identical pixels.
- The GUI check verifies that entity previews face the viewer, then reads back the picture-in-picture texture to check scaled clipping, clip restoration, text and premultiplied alpha.

The regular `build` task runs JVM checks without a display.

## In-world Vulkan check

```sh
./gradlew -p neoforge runClient -PwearTest
```

The test creates or reopens the flat creative world `AW-Wear-26.2` under `neoforge/wear-run/saves/`. This directory is reserved for the test and survives `clean`. Keep personal saves out of it. The fixture uses the integrated server, saves generated skins in the world database, equips them through the player wardrobe and checks synchronization on the client. The test classes are excluded from the mod JAR.

- Enable attachment debugging for 100 submissions each at a hand and a riding locator. Check the stored attachment pose, the six arrow draw callbacks, their matrices and nonempty geometry, and both queues after each drain.
- Compare the bare player, front and back views, then track a moving yellow block on the hat over a full animation cycle.
- Toggle first-person skins, switch the dominant arm, swing, and hold a map with both hands. Check the positions of the cyan right sleeve and magenta left sleeve.
- Bind an animated skin to a diamond sword through the skinning recipe. Track the orange gem relative to its blue blade in first person and check the left-handed view.
- Equip a 48-voxel generic item. Check both hand matrices, the third-person pose and the first animated frame with cold and warm bounds. Load a test resource pack while still holding the item. Verify direct and inherited poses, model overrides, disabled overrides and explicit skin transforms. Unload the pack before the bow check.
- Draw a skinned bow for the first time and read back every rendered frame from rest through release. Every frame must show only the expected stage and its animated child. All eight meshes must be ready before the first draw transition. Ticks 1, 13 and 18 must each upload just the newly visible pair. Releasing the bow must reuse the resting pair.
- See `captures/bow-*.png` for transitions and failures. In `captures/bow-frames.csv`, the four stage and four gem columns count matching pixels. The `requested`, `ready`, `upload_mask` and `uploaded_so_far` columns use bits 0–3 for stages and 4–7 for the corresponding gems. The last mask includes the warmup. `vertex_bytes` counts bow vertex data uploaded in this frame.
- Leave the world, reopen it, check the persisted skins, remove both wardrobe items and re-equip them.

The client exits after the checks. Inspect the PNG files in `neoforge/wear-run/captures/` and the success marker `neoforge/wear-run/wear-ok`. The test sets the renderer options in memory for this client only. For manual first-person checks set `enableFirstPersonSkinRenderer = 2` in the client config. The default `0` follows the server setting.

## Dedicated multiplayer check

Use Python 3 and three local `.armour` files. The community skins in this example are not distributed with the project. Point `skins` at your own skin library.

```sh
skins="/path/to/skin-library"
./gradlew -p neoforge prepareMultiplayer -PmultiplayerTest
python3 neoforge/src/multiplayerTest/run.py \
    "$skins/downloads/27292 - sishen.armour" "$skins/半灵.armour" "$skins/faz.armour"
```

Run on a Vulkan-capable desktop or add `--gamescope` after `run.py` on Linux to give each client a separate headless display. The driver reuses the repository's game test EULA file and starts a dedicated offline-mode server bound to `127.0.0.1` on a temporary port. Each run gets a new world and independent client directories under `neoforge/multiplayer-run/session-*/`. Only the server gets the source files.

- Supply wearables for distinct wardrobe slots and one generic item skin that can be applied to a stick. The pixel checks expect a dark held item against sandstone. Use skins with looping `parallel*` animations to exercise the motion checks.
- Both Vulkan clients check wardrobe contents and baked models for both players. The observer restarts with an empty cache while the wearer stays online. The server verifies the existing equipment without resending it. The players then swap roles, test left-handed rendering and remove all equipment.
- The test enables first-person and embedded skins in memory. It checks remote bone transforms and first-person item pixels. Inspect `captures/` and `console.log` in `AWWearer/`, `AWObserver/` and `returning/` for the original views and the reconnect.

## Community skin benchmark

With JDK 25 and a Vulkan GPU, point the client at a separate directory of local `.armour` files. The input may contain one subdirectory per workload, using simple alphanumeric names, underscores or hyphens. Each path is baked independently. The skins are not distributed with the mod.

```sh
./gradlew -p neoforge runClient -PskinBenchmark=/absolute/path/to/inputs -PbenchFrames=600
python3 neoforge/src/benchmark/summarize.py neoforge/benchmark-run/frames.csv
```

The dedicated test directory `neoforge/benchmark-run/` survives `clean`. It contains the flat single-player world `AW-Benchmark-26.2`, PNG readbacks and the CSV. Copy results before repeating a run. The summarizer pools samples from multiple CSV paths for identical workloads. To compare versions, alternate their launch order, summarize each launch separately and compare the run-level percentiles. Use the same world, files, warmup and frame counts for both versions.

Add `-PbenchTarget=1000000 -PbenchWarmup=500 -PbenchFrames=1500` for a longer run at one vertex budget plus the empty reference. Omit the target to run all four budgets. Warmup must include the screenshot at frame 10.

- The benchmark draws to a 1280 × 720 target after the world, using the production skin baker, default armature, rotating poses and native solid and translucent phases. It measures geometry rendering independently of entity AI, networking and bone animation evaluation.
- Each workload cycles through its files in lexical order until actual drawn mesh vertices reach 100k, 250k, 500k or 1M. Repeated instances share the baked mesh. To test distinct buffers, supply multiple separately named inputs. Compare the actual counts and the PNGs at the same pose.
- Each stage clears the AW mesh cache after calibration. The cold frames include vertex compilation and upload with skins already baked. The following warmup frames (90 by default) and screenshot readback are excluded from the measured distribution. The run fails on missing geometry, cache misses or repeated vertex uploads after warmup.
- `draws` counts logical mesh draws and `draw_calls` counts calls to `RenderPass.drawIndexed`. One instanced call can draw several poses. `batches` counts consecutive material runs and `materials` counts actual material preparations across dispatcher groups. The `*_binds` columns count calls at the render pass API. `mesh_binds` covers the mesh slot only. The driver may issue a different number of native commands.
- Upload counters measure AW mesh vertex data (`vertex_bytes`), sorted index data (`index_bytes`) and packed instance records (`instance_bytes`). They exclude textures, engine-owned sequential indices and driver traffic. For older captures the summarizer reads `uniform_bytes` as instance payload, assumes one call per mesh draw and leaves unavailable counters blank. A cache miss creates a mesh entry. A pending lookup can find an entry before it is ready.
- `cpu_ns` is elapsed time for the test render call. Its three consecutive stages cover target setup and model submission (`submit_ns`), dispatcher preparation including sorting (`prepare_ns`), and command encoding and cleanup (`execute_ns`). `thread_cpu_ns` measures CPU time consumed by the calling thread when available. GPU timestamps cover dispatcher preparation and execution. CPU and GPU times overlap.
- `frame_ns` starts at the client pre-render event (`frame_start_ns`, monotonic) and ends after the test draw in the post-render event. It includes world rendering. `interval_ns` ends at the next pre-render event and includes presentation and pacing. For older CSVs without start times, supply continuous, unfiltered rows so the summarizer can shift intervals back one frame. Skipped events cannot be recovered. The final legacy interval in each file is excluded from `interval_samples`.
- AMD Linux process memory uses DRM fdinfo every 100 ms. VRAM and GTT include the world and driver allocations. Other systems report unavailable counters as -1. Use the empty scene as a reference and check residency and eviction before comparing runs.

## First-person models

The built-in 26.2 generic item model sets `"fit_to_hand": true` on its two first-person display transforms. This keeps oversized skins in view. A pack that specifies a hand transform can omit the flag to use its own translation, rotation and scale unchanged. An inherited transform inherits the flag. The renderer resolves the active model before choosing whether to fit. Other display contexts and explicit skin poses keep their own transforms.

Model overrides accept the short property names `is_skin`, `is_crossbow`, `is_blocking` and `is_throwing` or their `armourers_workshop:` namespaced equivalents. An override with an unknown property is skipped as a unit.

## Source layout

`stageSources` copies shared sources and the upstream version selector under `neoforge/build/selected/`. `selectVersion` runs the in-place selector there. `prepareSources` combines the selected files with the corresponding paths under `versions/26.2/{common,forge}/src/main/`. Edit those sources or the shared files directly. The generated tree is disposable.

For small differences use the upstream `//#if MC >= 260200` preprocessor in the shared source or its `.tj26` template. If an API needs a separate implementation, end the earlier class's `@Available` range at `26.2)` and keep its replacement in the version directory.

Keep the version ranges of same-directory templates mutually exclusive. The upstream selector renames variants in place before Gradle merges the source roots. If a `.java` and a `.tj262` in that directory both match, the selector can leave a `.java.tmp` and silently keep the original Java file. Check the selected file under `neoforge/build/selected/` when changing ranges. At the later merge step, `prepareSources` rejects duplicate Java paths across source roots. Version-specific resources such as the hand model may override shared resources.

The 26.2 renderer submits skin parts to NeoForge's feature dispatcher. Workers build local-space geometry for visible and hidden parts, including alternate bow stages. Only a visible draw triggers a GPU upload. The render thread uploads it once per baked part, material and resolved paint scheme. Reload, cache expiry and renderer shutdown release cached buffers.

Each dispatch uploads a temporary vertex buffer of 140-byte instance records for pose, light, overlay, outline and texture frame. Devices without nonzero first-instance support select records by binding a byte range. The renderer releases the instance and sorted index buffers after execution. Consecutive batches with the same output target share a pass and reuse unchanged bindings within that pass. Only consecutive poses of the same mesh and material with contiguous records can share a draw. Strictly ordered groups and translucent faces with pose-specific sorted indices keep separate draws.
