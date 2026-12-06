// The portable Windows launcher (CommanderBench.exe), compiled by scripts/package-windows.ps1 for .NET Framework 4.x.
//
// 1. Checks that the whole package was extracted to a writable folder.
// 2. On the first start (or after an update) unpacks data\res.zip into res\: Forge's data is about 22,000 small
//    files, which Windows Explorer extracts very slowly, so the download carries them as one archive.
// 3. Starts the bundled Java with launcher.args, writes everything Forge prints to launcher.log, and shows a message
//    when Forge reports a failed or stalled start ([startup] lines, patch 0052) or exits with an error.
// Before that it checks for a newer build (Updater.cs): only the parts that changed are downloaded.
//
// With --adventure it starts Forge Adventure (lib\adventure.jar, the same Forge with its Adventure mode, sharing res\ and
// the profile) with adventure.args instead, and logs to adventure.log, so both can run at once.
//
// Options: --smoke-test (no windows; exit with Forge's code once the home screen is up: used by the build),
// -J<option> (an extra JVM option, e.g. -J-XX:ActiveProcessorCount=32), --no-update (skip the update check),
// --update-source URL (where update.txt and the parts are; the build's test points it at a local folder).
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Threading;
using System.Windows.Forms;

internal static class CommanderBenchLauncher {
    private const string Title = "Commander Bench";
    private static bool smoke;
    private static bool adventure;
    private static StreamWriter log;
    private static readonly object LogLock = new object();
    private static readonly Queue<string> Tail = new Queue<string>();

