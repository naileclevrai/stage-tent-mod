# Changelog

## Unreleased

- Performance candidate 1.1.1-perf.3 applies the static 12-quad rendering and shared run lookup to pendrillons.

- Performance candidate `1.1.1-perf.2`: long curtain rows share a single render run. Closed curtains use 12 static quads including the rail, with immediate opening and tying. Curtain settings and interactions continue to use the existing blocks.

- Performance candidate `1.1.1-perf.1`:
  - Fridge contents use persistent GPU buffers with per-instance light and pose uniforms on supported pipelines.
    Shader packs and Shimmer keep the compatible buffered path; disable GPU rendering with `-Dstagetents.fridgeGpu=false`.
  - Buffered MeshKit rendering sends each vertex in one call, retaining the original packed attributes.
  - Fridge contents have three detail levels with hysteresis; the close geometry is unchanged.
  - Entire curtain runs are clipped before rebuilding or animating their vertices, including off-screen anchors.
    Distant grids transform only the rows they draw. Construction reuses scratch grids and hoists row/column calculations.
  - Beer/gas hoses and power leads reuse bounded, immutable geometry caches with dynamic lighting and atlas UVs.
  - Socket aiming searches loaded chunk block entities instead of scanning thousands of blocks every frame.
  - Mesh caches have byte budgets and resource/world reload cleanup. Optional aggregate diagnostics and offline regression checks added.
  - These changes have isolated CPU/GPU checks; full-modpack frame-time and multiplayer validation remains pending.

- NaileCola drinks fridge: a two-block purple cooler with a lit header sign, a glass door and wire shelves.
  Each fridge is stocked its own way (cans, glass and PET bottles, flavours, gaps), from a seed kept in its block
  entity, so neighbours differ and the layout survives reloads. Sneak-click with an empty hand to restock it.
  The drinks are baked once per layout and are not drawn from behind the door or past 48 blocks.
- Curtains, border curtains and leg curtains render much faster:
  - Each run builds its mesh once and keeps it. Wind is stored per vertex, so a frame only moves the cloth.
  - Light is read per block and refreshed every 10 ticks, instead of once per quad every frame.
  - Each quad sends only the face that looks at the camera, with no per-vertex allocation.
  - Far runs skip rows (past 24 and 56 blocks).
- Runs, culling boxes and collision shapes are cached, instead of rescanning the neighbours on every call.
- The curtain keeps its drop, opening and mode in its block entity. It goes from 311,040 block states to 256.
  Curtains in existing worlds keep their settings: they are migrated when their chunk loads.
- A curtain block added to a run takes the settings of its neighbour.
- Curtains, border curtains and leg curtains hung side by side at different heights now meet without a slit:
  the facing edges stay still in the wind and tuck under each other.

## 1.1.0

- Opus 4200 mobile stage, border curtains and leg curtains.
- Picnic table, water cannon, power distro, distro rack and cable ramps.
- Inventory icons redrawn.

## 0.4.0

- Rendering engine reworked for performance:
  - Quads are sorted into layers, so the outside of the canvas is skipped from inside a tent, and the inside and the small details are skipped from far away.
  - Each vertex goes out in a single bulk call.
  - Wind animation stops past 40 blocks, and light is refreshed a slice per frame.
  - Up to 27% fewer quads on big tents, and up to 6x less CPU time per frame seen from afar.
- Stretch membrane solver stops as soon as it converges.
- Window panes no longer hide each other (dedicated translucent render type without depth writes).
- New entrances: **open front** and **counter** (front wall at table height with a shelf).
- New **FOH control** preset for pagodas, gazebos and reception tents.
- Quarter poles no longer poke through the big top canvas.

## 0.3.x

- New tents: **stretch tent** (free poles, solved membrane), **folding gazebo** and **inflatable arch**.
- **Floors** (wood, carpet, dance floor) and **stages** with a pleated back drape.
- **Joined sides and gutters** for pagodas, reception tents and gazebos, with automatic detection.
- **Rigging bars**, which become Theatrical pipes when Theatrical is installed.
- **Event furniture**: round tables, standing tables, banquet chairs, bar counters and bleachers. Dyeable, and you can sit on the seats.
- Canvas moves with the weather.
- Tabbed settings screen.
- Option to hide the centre plate.
- Blocks can be placed on stages.

## 0.2.x

- **Pagoda** and **reception tent**.
- Windows, rolled-up walls and entrances.
- Free RGB colours, lining and festoon lights.
- Presets.
- Rigging wrench (copy and paste settings).
- Tied-back door curtains, bolt rope, quarter poles, sagging guy ropes.
- Thin wall collision that follows the canvas.
- `/stagetents clean` command.

## 0.1.0

- First big top: tensioned canvas mesh, scalloped valance, guy ropes, flags and a live preview settings screen.
