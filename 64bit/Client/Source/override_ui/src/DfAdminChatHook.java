// override_ui (2026-10-24; one client 2026-10-31): plugs the /admin window into the New UI's chat routing (DfUiChatRoute.admin).
// Installed by dkh in every client; the window opens only for staff accounts (DfAdminHook.staff, the server's access level).
public final class DfAdminChatHook
implements DfUiChatRoute.Hook {
    public boolean intercept(amh gui, String text, String view) {
        return DfAdminHook.intercept(gui, text, view);
    }
}
