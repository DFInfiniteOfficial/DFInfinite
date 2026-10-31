// Keeps the "HDRP Wizard" from popping up at editor start (it opened a visible window even in -batchmode runs that
// tick the editor loop). Same as unticking "Show on start" (UserSettings/HDRPUserSettings.asset m_WizardPopupAtStart).
using System;
using System.Linq;
using System.Reflection;
using UnityEditor;

[InitializeOnLoad]
static class DFHdrpNoWizard
{
    static DFHdrpNoWizard()
    {
        var t = AppDomain.CurrentDomain.GetAssemblies().Select(a => a.GetType("UnityEditor.Rendering.HighDefinition.HDUserSettings")).FirstOrDefault(x => x != null);
        var p = t?.GetProperty("wizardIsStartPopup", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic);
        if (p != null && (bool)p.GetValue(null)) p.SetValue(null, false);
    }
}
