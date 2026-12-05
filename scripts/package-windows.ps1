# Run in Windows PowerShell 5.1 after scripts/setup.sh using a Windows x64 JDK 21.
[CmdletBinding()]
param([string]$OutputDirectory = 'dist')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$forge = Join-Path $root 'vendor/forge'
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME must point to a Windows JDK 21.' }
$javaHome = $env:JAVA_HOME
$forgeJars = @(Get-ChildItem "$forge/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar" -File)
$benchJars = @(Get-ChildItem "$root/engine/target/commander-bench-engine-*.jar" -File | Where-Object { $_.Name -notmatch '-(sources|javadoc|tests)\.jar$' })
if ($forgeJars.Count -ne 1 -or $benchJars.Count -ne 1) { throw 'Expected one built Forge fat JAR and one Bench JAR. Run scripts/setup.sh first.' }
$forgeCommit = (& git -C $forge rev-parse HEAD)
if ($LASTEXITCODE -ne 0) { throw 'Cannot read Forge commit.' }
$benchCommit = (& git -C $root rev-parse HEAD)
if ($LASTEXITCODE -ne 0) { throw 'Cannot read Commander Bench commit.' }
# Do not distribute binaries labelled with a commit that omits local source edits.
& git -C $root diff --quiet HEAD -- engine patches scripts
if ($LASTEXITCODE -ne 0) { throw 'Commit source and patch changes before packaging.' }
if (-not [IO.Path]::IsPathRooted($OutputDirectory)) { $OutputDirectory = Join-Path $root $OutputDirectory }
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$app = Join-Path $OutputDirectory 'CommanderBench'
if (Test-Path $app) { throw "Output already exists: $app. Choose a fresh output directory." }
New-Item -ItemType Directory -Path $app | Out-Null
New-Item -ItemType Directory -Path "$app/lib","$app/licenses","$app/profile","$app/runs" | Out-Null
Copy-Item $forgeJars[0].FullName "$app/lib/forge.jar"
Copy-Item $benchJars[0].FullName "$app/lib/bench.jar"
# Forge expects res/ under its working directory.
# Match Forge's own distribution format: one archive instead of thousands of loose card scripts.
$resSource = Join-Path $forge 'forge-gui/res'
New-Item -ItemType Directory -Path "$app/res","$app/res/cardsfolder" | Out-Null
Get-ChildItem -LiteralPath $resSource -Force | Where-Object { $_.Name -ne 'cardsfolder' } | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination "$app/res" -Recurse -Force
}
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$cardSource = Join-Path $resSource 'cardsfolder'
$cardZip = Join-Path $app 'res/cardsfolder/cardsfolder.zip'
$cardFiles = @(Get-ChildItem -LiteralPath $cardSource -Recurse -File -Filter '*.txt')
if ($cardFiles.Count -eq 0) { throw 'No card scripts found.' }
$archive = [IO.Compression.ZipFile]::Open($cardZip, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($card in $cardFiles) {
        $relative = $card.FullName.Substring($cardSource.Length + 1).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $card.FullName, $relative, [IO.Compression.CompressionLevel]::Fastest) | Out-Null
    }
} finally { $archive.Dispose() }
$archive = [IO.Compression.ZipFile]::OpenRead($cardZip)
try {
    if ($archive.Entries.Count -ne $cardFiles.Count) { throw 'Card archive entry count mismatch.' }
} finally { $archive.Dispose() }
Write-Host "Packaged $($cardFiles.Count) card scripts in cardsfolder.zip."
Copy-Item "$root/decks" "$app/decks" -Recurse
Copy-Item "$root/LICENSE" "$app/licenses/CommanderBench-GPL.txt"
$forgeLicense = Get-ChildItem $forge -File | Where-Object { $_.Name -match '^(LICENSE|COPYING)(\..*)?$' } | Select-Object -First 1
if (-not $forgeLicense) { throw 'Forge license not found.' }
Copy-Item $forgeLicense.FullName "$app/licenses/Forge-GPL.txt"
Copy-Item $forgeLicense.FullName "$app/LICENSE.txt"
Copy-Item "$root/docs/GUIDE.md" "$app/GUIDE.md"
# Include all Java modules for the first portable prototype. Optimize size later.
& "$javaHome/bin/jlink.exe" --module-path "$javaHome/jmods" --add-modules ALL-MODULE-PATH --output "$app/runtime" --no-header-files --no-man-pages
if ($LASTEXITCODE -ne 0 -or -not (Test-Path "$app/runtime/bin/java.exe")) { throw 'Runtime creation failed.' }
# Use the same module-access options as the existing desktop launcher.
$opens = @(Get-Content "$root/scripts/forge.sh" | Where-Object { $_ -match '^\s*--add-opens ' } | ForEach-Object { $_.Trim() })
if ($opens.Count -eq 0) { throw 'No JVM module flags found in forge.sh.' }
$argsFile = @('-Xmx6g','-XX:+UseParallelGC','-XX:-DontCompileHugeMethods','-Dsentry.enabled=false','-Dfile.encoding=UTF-8','-Dbench.cwd=.','-Dbench.runs=runs',"-Dbench.forgeCommit=$forgeCommit") + $opens + @('-cp','lib/bench.jar;lib/forge.jar','forge.view.Main')
Set-Content -LiteralPath "$app/launcher.args" -Value $argsFile -Encoding Ascii
@('userDir=profile/user','cacheDir=profile/cache','decksDir=profile/user/decks','decksConstructedDir=profile/user/decks/constructed') | Set-Content "$app/forge.profile.properties" -Encoding Ascii
$manifest = @("Commander Bench: $benchCommit","Forge base: $forgeCommit",'Patch SHA-256 values:') + @(Get-ChildItem "$root/patches/forge/*.patch" | Sort-Object Name | ForEach-Object { "$($_.Name) $((Get-FileHash $_.FullName -Algorithm SHA256).Hash)" })
$manifest | Set-Content "$app/BUILD.txt" -Encoding Ascii
# Native WinExe wrapper: no command prompt, correct working directory, isolated
# process environment, and a diagnostic log if Forge fails to launch.
$launcher = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Windows.Forms;
internal static class Launcher {
    [STAThread]
    public static void Main() {
        string root = AppDomain.CurrentDomain.BaseDirectory;
        try {
            string profile = Path.Combine(root, "profile");
            Directory.CreateDirectory(profile);
            Directory.CreateDirectory(Path.Combine(root, "runs"));
            var start = new ProcessStartInfo {
                FileName = Path.Combine(root, "runtime", "bin", "java.exe"),
                WorkingDirectory = root,
                Arguments = "@launcher.args",
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            start.EnvironmentVariables["APPDATA"] = profile;
            start.EnvironmentVariables["LOCALAPPDATA"] = profile;
            string log = Path.Combine(root, "launcher.log");
            using (var writer = new StreamWriter(log, false))
            using (var process = new Process { StartInfo = start }) {
                object sync = new object();
                DataReceivedEventHandler capture = (sender, e) => {
                    if (e.Data != null) lock (sync) { writer.WriteLine(e.Data); writer.Flush(); }
                };
                process.OutputDataReceived += capture;
                process.ErrorDataReceived += capture;
                process.Start();
                process.BeginOutputReadLine();
                process.BeginErrorReadLine();
                process.WaitForExit();
                if (process.ExitCode != 0)
                    MessageBox.Show("Forge exited with code " + process.ExitCode + ". See " + log,
                        "Commander Bench", MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        } catch (Exception e) {
            MessageBox.Show(e.Message, "Commander Bench", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}
'@
Add-Type -TypeDefinition $launcher -Language CSharp -ReferencedAssemblies 'System.dll','System.Windows.Forms.dll' -OutputAssembly "$app/CommanderBench.exe" -OutputType WindowsApplication
@"
Commander Bench portable preview (Windows x64)
Extract the entire folder to a writable location and double-click CommanderBench.exe.
No system Java, Git, Maven, or terminal is required. Windows .NET Framework is used by the launcher.
Play through Forge's Constructed > Commander screen; use Commander Bench on the home screen to benchmark decks.
The profile, cache and results stay in this folder. Do not launch from inside the ZIP.
Card images are optional. External Commander Spellbook data is not included.
See GUIDE.md and BUILD.txt. Normal game and tournament AI feature parity is not yet verified.
Project source: https://github.com/Doomslair/commander-bench/tree/$benchCommit
Pinned Forge source: https://github.com/Card-Forge/forge/tree/$forgeCommit
The accompanying source archive contains the pinned upstream tree and exact Bench sources/patches.
"@ | Set-Content "$app/README.txt" -Encoding Ascii
# Structural checks only; no long tournament tests.
foreach ($required in @('CommanderBench.exe','runtime/bin/java.exe','lib/forge.jar','lib/bench.jar','res/cardsfolder/cardsfolder.zip','launcher.args','forge.profile.properties')) {
    if (-not (Test-Path (Join-Path $app $required))) { throw "Missing package component: $required" }
}
& "$app/runtime/bin/java.exe" -version
if ($LASTEXITCODE -ne 0) { throw 'Bundled Java failed to start.' }
$zip = Join-Path $OutputDirectory 'CommanderBench-windows-x64.zip'
& tar.exe -a -c -f $zip -C $OutputDirectory CommanderBench
if ($LASTEXITCODE -ne 0) { throw 'ZIP creation failed.' }
$source = Join-Path $OutputDirectory 'CommanderBench-source'
New-Item -ItemType Directory -Path $source | Out-Null
& git -C $root archive --format=zip "--output=$source/commander-bench.zip" HEAD
if ($LASTEXITCODE -ne 0) { throw 'Bench source archive failed.' }
& git -C $forge archive --format=zip "--output=$source/forge-upstream.zip" $forgeCommit
if ($LASTEXITCODE -ne 0) { throw 'Forge source archive failed.' }
& tar.exe -a -c -f (Join-Path $OutputDirectory 'CommanderBench-source.zip') -C $OutputDirectory CommanderBench-source
if ($LASTEXITCODE -ne 0) { throw 'Source ZIP creation failed.' }
$hashes = @(Get-ChildItem $OutputDirectory -File -Filter 'CommanderBench-*.zip' | Sort-Object Name | ForEach-Object { "$((Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)" })
$hashes | Set-Content "$OutputDirectory/SHA256SUMS.txt" -Encoding Ascii
Write-Host "Portable package: $zip"
