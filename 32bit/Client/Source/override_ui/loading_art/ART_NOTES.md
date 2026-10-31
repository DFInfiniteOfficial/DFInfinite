# Darkfall Infinite — loading art

Eight finals generated with the built-in image generator. No game implementation or commits performed. Final deliverables are 1536 × 1024 PNGs (verified separately below). Common game references 05 and 06 were attached to every generation; scene-specific references were also attached as listed. The generator's managed staging files were copied here; all task-authored files are in this loading_art directory.

## Shared exact prompt prefix

Each scene used this prefix followed by its scene prompt and, when present, the revision suffix.

```text
Use case: stylized-concept. Create one finished landscape painting, exactly 1536x1024 pixels, opaque PNG.
Dark epic fantasy concept art for the loading screen of a hardcore open-world PvP MMO called Darkfall. Painterly,
cinematic, highly detailed matte painting, grim and gritty medieval world, realistic proportions, not cartoonish.
Night or dusk lighting: deep midnight blue and slate grey palette, cold moonlight, with small warm accents of
firelight and torches. Atmospheric fog and depth. Composition for a 3:2 landscape loading screen: the main subject
in the middle or right third, the upper-left area calm sky or shadow (a logo goes there), the bottom third darker
and simple (text and a progress bar go there). Absolutely no text, letters, logos, watermarks, signatures, UI or
borders.
Use the attached images from the game as the design reference. Match their armour and clothing designs, creature designs, architecture and materials closely; do not invent a different art style.
The first two reference images are the common anchors: game_art_05 for race proportions, functional riveted armour and stone construction; game_art_06 for rough masonry, timber, steep roofs and atmospheric settlement design. Interpret these game designs as a restrained, hand-painted cinematic matte painting with visible brushwork. Do not reproduce reference collage frames. Keep all significant subjects inside the central 84% of the width. Upper-left quarter quiet and low contrast; bottom third very dark and simple, naturally integrated foreground. No writing, glyphs, runes, emblems, decorative pseudo-lettering, typography, modern objects or borders. No actual interface overlay.
Scene: 
```

## loading_01_moonlit_keep.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png

Exact scene prompt:

```text
A solitary rugged stone keep on a rocky ridge in the center-right, one tiny amber-lit window and weathered steep slate roofs. Below lies a dark pine forest valley with layers of blue fog; distant snowy mountains fade into the night. Small crescent moon above center, calm dim sky upper left. Architecture grounded in reference06, humble fortress rather than ornate gothic palace. Bottom third almost-black soft forest silhouettes.
```

## loading_02_clan_siege.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png

Exact scene prompt:

```text
A clan army assaults a fortified city at night, viewed from a dark rise. The main battle occupies the central middle band: rough stone battlements, wooden siege ladders, archers, a burning timber tower, smoke and a few airborne arrows. Practical riveted armour and rough sandstone construction from reference05 with timber roofs from06. Sparse plain blue and crimson banners WITHOUT any devices or symbols. Upper left empty smoky navy sky; foreground lower third simple dark slope with only subdued indistinct silhouettes. No close-up clutter.
```

Exact revision suffix for selected final:

```text
 Composition priority: this is a DISTANT panoramic battle, not a close-up of soldiers. All soldiers are tiny distant figures above the horizontal line at 60% image height. The entire bottom 40% is an empty nearly black smoothly painted earthen hillside with no people, weapons, banners, flames or bright details. The fortified city and all siege towers fit inside x=400..1300, y=180..600 on the 1536x1024 canvas. Leftmost and rightmost 150 pixels contain only dark landscape. Upper-left is quiet navy fog. Simplify and use distinctly painted brushwork.
```

## loading_03_storm_sea_battle.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png; Research\Notes\docs\loading_art_refs\game_art_03.png

Exact scene prompt:

```text
Two wooden warships exchange sparse cannon flashes and fiery arrows on a stormy midnight sea, both contained in center/right middle band with sails inside safe margins. Match the additional game_art_03 reference's long curved hulls, pointed prows, rigging and single rectangular ochre sails, weathered wood; sails absolutely plain. Distant coast with small lighthouse on right. Muted lightning behind central ships. Dark low-detail rolling water fills bottom third. Upper left quiet storm clouds. No dragon in this scene, no collage.
```

