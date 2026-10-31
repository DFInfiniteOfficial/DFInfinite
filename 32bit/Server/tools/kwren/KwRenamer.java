import org.jetbrains.java.decompiler.main.extern.IIdentifierRenamer;
import java.util.*;
public class KwRenamer implements IIdentifierRenamer {
  static final Set<String> KW = new HashSet<String>(Arrays.asList(("abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null").split(" ")));
  static boolean kw(String s){ return KW.contains(s); }
  public boolean toBeRenamed(Type type, String className, String element, String descriptor) {
    String e = element; if (type == Type.ELEMENT_CLASS) e = className;
    if (type == Type.ELEMENT_CLASS) { int i = e.lastIndexOf('/'); if (i>=0) e = e.substring(i+1); int d=e.indexOf('$'); if(d>=0) e=e.substring(0,d); }
    return kw(e);
  }
  public String getNextClassName(String fullName, String shortName) { return fullName + "_"; }
  public String getNextFieldName(String className, String field, String descriptor) { return field + "_"; }
  public String getNextMethodName(String className, String method, String descriptor) { return method + "_"; }
}
