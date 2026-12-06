// The update check of CommanderBench.exe (compiled with CommanderBenchLauncher.cs by scripts/package-windows.ps1).
//
// Each build publishes update.txt next to the installer, listing the build and the parts of the application:
//   build <build id>
//   part <name> <content id> <sha256 of the file> <bytes> <file> <kind> <target>
// The content id of a part changes only when its contents do (the build computes it from what is inside: the
// classes of a JAR, the files of the Java runtime, Forge's data), so a new build that leaves a part alone does not
// make anyone download it again. data\components.txt is the same list for what is installed.
// Kinds: file (replace <target>), dir (replace the folder <target> with the ZIP's contents), overlay (unzip over the
// application folder), launcher (CommanderBench.exe itself; the new one is started after the update).
//
// Nothing is changed until every part needed has downloaded and matched its checksum. Each part replaced is written
// to data\components.txt at once, so an update that stops half way is finished at the next start (the parts already
// downloaded are not fetched again). Without a connection, or when GitHub does not answer within a few seconds, the
// installed version starts as it is.
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Windows.Forms;

internal static class Updater {
    internal const string DefaultSource = "https://github.com/Doomslair/commander-bench/releases/latest/download/";
    private const string ListName = "update.txt";
    private const int CheckTimeoutMs = 6000;
    private const string Title = "Commander Bench";

    internal sealed class Part {
        public string Name, Id, Sha256, File, Kind, Target;
        public long Bytes;
    }

    internal sealed class Listing {
        public string Build;
        public readonly List<Part> Parts = new List<Part>();
    }

    private static void Log(string line) {
        CommanderBenchLauncher.LogLine(line);
    }

    internal static string MutexName(string root) {
        using (SHA1 sha = SHA1.Create()) {
            byte[] hash = sha.ComputeHash(Encoding.UTF8.GetBytes(Path.GetFullPath(root).TrimEnd('\\').ToLowerInvariant()));
            return "Local\\CommanderBench-" + BitConverter.ToString(hash).Replace("-", "");
        }
    }

    private static string LocalFile(string root) {
        return Path.Combine(Path.Combine(root, "data"), "components.txt");
    }

    /** The content id of an installed part, or null when the package has no list of parts. */
    internal static string LocalId(string root, string name) {
        Part p = Find(ReadLocal(root), name);
        return p == null ? null : p.Id;
    }

    private static Listing ReadLocal(string root) {
        string file = LocalFile(root);
        if (!File.Exists(file)) {
            return null;
        }
        try {
            return Parse(File.ReadAllText(file));
        } catch (Exception) {
            return null;
        }
    }

    private static void WriteLocal(string root, Listing listing) {
        var text = new StringBuilder();
        text.Append("build ").Append(listing.Build).Append('\n');
        foreach (Part p in listing.Parts) {
            text.Append("part ").Append(p.Name).Append(' ').Append(p.Id).Append(' ').Append(p.Sha256).Append(' ').Append(p.Bytes)
                .Append(' ').Append(p.File).Append(' ').Append(p.Kind).Append(' ').Append(p.Target).Append('\n');
        }
        string file = LocalFile(root);
        File.WriteAllText(file + ".new", text.ToString(), new UTF8Encoding(false));
        if (File.Exists(file)) {
            File.Replace(file + ".new", file, null);
        } else {
            File.Move(file + ".new", file);
        }
    }

