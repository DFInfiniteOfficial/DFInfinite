package dfhost.terrain;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * World layout from the loose data tree (data/dev/dfdata): the levels of xml-files/zones/zones.xml with their
 * bounding boxes (the terrain tiles are 1024 x 1024 m, named &lt;column letter(s)&gt;&lt;row&gt;, e.g. s18 =
 * X 2048..3072, Z -2048..-1024), the spawnpoints of xml-files/zones/dynamic_objects_spawnpoints.xml (world
 * position + description file, as the zone loader lob.a(dhi) hands them to SFAISpawnpoint) and the spawnpoint
 * description files xml-files/object/spawnpoint/*.xml (radius, navmesh type, parsed like auy.a(eal, Node)).
 *
 * The terrain mesh of a level is mesh/terrain_&lt;level name&gt;.ter, stored in coordinates relative to the
 * centre of the level bounding box (checked: every one of the 76 shipped navmeshes sits on the terrain placed
 * this way, median height difference -0.03 m, see TerrainHeight.main).
 */
public final class Tiles {
    public static final float TILE = 1024f;

    /** One level of zones.xml that has a bounding box (1204 of them, 1166 full 1024 m tiles). */
    public static final class Level {
        public final String name;          // "s18", "q08_dungeon1", ...
        public final String file;          // "s18.lvl"
        public final int id;
        public final float minX, maxX, minY, maxY, minZ, maxZ;
        Level(String name, String file, int id, float minX, float maxX, float minY, float maxY, float minZ, float maxZ) {
            this.name = name; this.file = file; this.id = id;
            this.minX = minX; this.maxX = maxX; this.minY = minY; this.maxY = maxY; this.minZ = minZ; this.maxZ = maxZ;
        }
        public float centreX() { return (minX + maxX) / 2f; }
        public float centreZ() { return (minZ + maxZ) / 2f; }
        public boolean contains(float x, float z) { return x >= minX && x < maxX && z >= minZ && z < maxZ; }
        public String toString() { return name + "[" + id + "] x " + minX + ".." + maxX + " z " + minZ + ".." + maxZ; }
    }

    /** A spawnpoint of dynamic_objects_spawnpoints.xml joined with its description file. */
    public static final class Spawnpoint {
        public final int levelId;
        public final float x, y, z;
        public final String descriptionFile;   // "s18_spawns_01.xml"
        public String name;                    // SpawnPointName from the description, "s18_spawns_01"
        public String navMeshName;             // SpawnPointNavMeshName, "nm_s18_spawns_01"
        public String navMeshType = "NORMAL";  // SpawnPointNavMeshType
        public float radius = 100f;
        public boolean descriptionFound;
        Spawnpoint(int levelId, float x, float y, float z, String descriptionFile) {
            this.levelId = levelId; this.x = x; this.y = y; this.z = z; this.descriptionFile = descriptionFile;
            String n = descriptionFile;
            if (n.toLowerCase(Locale.ROOT).endsWith(".xml")) n = n.substring(0, n.length() - 4);
            this.name = n;
            this.navMeshName = "nm_" + n;
        }
        public String toString() { return name + " (" + x + ", " + y + ", " + z + ") r=" + radius + " " + navMeshType + " level " + levelId; }
    }

    /** A bindstone of dynamic_objects_bindstones.xml (independent ground-level reference points). */
    public static final class Bindstone {
        public final int levelId;
        public final float x, y, z;
        public final String name;
        Bindstone(int levelId, float x, float y, float z, String name) { this.levelId = levelId; this.x = x; this.y = y; this.z = z; this.name = name; }
    }

    public final File root;
    public final List<Level> levels = new ArrayList<Level>();
    public final Map<Integer, Level> byId = new HashMap<Integer, Level>();
    public final Map<String, Level> byName = new HashMap<String, Level>();
    private final Map<Long, Level> grid = new HashMap<Long, Level>();   // 1024 m aligned tiles
    private final List<Level> odd = new ArrayList<Level>();              // everything else (dungeons, test levels)

    public Tiles(File root) throws IOException {
        this.root = root;
        String s = readText(new File(root, "xml-files/zones/zones.xml"));
        Matcher m = Pattern.compile("<Level Filename=\"([^\"]+)\" LevelID=\"(\\d+)\" MaxBBoxX=\"([^\"]+)\" MaxBBoxY=\"([^\"]+)\" MaxBBoxZ=\"([^\"]+)\" MinBBoxX=\"([^\"]+)\" MinBBoxY=\"([^\"]+)\" MinBBoxZ=\"([^\"]+)\"").matcher(s);
        while (m.find()) {
            int id = Integer.parseInt(m.group(2));
            if (byId.containsKey(id)) continue;
            String file = m.group(1);
            String name = file;
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
            if (name.toLowerCase(Locale.ROOT).endsWith(".lvl")) name = name.substring(0, name.length() - 4);
            Level l = new Level(name.toLowerCase(Locale.ROOT), file, id,
                    Float.parseFloat(m.group(6)), Float.parseFloat(m.group(3)),
                    Float.parseFloat(m.group(7)), Float.parseFloat(m.group(4)),
                    Float.parseFloat(m.group(8)), Float.parseFloat(m.group(5)));
            levels.add(l);
            byId.put(id, l);
            byName.put(l.name, l);
            // full tiles are 1024 m, aligned to the 1024 m grid (a few boxes are off by 0.001, e.g. s19 = 2048.001..3072.001)
            int ix = Math.round(l.minX / TILE), iz = Math.round(l.minZ / TILE);
            if (Math.abs(l.maxX - l.minX - TILE) < 0.01f && Math.abs(l.maxZ - l.minZ - TILE) < 0.01f
                    && Math.abs(l.minX - ix * TILE) < 0.01f && Math.abs(l.minZ - iz * TILE) < 0.01f) {
                grid.put(key(ix, iz), l);
            } else {
                odd.add(l);
            }
        }
    }

