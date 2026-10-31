package dfhost.services;
import dfhost.terrain.*;
import java.io.*;
import java.util.*;
import java.lang.reflect.*;
public class GroundCacheTest {
 public static void main(String[] a)throws Exception {
  Tiles tiles=new Tiles(new File(NativeServices.DATA_ROOT)); List<Tiles.Level> sample=new ArrayList<Tiles.Level>();
  for(Tiles.Level l:tiles.levels)if(tiles.terrainFile(l)!=null){sample.add(l);if(sample.size()==48)break;}
  Method query=Ground.class.getDeclaredMethod("terrain",float.class,float.class);query.setAccessible(true);
  Field svc=Ground.class.getDeclaredField("terrainSvc");svc.setAccessible(true);
  if(a.length>0)svc.set(null,new TerrainHeight(new File(NativeServices.DATA_ROOT),true,24));
  for(int pass=0;pass<3;pass++){long start=System.nanoTime();for(Tiles.Level l:sample)query.invoke(null,l.centreX(),l.centreZ());TerrainHeight th=(TerrainHeight)svc.get(null);System.out.println("pass="+pass+" tilesLoaded="+th.tilesLoaded+" ms="+(System.nanoTime()-start)/1000000);if(a.length==0 && pass>0 && th.tilesLoaded!=48)throw new AssertionError("active terrain tiles reloaded");}
  System.out.println("GROUND CACHE TEST PASSED");
 }
}