    internal static Listing Parse(string text) {
        var listing = new Listing();
        foreach (string raw in text.Split('\n')) {
            string line = raw.Trim();
            if (line.Length == 0 || line.StartsWith("#")) {
                continue;
            }
            string[] f = line.Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries);
            if (f[0] == "build" && f.Length == 2) {
                listing.Build = f[1];
            } else if (f[0] == "part" && f.Length == 8) {
                listing.Parts.Add(new Part { Name = f[1], Id = f[2], Sha256 = f[3], Bytes = long.Parse(f[4]), File = f[5], Kind = f[6], Target = f[7] });
            } else {
                throw new FormatException("unexpected line in the list of parts: " + line);
            }
        }
        if (listing.Build == null) {
            throw new FormatException("the list of parts names no build");
        }
        return listing;
    }

    private static Part Find(Listing listing, string name) {
        if (listing != null) {
            foreach (Part p in listing.Parts) {
                if (p.Name == name) {
                    return p;
                }
            }
        }
        return null;
    }

    private static bool Safe(string relative) {
        return relative.Length > 0 && !Path.IsPathRooted(relative) && relative.IndexOf("..", StringComparison.Ordinal) < 0
            && relative.IndexOfAny(Path.GetInvalidPathChars()) < 0;
    }

    private static bool Applicable(Part p) {
        bool kind = p.Kind == "file" || p.Kind == "dir" || p.Kind == "overlay" || p.Kind == "launcher";
        return kind && Safe(p.Target) && Safe(p.File) && p.File.IndexOfAny(new[] { '/', '\\' }) < 0;
    }

    private static string Full(string root, string target) {
        return Path.Combine(root, target.Replace('/', '\\'));
    }

    private static bool Present(string root, Part p) {
        string path = Full(root, p.Target);
        return p.Kind == "overlay" || (p.Kind == "dir" ? Directory.Exists(path) : File.Exists(path));
    }

    private static string Mb(long bytes) {
        return string.Format("{0:0.0} MB", bytes / 1048576.0);
    }

    /**
     * Checks for a newer build and, if the person agrees (always in the build's test), downloads the parts that changed
     * and puts them in place. Returns true when the launcher itself was replaced and the new one must be started.
     */
    internal static bool Run(string root, string source, bool unattended) {
        TryDelete(Path.Combine(root, "CommanderBench.old.exe"));
        if (!source.EndsWith("/")) {
            source += "/";
        }
        Listing remote;
        try {
            ServicePointManager.SecurityProtocol |= (SecurityProtocolType) 3072; // TLS 1.2, which GitHub requires
            remote = Parse(Fetch(source + ListName));
        } catch (Exception e) {
            Log("[update] no update check (" + e.Message + ")");
            return false;
        }
        Listing local = ReadLocal(root);
        if (local != null && local.Build == remote.Build) {
            Log("[update] up to date (build " + local.Build + ")");
            return false;
        }
        var wanted = new List<Part>();
        long bytes = 0;
        foreach (Part p in remote.Parts) {
            if (!Applicable(p)) {
                Log("[update] build " + remote.Build + " has a part this launcher cannot apply (" + p.Name + ", " + p.Kind
                    + "): install it with CommanderBench-Setup.exe");
                return false;
            }
            Part mine = Find(local, p.Name);
            if (mine == null || mine.Id != p.Id || !Present(root, p)) {
                wanted.Add(p);
                bytes += p.Bytes;
            }
        }
        var names = new List<string>();
        foreach (Part p in wanted) {
            names.Add(p.Name);
        }
        Log("[update] build " + remote.Build + " is available (installed: " + (local == null ? "unknown" : local.Build)
            + "); parts that changed: " + (names.Count == 0 ? "none" : string.Join(", ", names.ToArray())) + ", " + Mb(bytes));
        if (!unattended) {
            DialogResult answer = MessageBox.Show("A newer version of Commander Bench is available.\n\n"
                + (bytes == 0 ? "Updating needs no download." : "Updating downloads " + Mb(bytes) + ": only the parts that changed.")
                + " Your decks, settings and results are kept.\n\nUpdate now?", Title, MessageBoxButtons.YesNo, MessageBoxIcon.Question);
            if (answer != DialogResult.Yes) {
                Log("[update] not now");
                return false;
            }
        }

        string staging = Path.Combine(Path.Combine(root, "data"), "update");
        string failure = WithProgress(unattended, "Downloading the update...", report => {
            Directory.CreateDirectory(staging);
            long done = 0;
            foreach (Part p in wanted) {
                string path = Path.Combine(staging, p.File);
                // a part already downloaded by an update that stopped half way is not fetched again
                if (!File.Exists(path) || Sha256(path) != p.Sha256) {
                    long before = done;
                    Download(source + p.File, path, n => report(bytes == 0 ? 1000 : (int) Math.Min(1000L, 1000L * (before + n) / bytes)));
                    if (Sha256(path) != p.Sha256) {
                        TryDelete(path);
                        throw new IOException("the download of " + p.File + " is damaged (its checksum does not match)");
                    }
                }
                done += p.Bytes;
            }
        });
        if (failure != null) {
            return Failed("the download did not complete: " + failure, unattended);
        }

        // Every part is here and checked: put them in place, the launcher last.
        Listing now = local ?? new Listing();
        if (now.Build == null) {
            now.Build = "unknown";
        }
        bool self = false;
        try {
            foreach (Part p in wanted) {
                if (p.Kind == "launcher") {
                    continue;
                }
                Apply(root, Path.Combine(staging, p.File), p);
                Record(root, now, p);
                Log("[update] updated " + p.Name);
            }
            foreach (Part p in wanted) {
                if (p.Kind == "launcher") {
                    string exe = Path.Combine(root, "CommanderBench.exe");
                    string old = Path.Combine(root, "CommanderBench.old.exe");
                    // A running program cannot be overwritten, but it can be renamed.
                    File.Move(exe, old);
                    File.Copy(Path.Combine(staging, p.File), exe);
                    Record(root, now, p);
                    Log("[update] updated the launcher");
                    self = true;
                }
            }
            // parts the new build no longer has are dropped from the list
            now.Parts.RemoveAll(p => Find(remote, p.Name) == null);
            now.Build = remote.Build;
            WriteLocal(root, now);
        } catch (Exception e) {
            return Failed("it could not be put in place (" + e.Message + ")", unattended);
        }
        try {
            Directory.Delete(staging, true);
        } catch (Exception) {
            // only disk space; the next update overwrites it
        }
        Log("[update] now at build " + remote.Build);
        return self;
    }

    private static bool Failed(string why, bool unattended) {
        Log("[update] the update failed: " + why);
        if (!unattended) {
            MessageBox.Show("The update could not be completed: " + why + "\n\nCommander Bench starts with the version you have and tries again next time.",
                Title, MessageBoxButtons.OK, MessageBoxIcon.Warning);
        }
        return false;
    }

    private static void Record(string root, Listing now, Part p) {
        now.Parts.RemoveAll(q => q.Name == p.Name);
        now.Parts.Add(p);
        WriteLocal(root, now);
    }

    private static void Apply(string root, string downloaded, Part p) {
        string target = Full(root, p.Target);
        if (p.Kind == "file") {
            string fresh = target + ".new";
            Directory.CreateDirectory(Path.GetDirectoryName(target));
            File.Copy(downloaded, fresh, true);
            if (File.Exists(target)) {
                File.Replace(fresh, target, null);
            } else {
                File.Move(fresh, target);
            }
        } else if (p.Kind == "dir") {
            string fresh = target + ".new", old = target + ".old";
            if (Directory.Exists(fresh)) {
                Directory.Delete(fresh, true);
            }
            Extract(downloaded, fresh);
            if (Directory.Exists(old)) {
                Directory.Delete(old, true);
            }
            if (Directory.Exists(target)) {
                Directory.Move(target, old);
            }
            Directory.Move(fresh, target);
            try {
                Directory.Delete(old, true);
            } catch (Exception) {
                // removed by the next update
            }
        } else if (p.Kind == "overlay") {
            Extract(downloaded, root);
        }
    }

    private static void Extract(string zipPath, string into) {
        string full = Path.GetFullPath(into).TrimEnd('\\') + "\\";
        using (ZipArchive zip = ZipFile.OpenRead(zipPath)) {
            foreach (ZipArchiveEntry entry in zip.Entries) {
                string target = Path.GetFullPath(Path.Combine(into, entry.FullName));
                if (!target.StartsWith(full, StringComparison.OrdinalIgnoreCase)) {
                    throw new IOException("unexpected path in " + Path.GetFileName(zipPath) + ": " + entry.FullName);
                }
                if (entry.FullName.EndsWith("/")) {
                    Directory.CreateDirectory(target);
                } else {
                    Directory.CreateDirectory(Path.GetDirectoryName(target));
                    entry.ExtractToFile(target, true);
                }
            }
        }
    }

    private static WebResponse Open(string url, int timeoutMs) {
        WebRequest request = WebRequest.Create(url);
        request.Timeout = timeoutMs;
        var http = request as HttpWebRequest;
        if (http != null) {
            http.UserAgent = "CommanderBench-launcher";
            http.ReadWriteTimeout = 60000;
        }
        return request.GetResponse();
    }

    private static string Fetch(string url) {
        using (WebResponse response = Open(url, CheckTimeoutMs))
        using (var reader = new StreamReader(response.GetResponseStream(), Encoding.UTF8)) {
            return reader.ReadToEnd();
        }
    }

    private static void Download(string url, string path, Action<long> progress) {
        string partial = path + ".part";
        using (WebResponse response = Open(url, 30000))
        using (Stream input = response.GetResponseStream())
        using (FileStream output = File.Create(partial)) {
            var buffer = new byte[1 << 16];
            long total = 0;
            int n;
            while ((n = input.Read(buffer, 0, buffer.Length)) > 0) {
                output.Write(buffer, 0, n);
                total += n;
                progress(total);
            }
        }
        TryDelete(path);
        File.Move(partial, path);
    }

    private static string Sha256(string path) {
        using (SHA256 sha = SHA256.Create())
        using (FileStream input = File.OpenRead(path)) {
            return BitConverter.ToString(sha.ComputeHash(input)).Replace("-", "").ToLowerInvariant();
        }
    }

    private static void TryDelete(string path) {
        try {
            if (File.Exists(path)) {
                File.Delete(path);
            }
        } catch (Exception) {
            // still in use: the next start removes it
        }
    }

    /** Runs the work with a progress window (none in the build's test); returns the error message, or null. */
    private static string WithProgress(bool unattended, string label, Action<Action<int>> work) {
        string failure = null;
        if (unattended) {
            try {
                work(v => { });
            } catch (Exception e) {
                failure = e.Message;
            }
            return failure;
        }
        var form = new Form {
            Text = Title, Width = 460, Height = 130, FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterScreen, MaximizeBox = false, MinimizeBox = false, TopMost = true
        };
        form.Controls.Add(new Label { Text = label, Left = 16, Top = 14, Width = 420 });
        var bar = new ProgressBar { Left = 16, Top = 42, Width = 412, Height = 22, Maximum = 1000 };
        form.Controls.Add(bar);
        int last = -1;
        var worker = new Thread(() => {
            try {
                work(v => {
                    if (v != last) {
                        last = v;
                        form.BeginInvoke((Action) (() => bar.Value = Math.Max(0, Math.Min(1000, v))));
                    }
                });
            } catch (Exception e) {
                failure = e.Message;
            }
            form.BeginInvoke((Action) form.Close);
        });
        worker.IsBackground = true;
        form.Shown += (sender, e) => worker.Start();
        Application.Run(form);
        worker.Join();
        return failure;
    }
}