## loading_04_frost_dragon_pass.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png; Research\Notes\docs\loading_art_refs\game_art_01.png; Research\Notes\docs\loading_art_refs\game_art_07.png

Exact scene prompt:

```text
A huge icy-blue frost dragon glides above a frozen mountain pass at night, its whole silhouette comfortably inside safe central margins. Match game_art_07 closely: FOUR clawed legs plus TWO leathery bat wings, swept-back horns, long neck, layered armoured scales and dark dorsal spines; no invented creature anatomy. Three tiny armoured travellers below ride shaggy brown horned goat mounts matching game_art_01 curved horns, cloven hooves and leather saddles. Dragon center-right in middle-upper band; quiet dim blue sky upper left; bottom third simple shadowed snow and rock, windswept mist. Small warm lantern accent.
```

Exact revision suffix for selected final:

```text
 Composition priority: VERY WIDE distant landscape establishing shot. Dragon relatively SMALL in frame, occupying only the central-right rectangle x=700..1250 and y=220..520 of the 1536x1024 canvas; both wingtips, all four feet and entire tail visible with ample surrounding empty sky. No wing or tail touches any image edge. Three riders are tiny silhouettes on the distant pass at y=600, NOT foreground portraits. NO buildings or village in this scene, just frozen wilderness mountains. Entire bottom 35% is simple very dark blue shadowed snow. Upper-left quarter empty dim misty sky. Painted matte-painting brushwork.
```

## loading_05_six_races_warparty.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png; Research\Notes\docs\loading_art_refs\game_art_02.png

Exact scene prompt:

```text
Exactly six distinct adventurers viewed from behind and slight rear three-quarter, standing across a central hill crest in the middle band and looking toward a distant burning city, with feet near two-thirds height, not at bottom edge. One human knight in practical riveted plate/leather, one short broad dwarf with beard and heavy hammer, one tall slender Mirdain elf archer, one slender blue-grey Alfar dark elf mage, one grey-furred wolf-headed bipedal Mahirim warrior with ears and muzzle, one hulking pale-grey-green tusked ork. Match reference05 race proportions closely and reference02 practical weathered leather belts and straight swords. No oversized ornamental fantasy armour. City fires tiny amber against vast blue dusk; upper left simple sky, bottom third dark unadorned hill.
```

## loading_06_battlefield_aftermath.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png; Research\Notes\docs\loading_art_refs\game_art_02.png

Exact scene prompt:

```text
A lone weary armoured warrior stands center-right on a misty battlefield at very cold blue dawn. Practical worn leather straps and riveted steel, straight broad sword, matching reference02 and05. A few fallen armoured enemies, broken weapons and plain leather loot sacks rest in the middle distance, non-graphic and no blood emphasis. Distant ruined rough-stone watchtower, tiny crows in central sky. Lower third simple dark wet grass and shadow, without prominent objects. Upper left calm fog. Small ember warmth far away. Quiet sombre painting rather than action.
```

## loading_07_dungeon_threshold.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png; Research\Notes\docs\loading_art_refs\game_art_04.png

Exact scene prompt:

```text
An ancient dungeon threshold inside enormous weathered stone ruins, monumental plain carved structural pillars and angular architectural silhouette subtly informed by the spiky tower in game_art_04. Broad worn stairs descend into deep darkness at center-right; two tiny red eyes barely visible in the deep doorway. One dim amber torch reveals damp rough stone while cold blue moonlight filters from above. Carving means simple bevels and structural grooves ONLY: absolutely NO runes, inscriptions, letters, signs or ornamental glyphs. Upper left blank shadowed wall, bottom third simple almost-black broad steps. No demon or character foreground.
```

## loading_08_forest_bindstone.png

References (design references, not edit targets): Research\Notes\docs\loading_art_refs\game_art_05.png; Research\Notes\docs\loading_art_refs\game_art_06.png

Exact scene prompt:

```text
A plain ancient standing bindstone emits a restrained cool blue light in a moonlit forest clearing at center-right, a hooded traveller kneeling beside it, small in scale. Match the rustic shrine and stone materials of reference06. The monolith is rough, UNMARKED stone with natural glowing mineral fractures only; absolutely no runes, symbols or inscriptions. Tangled tree roots and distant low ruined masonry, subtle fireflies and soft mist. Upper-left calm dark forest haze, bottom third very dark simple earth and shadow. Gentle tiny warm lantern near traveller. Solemn mystical mood, not neon.
```

