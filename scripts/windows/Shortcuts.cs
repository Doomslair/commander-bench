// The "Forge Adventure" Start menu shortcut for installations that got Forge Adventure through an update: the installer
// (CommanderBench.iss) makes it for new installations, and an installation updated from an older build gets it here,
// once. Only installed copies (with the installer's unins000.exe) get one, never a portable folder.
using System;
using System.IO;
using System.Reflection;

internal static class Shortcuts {
    internal const string AdventureName = "Forge Adventure";

    internal static void EnsureAdventure(string root) {
        string marker = Path.Combine(Path.Combine(root, "data"), "adventure-shortcut");
        try {
            if (File.Exists(marker) || !File.Exists(Path.Combine(root, "unins000.exe"))) {
                return;
            }
            string link = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), AdventureName + ".lnk");
            if (!File.Exists(link)) {
                Create(link, Path.Combine(root, "CommanderBench.exe"), "--adventure", root, Path.Combine(root, "adventure.ico"));
                CommanderBenchLauncher.LogLine("[launcher] added the Start menu shortcut " + link);
            }
            // a shortcut the person deleted afterwards is not made again
            File.WriteAllText(marker, "1");
        } catch (Exception e) {
            CommanderBenchLauncher.LogLine("[launcher] no Start menu shortcut for Forge Adventure: " + e.Message);
        }
    }

    // through the Windows Script Host's COM object, which every Windows has
    private static void Create(string link, string target, string arguments, string folder, string icon) {
        Type shellType = Type.GetTypeFromProgID("WScript.Shell");
        object shell = Activator.CreateInstance(shellType);
        object shortcut = shellType.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { link });
        Type t = shortcut.GetType();
        t.InvokeMember("TargetPath", BindingFlags.SetProperty, null, shortcut, new object[] { target });
        t.InvokeMember("Arguments", BindingFlags.SetProperty, null, shortcut, new object[] { arguments });
        t.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, shortcut, new object[] { folder });
        if (File.Exists(icon)) {
            t.InvokeMember("IconLocation", BindingFlags.SetProperty, null, shortcut, new object[] { icon });
        }
        t.InvokeMember("Description", BindingFlags.SetProperty, null, shortcut, new object[] { AdventureName });
        t.InvokeMember("Save", BindingFlags.InvokeMethod, null, shortcut, null);
    }
}