    [STAThread]
    public static int Main(string[] args) {
        string root = AppDomain.CurrentDomain.BaseDirectory;
        var jvm = new StringBuilder();
        bool noUpdate = false, afterUpdate = false;
        string updateSource = null;
        for (int i = 0; i < args.Length; i++) {
            string a = args[i];
            if (a == "--smoke-test") {
                smoke = true;
            } else if (a == "--adventure") {
                adventure = true;
            } else if (a == "--no-update") {
                noUpdate = true;
            } else if (a == "--after-update") {
                afterUpdate = true;
            } else if (a == "--update-source" && i + 1 < args.Length) {
                updateSource = args[++i];
            } else if (a.StartsWith("-J")) {
                jvm.Append(Quote(a.Substring(2))).Append(' ');
            }
        }
        if (smoke) {
            jvm.Append("-Dforge.exitAfterStartup=true ");
        }
        Mutex running = null;
        bool alone = false;
        try {
            string java = Path.Combine(Path.Combine(Path.Combine(root, "runtime"), "bin"), "java.exe");
            if (!File.Exists(java) || !File.Exists(Path.Combine(root, "launcher.args"))) {
                return Fail("The package is incomplete: " + java + " was not found.\n\n"
                    + "Extract the whole ZIP to a folder first (right-click, Extract All), then start CommanderBench.exe from that folder.");
            }
            try {
                Directory.CreateDirectory(Path.Combine(root, "profile"));
                Directory.CreateDirectory(Path.Combine(root, "runs"));
                // after a self-update the new launcher keeps the old one's log lines
                log = new StreamWriter(Path.Combine(root, LogName), afterUpdate, new UTF8Encoding(false));
            } catch (Exception e) {
                return Fail("The folder " + root + " is not writable (" + e.Message + ").\n\n"
                    + "Extract Commander Bench to a folder you can write to, such as one in Documents, not Program Files.");
            }
            Log((adventure ? "Forge Adventure" : "Commander Bench") + " launcher, " + DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"));
            Log("Folder: " + root);
            Log("Windows: " + Environment.OSVersion + ", 64-bit: " + Environment.Is64BitOperatingSystem + ", logical processors: " + Environment.ProcessorCount);

            // Held while this copy runs Forge: a second start in the same folder must not replace files in use.
            running = new Mutex(false, Updater.MutexName(root));
            try {
                alone = running.WaitOne(0);
            } catch (AbandonedMutexException) {
                alone = true;
            }
            // Never in the build's plain smoke test, never while another copy runs here.
            if (!noUpdate && !afterUpdate && (!smoke || updateSource != null)
                    && !File.Exists(Path.Combine(Path.Combine(root, "data"), "no-update-check"))) {
                if (!alone) {
                    Log("[update] another Commander Bench is running in this folder: no update check");
                } else if (Updater.Run(root, updateSource ?? Updater.DefaultSource, smoke)) {
                    running.ReleaseMutex();
                    alone = false;
                    return Restart(root, args);
                }
            }
            string argsFile = adventure ? "adventure.args" : "launcher.args";
            if (!File.Exists(Path.Combine(root, argsFile))) {
                return Fail("Forge Adventure is not in this installation yet. Start Commander Bench once to update it, "
                    + "or install the latest CommanderBench-Setup.exe.");
            }
            string error = PrepareData(root, alone);
            if (error != null) {
                return Fail(error);
            }
            if (!smoke) {
                Shortcuts.EnsureAdventure(root);
            }
            return RunForge(root, java, jvm.ToString() + "@" + argsFile);
        } catch (Exception e) {
            return Fail("The launcher failed: " + e);
        } finally {
            if (running != null) {
                if (alone) {
                    running.ReleaseMutex();
                }
                running.Dispose();
            }
            if (log != null) {
                lock (LogLock) {
                    log.Dispose();
                    log = null;
                }
            }
        }
    }

    /** The launcher itself was replaced: start the new one with the same options and pass on its exit code. */
    private static int Restart(string root, string[] args) {
        var line = new StringBuilder("--after-update");
        foreach (string a in args) {
            line.Append(' ').Append(Quote(a));
        }
        Log("[update] starting the new launcher");
        lock (LogLock) {
            log.Dispose();
            log = null;
        }
        var start = new ProcessStartInfo(Path.Combine(root, "CommanderBench.exe"), line.ToString()) { UseShellExecute = false, WorkingDirectory = root };
        using (Process next = Process.Start(start)) {
            next.WaitForExit();
            return next.ExitCode;
        }
    }

    internal static void LogLine(string line) {
        Log(line);
    }

    private static string LogName {
        get { return adventure ? "adventure.log" : "launcher.log"; }
    }

    internal static bool Smoke {
        get { return smoke; }
    }

    private static string Quote(string s) {
        return s.IndexOf(' ') >= 0 ? "\"" + s + "\"" : s;
    }

    private static void Log(string line) {
        lock (LogLock) {
            if (log != null) {
                log.WriteLine(line);
                log.Flush();
            }
            Tail.Enqueue(line);
            while (Tail.Count > 25) {
                Tail.Dequeue();
            }
        }
        if (smoke) {
            Console.WriteLine(line);
        }
    }

    private static int Fail(string message) {
        Log("[launcher] " + message);
        if (!smoke) {
            MessageBox.Show(message, Title, MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        return 2;
    }

    // ---- first start: res\ from data\res.zip ----

    private static string PrepareData(string root, bool alone) {
        string archive = Path.Combine(Path.Combine(root, "data"), "res.zip");
        string idFile = Path.Combine(Path.Combine(root, "data"), "package-id.txt");
        string res = Path.Combine(root, "res");
        string marker = Path.Combine(res, ".package-id");
        if (!File.Exists(archive)) {
            return Directory.Exists(res) ? null : "Forge's data is missing: neither res\\ nor data\\res.zip was found. Extract the whole ZIP again.";
        }
        // The data part's id when the package has one (an update that leaves the data alone does not unpack it
        // again); otherwise the package's id.
        string id = Updater.LocalId(root, "data") ?? (File.Exists(idFile) ? File.ReadAllText(idFile).Trim() : "unknown");
        if (File.Exists(marker) && File.ReadAllText(marker).Trim() == id) {
            return null;
        }
        if (!alone) {
            // the copy that holds the folder may be unpacking it right now
            return "Commander Bench or Forge Adventure is already starting from this folder and is preparing Forge's data. "
                + "Wait until it has opened, then start this one again.";
        }
        Log("[launcher] unpacking data\\res.zip (package " + id + ")");
        var watch = Stopwatch.StartNew();
        string staging = res + ".new";
        string failure = null;
        Form form = null;
        ProgressBar bar = null;
        if (!smoke) {
            form = new Form {
                Text = Title, Width = 460, Height = 130, FormBorderStyle = FormBorderStyle.FixedDialog,
                StartPosition = FormStartPosition.CenterScreen, MaximizeBox = false, MinimizeBox = false, TopMost = true
            };
            form.Controls.Add(new Label { Text = "Preparing Forge's data (first start only)...", Left = 16, Top = 14, Width = 420 });
            bar = new ProgressBar { Left = 16, Top = 42, Width = 412, Height = 22, Maximum = 1000 };
            form.Controls.Add(bar);
        }
        var worker = new Thread(() => {
            try {
                if (Directory.Exists(staging)) {
                    Directory.Delete(staging, true);
                }
                using (ZipArchive zip = ZipFile.OpenRead(archive)) {
                    int done = 0, total = zip.Entries.Count;
                    string stagingFull = Path.GetFullPath(staging) + Path.DirectorySeparatorChar;
                    foreach (ZipArchiveEntry entry in zip.Entries) {
                        string target = Path.GetFullPath(Path.Combine(staging, entry.FullName));
                        if (!target.StartsWith(stagingFull, StringComparison.OrdinalIgnoreCase)) {
                            throw new IOException("Unexpected path in the archive: " + entry.FullName);
                        }
                        if (entry.FullName.EndsWith("/")) {
                            Directory.CreateDirectory(target);
                        } else {
                            Directory.CreateDirectory(Path.GetDirectoryName(target));
                            entry.ExtractToFile(target, true);
                        }
                        done++;
                        if (bar != null && (done % 200 == 0 || done == total)) {
                            int value = (int) (1000L * done / Math.Max(1, total));
                            form.BeginInvoke((Action) (() => bar.Value = value));
                        }
                    }
                }
                if (Directory.Exists(res)) {
                    Directory.Delete(res, true);
                }
                Directory.Move(staging, res);
                File.WriteAllText(marker, id);
            } catch (Exception e) {
                failure = e.Message;
            }
            if (form != null) {
                form.BeginInvoke((Action) form.Close);
            }
        });
        worker.IsBackground = true;
        if (form != null) {
            // the worker updates the window, so it starts once the window exists
            form.Shown += (sender, e) => worker.Start();
            Application.Run(form);
        } else {
            worker.Start();
        }
        worker.Join();
        if (failure != null) {
            return "Forge's data could not be unpacked into " + res + ":\n" + failure
                + "\n\nCheck that the folder is writable and the disk has about 500 MB free, then start again.";
        }
        Log(string.Format("[launcher] unpacked in {0:0.0} s", watch.Elapsed.TotalSeconds));
        return null;
    }

    // ---- Forge ----

    private static int RunForge(string root, string java, string arguments) {
        string profile = Path.Combine(root, "profile");
        var start = new ProcessStartInfo {
            FileName = java,
            WorkingDirectory = root,
            Arguments = arguments,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        // the profile stays in the folder (forge.profile.properties points there too)
        start.EnvironmentVariables["APPDATA"] = profile;
        start.EnvironmentVariables["LOCALAPPDATA"] = profile;
        Log("[launcher] " + java + " " + start.Arguments);
        bool stallShown = false;
        string failedLine = null;
        using (var process = new Process { StartInfo = start }) {
            DataReceivedEventHandler capture = (sender, e) => {
                if (e.Data == null) {
                    return;
                }
                Log(e.Data);
                if (e.Data.StartsWith("[startup] FAILED")) {
                    failedLine = e.Data;
                } else if (e.Data.StartsWith("[startup] STALLED") && !stallShown && !smoke) {
                    stallShown = true;
                    string text = e.Data.Substring("[startup] ".Length);
                    new Thread(() => MessageBox.Show(
                        "Forge has not finished starting. " + text + "\n\nIt may still be working. If nothing changes, close Forge and "
                        + "send " + LogName + " from " + root + " (it now holds a report of what Forge is waiting for).",
                        Title, MessageBoxButtons.OK, MessageBoxIcon.Warning)) { IsBackground = true }.Start();
                }
            };
            process.OutputDataReceived += capture;
            process.ErrorDataReceived += capture;
            process.Start();
            process.BeginOutputReadLine();
            process.BeginErrorReadLine();
            process.WaitForExit();
            int code = process.ExitCode;
            Log("[launcher] Forge exited with code " + code);
            if (code != 0 && !smoke && failedLine == null) {
                // a failed start has shown its own dialog; anything else is reported here, with the end of the log
                string tail;
                lock (LogLock) {
                    tail = string.Join("\n", Tail.ToArray());
                }
                MessageBox.Show("Forge stopped with exit code " + code + ". The end of " + LogName + ":\n\n" + tail,
                    Title, MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
            return code;
        }
    }
}