    private static long key(int ix, int iz) { return ((long) ix << 32) ^ (iz & 0xffffffffL); }

    /** The level whose bounding box holds (x, z): the 1024 m tile first, else any other level (dungeons). */
    public Level levelAt(float x, float z) {
        Level l = grid.get(key((int) Math.floor(x / TILE), (int) Math.floor(z / TILE)));
        if (l != null) return l;
        for (Level o : odd) if (o.contains(x, z)) return o;
        return null;
    }

    /** Terrain mesh file for a level, or null when the level has none (dungeons, empty tiles). */
    public File terrainFile(Level l) {
        File f = new File(root, "mesh/terrain_" + l.name + ".ter");
        return f.isFile() ? f : null;
    }

    public List<Spawnpoint> spawnpoints() throws IOException {
        String s = readText(new File(root, "xml-files/zones/dynamic_objects_spawnpoints.xml"));
        List<Spawnpoint> out = new ArrayList<Spawnpoint>();
        Matcher lv = Pattern.compile("<Level>\\s*<Guid>\\s*<SFInteger Value=\"(\\d+)\"/>\\s*</Guid>(.*?)</Level>", Pattern.DOTALL).matcher(s);
        Pattern sp = Pattern.compile("<SFVector3 X=\"([^\"]+)\" Y=\"([^\"]+)\" Z=\"([^\"]+)\"/>\\s*</Position>\\s*<DescriptionFilename>\\s*<SFString Value=\"([^\"]+)\"", Pattern.DOTALL);
        while (lv.find()) {
            int id = Integer.parseInt(lv.group(1));
            Matcher m = sp.matcher(lv.group(2));
            while (m.find()) {
                Spawnpoint p = new Spawnpoint(id, Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)), m.group(4));
                readDescription(p);
                out.add(p);
            }
        }
        return out;
    }

    /** auy.a(eal, Node): SpawnPointName, Radius, SFNavMesh/SpawnPointNavMeshName + Type (object/spawnpoint, then spawntile). */
    void readDescription(Spawnpoint p) {
        File f = new File(root, "xml-files/object/spawnpoint/" + p.descriptionFile);
        if (!f.isFile()) f = new File(root, "xml-files/object/spawnpoint/" + p.descriptionFile.toLowerCase(Locale.ROOT));
        if (!f.isFile()) f = new File(root, "xml-files/object/spawntile/" + p.descriptionFile);
        if (!f.isFile()) return;
        try {
            String s = readText(f);
            p.descriptionFound = true;
            Matcher m = Pattern.compile("<SpawnPointName>\\s*<SFString Value=\"([^\"]+)\"").matcher(s);
            if (m.find()) p.name = m.group(1);
            m = Pattern.compile("<Radius>\\s*<SFFloat Value=\"([^\"]+)\"").matcher(s);
            if (m.find()) p.radius = Float.parseFloat(m.group(1));
            m = Pattern.compile("<SpawnPointNavMeshName>\\s*<SFString Value=\"([^\"]+)\"").matcher(s);
            if (m.find()) p.navMeshName = m.group(1);
            m = Pattern.compile("<SpawnPointNavMeshType>\\s*<SFString Value=\"([^\"]+)\"").matcher(s);
            if (m.find()) p.navMeshType = m.group(1).trim().toUpperCase(Locale.ROOT);
        } catch (IOException e) {
            // keep defaults
        }
    }

    public List<Bindstone> bindstones() throws IOException {
        File f = new File(root, "xml-files/zones/dynamic_objects_bindstones.xml");
        List<Bindstone> out = new ArrayList<Bindstone>();
        if (!f.isFile()) return out;
        String s = readText(f);
        Matcher lv = Pattern.compile("<Level>\\s*<Guid>\\s*<SFInteger Value=\"(\\d+)\"/>\\s*</Guid>(.*?)</Level>", Pattern.DOTALL).matcher(s);
        Pattern bs = Pattern.compile("<SFLevelObjectBindstone>\\s*<Position>\\s*<SFVector3 X=\"([^\"]+)\" Y=\"([^\"]+)\" Z=\"([^\"]+)\"/>.*?<SFName>\\s*<SFString Value=\"([^\"]*)\"", Pattern.DOTALL);
        while (lv.find()) {
            int id = Integer.parseInt(lv.group(1));
            Matcher m = bs.matcher(lv.group(2));
            while (m.find()) out.add(new Bindstone(id, Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)), m.group(4)));
        }
        return out;
    }

    static String readText(File f) throws IOException {
        return new String(readBytes(f), "UTF-8");
    }

    static byte[] readBytes(File f) throws IOException {
        byte[] data = new byte[(int) f.length()];
        InputStream in = new FileInputStream(f);
        try {
            int off = 0;
            while (off < data.length) {
                int r = in.read(data, off, data.length - off);
                if (r < 0) throw new IOException("short read: " + f);
                off += r;
            }
        } finally { in.close(); }
        return data;
    }
}
