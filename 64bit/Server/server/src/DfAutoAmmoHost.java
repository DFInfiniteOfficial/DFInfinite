/*
 * [auto ammo 2026-10-23, notes/auto_ammo.md] Implemented by the patched jua (SFInventoryPlayerServer) only:
 * Source/tools/classpatch/PatchJuaAutoAmmo.java adds this interface and a bridge to jua's private sheathe method
 * a(buk, boolean, boolean, boolean), so DfAutoAmmo can run the original sheathe when it does not keep the bow drawn.
 */
public interface DfAutoAmmoHost {
    /** = jua.a(buk, boolean, boolean, boolean) (the original private sheatheInventoryItem). */
    boolean dfAutoAmmoSheathe(buk weapon, boolean a, boolean b, boolean c);
}
