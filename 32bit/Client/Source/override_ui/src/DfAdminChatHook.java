// override_ui admin build only (2026-10-24): plugs the /admin window into the New UI's chat routing (DfUiChatRoute.admin).
// Installed by the admin override of dkh; the player patch drops both (DfAdmin* and dkh are in OVERRIDE_UI_DROP), so the
// player's amh / DfUiChatRoute never reference the admin window.
public final class DfAdminChatHook
implements DfUiChatRoute.Hook {
    public boolean intercept(amh gui, String text, String view) {
        return DfAdminHook.intercept(gui, text, view);
    }
}
