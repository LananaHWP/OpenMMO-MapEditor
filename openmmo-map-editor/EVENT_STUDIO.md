# Event Studio sidecar bridge

The **Event Studio** tab imports and exports native Event Studio schema 1 JSON as a draft. It is a separate layer from cartridge NPCs, terrain, collisions and runtime map exports. Open **Event Studio → Import Event Bundle**, import the authoritative server map catalog, then open the matching map in the project tree. The binding banner must say **Bound** before changing coordinates or area bounds.

The tab reuses `MapCanvas` for GBA maps and `NdsSoftwareMapView` for DS maps, including locally available models and textures. NPC markers are schematic; the inspector displays the persistent sprite region/graphics ID and facing. Drag a marker or edit local coordinates, elevation and sprite fields, rotate or delete an unreferenced NPC, edit authored text, area rectangles/encounter JSON, trade requirement/grant JSON, stock and duration. The 24-hour preset is 86,400 seconds from first publication. Fixed UTC schedules are preserved unless explicitly changed to duration. Quests, rewards, objectives and graph references are preserved read-only; edit their structure in native Studio. An NPC that owns a story root or is referenced by a trade/objective cannot be deleted until its story is reassigned or references are removed there.

Exports preserve stable UUIDs, event revision, authored text, quests/rewards, encounter weights, offers and schedule. Renderer list indices are temporary lookups and never become identity. Known advanced schema-1 nodes are preserved read-only. Unknown schema versions, node kinds and fields (including publication metadata in portable content) fail explicitly. No publication command exists in the desktop bridge. Export the draft and import/review it in native Studio to publish.

In native Studio, use **Export maps for this event** after loading the complete server map catalog. This exports the event's exact authoritative references, with a maximum of 16 maps; an empty draft uses the selected map. Import that file through the editor's **Import Server Map Catalog** action. The catalog JSON is `{ "schemaVersion": 1, "maps": [...] }`, using the canonical map-reference DTO with all default fields written explicitly. Each reference includes an ID, region/bank/map, catalog revision, source key and authoritative origin, dimensions, runtime frame and verification flag. A full reference match is required. Each map's `catalogRevision` is its own source/frame/collision fingerprint; the catalog paging cycle's revision covers the whole catalog and must never replace those per-map values. The editor never derives an authoritative origin from the map image or ROM matrix. A supplied catalog is an offline binding assertion; the server revalidates it on native import/publication.

| Tested adapter | Editor source/address | Canonical/runtime coordinates | Evidence |
| --- | --- | --- | --- |
| Sinnoh outdoor (synthetic) | NDS name, header low byte → bank, high byte → map | Editor x/z → local x/y; authoritative (800,640) added for global runtime | Canonical `researcher-v1.json`, edited round trip; separate origin (320,640) arithmetic test |
| NDS interior (synthetic) | Same explicit address adapter | Local x/y remains local, elevation separate | Interior fixture and map binding test |
| Hoenn (synthetic) | Source directory, region 1, decomp group + 50 → bank | Local x/y | Bank 3 → 53 full catalog binding test |
| Hoenn Route 102 (generated server catalog) | `Route102`, region 1, group 0 → bank 50, map 17 | 50×20 local tiles | `server-map-catalog-v1.json` binding regression |
| Sinnoh Twinleaf (generated server catalog) | `MAP_HEADER_TWINLEAF_TOWN`, region 3, bank 155, map 1 | 32×32 local tiles; origin (96,864), local (20,21) → runtime (116,885) | Same native manifest regression |
| Sinnoh bedroom (generated server catalog) | `MAP_HEADER_TWINLEAF_TOWN_PLAYER_HOUSE_2F`, region 3, bank 159, map 1 | 32×32 source footprint; local (8,4) remains (8,4) | Same native manifest regression |

The generated manifest is a bounded metadata fixture exported from the server's generated map definitions. The Swing rendering proof still uses a synthetic grid. These checks do not establish live deployment or every regional map's compatibility. Catalog generation must supply the same `sourceKey` as the editor: GBA `sourceDirName`, NDS `map.name`. Missing, stale, wrong-source or wrong-footprint bindings block placement edits. Unverified frames permit draft preview but reject runtime coordinate conversion.

Input is UTF-8, at most 256 KiB, 16 nesting levels, 64 NPCs, 16 areas and 128 story nodes. Parsing rejects duplicate fields and bounds allocation. Edits validate a copy before replacing the draft; failed edits do not partially apply. The Gson tree retains exact long revisions, avoiding the legacy map JSON model's floating-point integer conversion. Canonical fixtures are copied byte-for-byte from `OpenMMO common/src/test/resources/eventstudio` and should be updated together with that schema.

From `openmmo-map-editor`, using Java 17:

```powershell
./gradlew.bat --no-daemon --max-workers=1 test assemble
```

`EventBundleRoundTripTest` writes edited native fixtures under ignored `build/event-studio-proof/*-editor.json`. `EventStudioPanelTest` creates a real Swing frame on the EDT with a synthetic NDS grid, uses the visible placement/rotate controls, verifies preserved quests and writes `build/event-studio-proof/nds-studio.png`. It also verifies the actual `EditorFrame` registers the menu and tab. No ROM artwork is committed or needed for this proof. Native-side decoding of the edited fixtures is a separate contract integration check; live deployment and migration integration remain separate.
