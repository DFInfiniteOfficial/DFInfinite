// override_ui (2026-10-24): the New UI's chat-command routing, split out of the admin override of amh so it ships to players.
// amh.d(text, ...) (the chat input -> the client's command manager) asks route() first:
//   /crosshair [code]   opens the crosshair window / uses a share code (DfCrosshair, notes/crosshair.md)
//   /resetui            every window back to the default layout (DfUiLayout, ui_overhaul 6d)
//   our server commands (/give, /attributes, /gmhelp, /partykick, /partyleader, /spawninfo, /unstuck, /arena, /ready ...)
//                       become the hidden chat line "say '!name args'" (DfUiSlash.bang; the server re-checks every access level)
// The ADMIN window (/admin) is not part of this class: the admin build plugs it in through the admin hook (set by the admin
// override of dkh, which the player patch leaves out together with DfAdmin*), so the player patch carries amh + this class
// without any admin code (Source/tools/build_player_package.py check_ui_override_clean). Without the hook /admin is the stock
// "unknown command".
public final class DfUiChatRoute {
    private DfUiChatRoute() {
    }

    /** the admin window's chat hook; set only in the admin build (dkh), null in the player patch */
    public interface Hook {
        boolean intercept(amh gui, String text, String view);
    }

    public static volatile Hook admin;

    /**
     * text = the chat input without the leading slash. Returns null when the line was handled here (nothing goes to the
     * command manager), else the line to send on (unchanged, or rewritten to a hidden "say '!...'" line).
     */
    public static String route(amh gui, String text, String view) {
        Hook h = admin;
        if (h != null) {
            try {
                if (h.intercept(gui, text, view)) return null;   // ADMIN MENU: "/admin" toggles the window
            } catch (Throwable t) {
                dkh.c(4, "DfUiChatRoute", "admin hook: " + t);
            }
        }
        if (DfCrosshair.isCommand(text) && gui.cM() != null && DfCrosshair.command(gui.cM(), text)) {
            return null;   // crosshair: "/crosshair" opens the crosshair window, "/crosshair <code>" uses a share code (notes/crosshair.md)
        }
        if (DfUiVoice.isCommand(text) && gui.cM() != null && DfUiVoice.command(gui.cM(), text)) {
            return null;   // voice_chat.md: "/voice" opens the voice chat settings, "/voice on|off"
        }
        if (DfUiSkillExt.isCommand(text) && gui.cM() != null) {
            DfUiSkillExtWindow.toggle(gui.cM());
            return null;   // skill_extensions.md: "/ext" opens the Skill Extensions window
        }
        if (DfUiLayout.isResetCommand(text) && gui.cM() != null && DfUiLayout.intercept(gui.cM(), text)) {
            return null;   // ui_overhaul 6d: "/resetui" puts every window back to the default layout (client only)
        }
        String hidden = DfUiSlash.bang(text, hip.acL == null ? 0 : hip.acL.ordinal());
        if (hidden != null) {
            return "say '" + ivk.b(hidden, '\'') + "'";   // chat commands: our / commands go to the server as a hidden ! chat line (notes/chat_commands.md)
        }
        return text;
    }
}
