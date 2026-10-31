import re
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")
s = open(p, encoding="utf-8").read()

new_rules = '''    // Reusable Gaia prefab sets (the per-plant leaf-colour tint handles season/biome colour, so these match SHAPE).
    static readonly string[] SPRUCE_HERO = { "PW_Tree_Spruce_07_Hero", "PW_Tree_Pine_03_Hero", "PW_Tree_Pine_02_Hero", "PW_Tree_Pine_02 Long" };
    static readonly string[] PINE_TALL = { "PW_Tree_Pine_01_Long", "PW_Tree_Pine_01_Hero", "PW_Tree_Pine_03_Hero" };
    static readonly string[] SPRUCE = { "PW_Tree_Spruce_01", "PW_Tree_Spruce_04", "PW_Tree_Spruce_06", "PW_Tree_Spruce_02" };
    static readonly string[] SPRUCE_SMALL = { "PW_Tree_Spruce_01", "PW_Tree_Spruce_04", "PW_Tree_Small_01" };
    static readonly string[] SEQUOIA = { "PW_Tree_Sequoia_01", "PW_Tree_Sequoia_02" };
    static readonly string[] OAK_BIG = { "PW_Tree_Oak_01", "PW_Tree_Oak_02", "PW_Tree_Oak_03" };
    static readonly string[] OAK = { "PW_Tree_Oak_01", "PW_Tree_Oak_02", "PW_Tree_Maple_01", "PW_Tree_Maple_02" };
    static readonly string[] BIRCH = { "PW_Tree_Birch_01", "PW_Tree_Birch_02", "PW_Tree_Maple_01" };
    static readonly string[] MAPLE = { "PW_Tree_Maple_01", "PW_Tree_Maple_02" };
    static readonly string[] SMALLTREE = { "PW_Tree_Small_01", "PW_Tree_Small_02", "PW_Tree_Oak_Small_01", "PW_Tree_Maple_Small_01" };
    static readonly string[] DEAD = { "PW_Tree_Dead_01", "PW_Tree_Dead_03", "PW_Tree_Dead_04", "PW_Tree_Dead_05", "PW_Tree_Dead_06" };
    static readonly string[] DEAD_SMALL = { "PW_Tree_Dead_02_01", "PW_Tree_Dead_02_04", "PW_Tree_Dead_02_02" };
    static readonly string[] DEAD_MOSS = { "PW_Tree_Dead_02", "PW_Tree_Dead_02_03", "PW_Tree_Dead_02_05" };
    static readonly string[] STUMP = { "PW_Tree_Stump_01", "PW_Tree_Stump_03", "PW_Tree_Stump_05" };

    // Darkfall tree family (first keyword in the mesh name wins) -> Gaia prefabs. Specific families before generic.
    static readonly (string key, string[] prefabs)[] TreeRules = {
        // conifers (pines / spruce) and frozen conifers
        ("pines_large", SPRUCE_HERO), ("pines_common_tall", PINE_TALL), ("pines_tall", PINE_TALL),
        ("pines_winter", SPRUCE), ("pines_small", SPRUCE_SMALL), ("pines", SPRUCE),
        ("frozen2", SPRUCE_HERO), ("frozen", SPRUCE_SMALL), ("ice_tree", SPRUCE_HERO),
        // palms, jungle giants and other tall columnar trees (sequoia = bare trunk + top canopy)
        ("palm02", SEQUOIA), ("palm01", SMALLTREE),
        ("jungle_tall", SEQUOIA), ("jungle_canopy", SEQUOIA), ("jungle_trunk", SEQUOIA),
        ("jungle_forest", SEQUOIA), ("jungle_bush", SMALLTREE), ("jungle", SEQUOIA),
        ("leafes_great", SEQUOIA),
        // dead / bare / burned / swamp / dark-elf
        ("dead_forest", DEAD), ("dead_a", DEAD_SMALL), ("burned", DEAD_SMALL), ("burning", DEAD),
        ("cactus", DEAD_SMALL), ("watchers", DEAD), ("wasteland", DEAD),
        ("swamp", DEAD_MOSS), ("alfar", OAK_BIG), ("dead", DEAD),
        // broadleaf by family
        ("acer", MAPLE), ("almond", SMALLTREE), ("fruit", SMALLTREE),
        ("mirdains_forest_large", OAK_BIG), ("mirdains_forest", OAK), ("mirdains", BIRCH),
        ("birch", BIRCH), ("central_large", OAK_BIG), ("central", OAK),
        ("leafes_tall2", OAK_BIG), ("leafes_big2", OAK_BIG), ("leafes_big", OAK_BIG),
        ("leafes_long", OAK), ("leafes_short2", SMALLTREE), ("leafes", OAK),
        ("leaves_forest_fall", MAPLE), ("leaves_forest", OAK), ("leaves_normal", SMALLTREE),
        ("autumn", MAPLE), ("lantern", SMALLTREE), ("base", STUMP), ("stump", STUMP),
        // big Darkfall bushes rerouted here, then generic leafy, then catch-all
        ("lea_small_", SMALLTREE), ("lea", OAK), ("", OAK),
    };
    static readonly (string key, string[] prefabs)[] BushRules = {
        ("bush_grass", new[] { "PW_Plant_Fern_Realistic_01", "PW_Plant_Fern_Realistic_02", "PW_Plant_Fern_01" }),
        ("leaves_small", new[] { "PW_Plant_Fern_01", "PW_Plant_Fern_02", "PW_Plant_Bush_02" }),
        ("pines", new[] { "PW_Plant_Bush_03", "PW_Plant_Bush_04", "PW_Plants_Bushes_02" }),
        ("thorn", new[] { "PW_Plant_Bush_05", "PW_Plant_Bush_06" }),
        ("dead", new[] { "PW_Plant_Bush_05", "PW_Plant_Bush_06" }),
        ("fall", new[] { "PW_Plants_Berry_Bushes_03", "PW_Plants_Berry_Bushes_04", "PW_Plant_Bush_02" }),
        ("autumn", new[] { "PW_Plants_Berry_Bushes_03", "PW_Plants_Berry_Bushes_04" }),
        ("", new[] { "PW_Plant_Bush_01", "PW_Plant_Bush_02", "PW_Plant_Bush_03", "PW_Plant_Bush_04", "PW_Plants_Bushes_02" }),
    };
    // Rocks (no leaf tint; chosen so the stone's own colour / moss fits the biome, plus a colour tint below).
    static readonly string[] STONE_GREY = { "PW_Stone_02", "PW_Stone_03", "PW_Stone_04", "PW_Stone_05", "PW_Stone_06" };
    static readonly string[] STONE_CLEAN = { "PW_Stone_Granite_03", "PW_Stone_Granite_03_01", "PW_Stone_04", "PW_Stone_05" };
    static readonly string[] STONE_MOSS = { "PW_Stone_02_Moss", "PW_Stone_Granite_03_Moss", "PW_Stone_01_ Moss", "PW_Stone_Granite_03_02_Moss" };
    static readonly string[] STONE_DARK = { "PW_Stone_02", "PW_Stone_06", "PW_Stone_02_Moss" };
    static readonly (string key, string[] prefabs)[] RockRules = {
        ("snow", STONE_CLEAN), ("desert", STONE_CLEAN), ("wasteland", STONE_CLEAN),
        ("obsidian", STONE_DARK), ("magma", STONE_DARK), ("alfar", STONE_DARK),
        ("sharp", STONE_DARK), ("cliff", STONE_CLEAN), ("moss", STONE_MOSS),
        ("dark", STONE_GREY), ("grey", STONE_GREY), ("lined", STONE_GREY), ("", STONE_GREY),
    };
'''

start = s.index("    // Vegetation / rocks: Darkfall mesh name keyword")
end = s.index("    // Procedural decoration (no Darkfall counterpart)")
s = s[:start] + new_rules + "\n" + s[end:]
open(p, "w", encoding="utf-8").write(s)
print("rules replaced; file now", len(s), "chars")