## Visual review and limitations

All generated images were inspected individually. No visible text, logos, watermarks, decorative glyphs or borders found. Dark blue/slate palette and restrained warm light are consistent across the set. Architectural background elements may extend to the edges; principal focal subjects remain readable under moderate side cropping. Review the actual game overlay before conversion; no in-game overlay test was performed.

- 01: Moonlit keep and misty valley; strongest quiet logo/tip regions.
- 02: Distant clan siege; selected revision removes large foreground fighters, leaving dark ground. Plain banners.
- 03: Storm sea battle; reference03 hulls and ochre sails. One of the weaker overlay candidates: water highlights extend into the lower third. Check tip contrast.
- 04: Frost dragon and goat riders; selected revision restores complete dragon silhouette. Right wingtip remains near the right crop margin, so check aggressive crops. Creature anatomy and scale treatment follow reference07 rather than establishing a new canonical creature design.
- 05: Six races overlooking a burning city; six distinguishable silhouettes. Another weaker overlay candidate: feet and rocky terrain enter the lower third, and the ork's equipment is close to the left margin. Rear views limit verification of exact facial identity. Human is more leather-clad than the requested knight.
- 06: Battlefield aftermath; reference02 leather-clad warrior, fallen enemies and loot. The generator made the setting moonlit rather than dawn. No graphic wounds.
- 07: Dungeon threshold; angular silhouette informed by reference04. Result is an exterior approach with ascending stairs rather than the suggested descending interior; retained as a visually coherent threshold scene. Plain structural stonework, no runes.
- 08: Bindstone shrine; unmarked glowing mineral fractures, kneeling traveller. Generator includes a settlement behind the clearing; retained for close reference06 architectural continuity.

## Rejected versions

- _rejected/loading_02_clan_siege_v1.png: too many large fighters and bright details in the lower overlay region. Prompt was shared prefix plus original scene02, without revision suffix.
- _rejected/loading_04_frost_dragon_pass_v1.png: wings and tail clipped at image boundary; scene too crowded. Prompt was shared prefix plus original scene04, without revision suffix.
- _rejected/contact_sheet.png: review-only contact sheet of eight selected finals, numbered and named outside the artwork thumbnails. Do not include it in the runtime rotation.

## Implementation handoff

Only the eight top-level loading_*.png files are final runtime candidates. ART_NOTES.md records the complete reproducible prompt set and reference list. No conversion or game integration has been performed; Claude handles implementation.


## File verification

All eight decoded successfully as opaque PNGs at exactly 1536x1024. SHA256 hashes:

- loading_01_moonlit_keep.png | 1536x1024 | 2,292,137 bytes | SHA256 8e836882a0ddce9f341b53fd4d21a59dd5259806eae80bcb4e0dbf35c38dbbe9
- loading_02_clan_siege.png | 1536x1024 | 2,291,308 bytes | SHA256 b2ec5aec020830164657b3168263bbd7231752de34b7be9a5c1a7204a4b12a65
- loading_03_storm_sea_battle.png | 1536x1024 | 2,375,870 bytes | SHA256 12b3a7be3e473090bbf551a27bc0ad3d67beec9767a116d65c62671ff5ca9c41
- loading_04_frost_dragon_pass.png | 1536x1024 | 2,343,195 bytes | SHA256 074c18510a067c995b0275660b172169728195c9bf26e1e647f7618cebde580e
- loading_05_six_races_warparty.png | 1536x1024 | 2,408,512 bytes | SHA256 a23315ba8227094fb1dfc934d92d6fc912707a9a33d066ae1e72be04cf602b7f
- loading_06_battlefield_aftermath.png | 1536x1024 | 2,330,135 bytes | SHA256 a4cf0603f85609541761c5ee24e408d28ae3faa3b8410372191c9daf3a1dcdcc
- loading_07_dungeon_threshold.png | 1536x1024 | 2,356,213 bytes | SHA256 ae067d7a1e1cd0bdd0699f867828a5ac847a13b19b7a4f2f14b133bd1ff8fa17
- loading_08_forest_bindstone.png | 1536x1024 | 2,453,298 bytes | SHA256 4e4f280946674cc5b4abfc0ee6afe7556450d2cec16c292fab55c34becbf958a
