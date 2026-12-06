# Run in Windows PowerShell 5.1 after FORGE_ADVENTURE=1 scripts/setup.sh using a Windows x64 JDK 21.
#   .\scripts\package-windows.ps1 [-OutputDirectory dist] [-Installer] [-SmokeTest] [-SoftwareOpenGL <folder>]
# -Installer also builds CommanderBench-Setup.exe (Inno Setup 6, scripts/windows/CommanderBench.iss): the one file to
# download, which installs for the current user, adds shortcuts and starts the app.
# -SmokeTest starts the result the way a user would, without windows, and passes when Forge reaches its home screen:
# with -Installer it runs the installer silently, starts the installed copy, then makes it one build older in four
# parts and checks that its update check replaces just those (from dist/update), and uninstalls; otherwise it
# extracts the ZIP. Either way it also starts Forge Adventure and passes at its start screen; Adventure needs OpenGL,
# which a machine without a graphics driver (a build server) lacks: -SoftwareOpenGL names a folder holding Mesa's
# opengl32.dll and libgallium_wgl.dll, which are put next to the test installation's java.exe for that start only.
# dist/update holds update.txt and the update parts, published with the installer for the launcher's update check.
# See docs/WINDOWS-PORTABLE.md.
[CmdletBinding()]
param([string]$OutputDirectory = 'dist', [switch]$Installer, [switch]$SmokeTest, [string]$SoftwareOpenGL)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$forge = Join-Path $root 'vendor/forge'
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME must point to a Windows JDK 21.' }
$javaHome = $env:JAVA_HOME
$forgeJars = @(Get-ChildItem "$forge/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar" -File)
$benchJars = @(Get-ChildItem "$root/engine/target/commander-bench-engine-*.jar" -File | Where-Object { $_.Name -notmatch '-(sources|javadoc|tests)\.jar$' })
$adventureJars = @(Get-ChildItem "$forge/forge-gui-mobile-dev/target/forge-gui-mobile-dev-*-jar-with-dependencies.jar" -File)
if ($forgeJars.Count -ne 1 -or $benchJars.Count -ne 1) { throw 'Expected one built Forge fat JAR and one Bench JAR. Run scripts/setup.sh first.' }
if ($adventureJars.Count -ne 1) { throw 'Expected one built Forge Adventure JAR. Run scripts/setup.sh with FORGE_ADVENTURE=1 first.' }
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
New-Item -ItemType Directory -Path "$app/lib","$app/licenses","$app/profile","$app/runs","$app/data" | Out-Null
Copy-Item $forgeJars[0].FullName "$app/lib/forge.jar"
Copy-Item $benchJars[0].FullName "$app/lib/bench.jar"
# Forge Adventure: the same patched Forge with its libGDX interface and Adventure mode. It reads the same res\ and the
# same profile (forge.profile.properties in the working folder) as the desktop game.
Copy-Item $adventureJars[0].FullName "$app/lib/adventure.jar"
Copy-Item "$forge/forge-gui-mobile-dev/src/main/config/forge-adventure.ico" "$app/adventure.ico"

# Forge's data (res/) is about 22,000 small files besides the card scripts. Windows Explorer extracts that many files
# very slowly, so the download carries res/ as one archive, data/res.zip, which the launcher unpacks on the first start.
# Inside it the card scripts are Forge's own cardsfolder/cardsfolder.zip, which CardStorageReader reads directly.
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$resSource = (Resolve-Path (Join-Path $forge 'forge-gui/res')).Path
$cardSource = Join-Path $resSource 'cardsfolder'
$staging = Join-Path $OutputDirectory 'cardsfolder-staging'
New-Item -ItemType Directory -Force -Path $staging | Out-Null
$cardZip = Join-Path $staging 'cardsfolder.zip'
$cardFiles = @(Get-ChildItem -LiteralPath $cardSource -Recurse -File -Filter '*.txt')
if ($cardFiles.Count -eq 0) { throw 'No card scripts found.' }
$archive = [IO.Compression.ZipFile]::Open($cardZip, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($card in $cardFiles) {
        $relative = $card.FullName.Substring($cardSource.Length + 1).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $card.FullName, $relative, [IO.Compression.CompressionLevel]::Fastest) | Out-Null
    }
} finally { $archive.Dispose() }
Write-Host "Packaged $($cardFiles.Count) card scripts in cardsfolder.zip."
$resZip = Join-Path $app 'data/res.zip'
$resFiles = 0
$archive = [IO.Compression.ZipFile]::Open($resZip, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($file in @(Get-ChildItem -LiteralPath $resSource -Recurse -File -Force)) {
        if ($file.FullName.StartsWith($cardSource + '\', [StringComparison]::OrdinalIgnoreCase)) { continue }
        $relative = $file.FullName.Substring($resSource.Length + 1).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $file.FullName, $relative, [IO.Compression.CompressionLevel]::Optimal) | Out-Null
        $resFiles++
    }
    # already compressed: stored as it is
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $cardZip, 'cardsfolder/cardsfolder.zip', [IO.Compression.CompressionLevel]::NoCompression) | Out-Null
} finally { $archive.Dispose() }
Remove-Item -Recurse -Force $staging
Write-Host "Packaged $resFiles data files and the card archive in data/res.zip."
$packageId = "$($benchCommit.Substring(0, 12))-$((Get-Date).ToUniversalTime().ToString('yyyyMMddHHmmss'))"
Set-Content -LiteralPath "$app/data/package-id.txt" -Value $packageId -Encoding Ascii

Copy-Item "$root/decks" "$app/decks" -Recurse
Copy-Item "$root/LICENSE" "$app/licenses/CommanderBench-GPL.txt"
$forgeLicense = Get-ChildItem $forge -File | Where-Object { $_.Name -match '^(LICENSE|COPYING)(\..*)?$' } | Select-Object -First 1
if (-not $forgeLicense) { throw 'Forge license not found.' }
Copy-Item $forgeLicense.FullName "$app/licenses/Forge-GPL.txt"
Copy-Item $forgeLicense.FullName "$app/LICENSE.txt"
Copy-Item "$root/docs/GUIDE.md" "$app/GUIDE.md"
# Include all Java modules for the first portable prototype. Optimize size later.
$jlinkOptions = @('--module-path', "$javaHome/jmods", '--add-modules', 'ALL-MODULE-PATH', '--no-header-files', '--no-man-pages')
& "$javaHome/bin/jlink.exe" @jlinkOptions --output "$app/runtime"
if ($LASTEXITCODE -ne 0 -or -not (Test-Path "$app/runtime/bin/java.exe")) { throw 'Runtime creation failed.' }
# Use the same module-access options as the existing desktop launcher.
$opens = @(Get-Content "$root/scripts/forge.sh" | Where-Object { $_ -match '^\s*--add-opens ' } | ForEach-Object { $_.Trim() })
if ($opens.Count -eq 0) { throw 'No JVM module flags found in forge.sh.' }
$argsFile = @('-Xmx6g','-XX:+UseParallelGC','-XX:-DontCompileHugeMethods','-Dsentry.enabled=false','-Dfile.encoding=UTF-8','-Dbench.cwd=.','-Dbench.runs=runs',"-Dbench.forgeCommit=$forgeCommit") + $opens + @('-cp','lib/bench.jar;lib/forge.jar','forge.view.Main')
Set-Content -LiteralPath "$app/launcher.args" -Value $argsFile -Encoding Ascii
# Forge Adventure (CommanderBench.exe --adventure): the JVM options of its own launcher (forge-gui-mobile-dev/pom.xml),
# straight into Adventure mode, without its offer to download upstream Forge (patch 0056; this package updates itself).
$adventurePom = [xml](Get-Content -Raw "$forge/forge-gui-mobile-dev/pom.xml")
$adventureOpts = @($adventurePom.project.properties.'mandatory.java.args' -split '\s+' | Where-Object { $_ })
if ($adventureOpts.Count -eq 0) { throw 'No JVM options found in forge-gui-mobile-dev/pom.xml.' }
$adventureArgs = @('-Xmx4g','-Dsentry.enabled=false','-Dforge.noUpdateCheck=true','-Dforge.startMode=Adventure') + $adventureOpts + @('-cp','lib/adventure.jar','forge.app.Main')
Set-Content -LiteralPath "$app/adventure.args" -Value $adventureArgs -Encoding Ascii
@('userDir=profile/user','cacheDir=profile/cache','decksDir=profile/user/decks','decksConstructedDir=profile/user/decks/constructed') | Set-Content "$app/forge.profile.properties" -Encoding Ascii
$manifest = @("Commander Bench: $benchCommit","Forge base: $forgeCommit","Package: $packageId",'Patch SHA-256 values:') + @(Get-ChildItem "$root/patches/forge/*.patch" | Sort-Object Name | ForEach-Object { "$($_.Name) $((Get-FileHash $_.FullName -Algorithm SHA256).Hash)" })
$manifest | Set-Content "$app/BUILD.txt" -Encoding Ascii
# Native WinExe launcher (scripts/windows/CommanderBenchLauncher.cs): no command prompt, checks the extraction,
# unpacks data/res.zip on the first start, writes launcher.log and reports a failed or stalled start.
# Updater.cs is the launcher's update check (see the update parts below).
$launcherSources = @("$root/scripts/windows/CommanderBenchLauncher.cs", "$root/scripts/windows/Updater.cs", "$root/scripts/windows/Shortcuts.cs")
Add-Type -Path $launcherSources -OutputAssembly "$app/CommanderBench.exe" -OutputType WindowsApplication `
    -ReferencedAssemblies 'System.dll','System.Drawing.dll','System.Windows.Forms.dll','System.IO.Compression.dll','System.IO.Compression.FileSystem.dll'
@"
Commander Bench portable preview (Windows x64)
Extract the entire ZIP to a writable folder (right-click, Extract All) and double-click CommanderBench.exe.
The first start unpacks Forge's data into res\ (a minute at most); later starts skip that.
No system Java, Git, Maven, or terminal is required. Windows .NET Framework 4.x is used by the launcher.
Play through Forge's Constructed > Commander screen; use Commander Bench on the home screen to benchmark decks.
Forge Adventure: run CommanderBench.exe --adventure (the installer adds a "Forge Adventure" shortcut).
The profile, cache and results stay in this folder. Do not launch from inside the ZIP.
If Forge does not start, launcher.log in this folder records each step of the start and any error.
Card images are optional. External Commander Spellbook data is not included.
See GUIDE.md and BUILD.txt.
Project source: https://github.com/Doomslair/commander-bench/tree/$benchCommit
Pinned Forge source: https://github.com/Card-Forge/forge/tree/$forgeCommit
The accompanying source archive contains the pinned upstream tree and exact Bench sources/patches.
"@ | Set-Content "$app/README.txt" -Encoding Ascii

# Update parts. The installed launcher downloads update.txt from the latest release and then only the parts whose
# content id differs from data\components.txt (scripts/windows/Updater.cs). A content id is computed from what a part
# contains, never from file dates, so a rebuild with the same contents keeps its id: the JARs by their classes, the
# data by Forge's res\ files, the Java runtime by the JDK it was made from, the launcher by its sources.
Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
public static class PartIds {
    static string Hex(byte[] b) { return BitConverter.ToString(b).Replace("-", "").ToLowerInvariant(); }
    static byte[] Sha(Stream s) { using (SHA256 sha = SHA256.Create()) { return sha.ComputeHash(s); } }
    static string Combine(SortedDictionary<string, string> items) {
        var text = new StringBuilder();
        foreach (var item in items) { text.Append(item.Key).Append(' ').Append(item.Value).Append('\n'); }
        return Text(text.ToString());
    }
    public static string Text(string text) {
        using (var s = new MemoryStream(Encoding.UTF8.GetBytes(text))) { return Hex(Sha(s)).Substring(0, 20); }
    }
    public static string File(string path) {
        using (FileStream s = System.IO.File.OpenRead(path)) { return Hex(Sha(s)); }
    }
    // the entries of a ZIP or JAR, apart from those named in skip: names and contents
    public static string Zip(string path, string[] skip) {
        var items = new SortedDictionary<string, string>(StringComparer.Ordinal);
        var skipped = new HashSet<string>(skip ?? new string[0], StringComparer.Ordinal);
        using (ZipArchive zip = ZipFile.OpenRead(path)) {
            foreach (ZipArchiveEntry e in zip.Entries) {
                if (e.FullName.EndsWith("/") || skipped.Contains(e.FullName)) { continue; }
                using (Stream s = e.Open()) { items[e.FullName] = Hex(Sha(s)); }
            }
        }
        return Combine(items);
    }
    // files below a folder (or the listed files and folders below it): relative paths and contents
    public static string Files(string folder, string[] only) {
        string full = Path.GetFullPath(folder).TrimEnd('\\') + "\\";
        var items = new SortedDictionary<string, string>(StringComparer.Ordinal);
        foreach (string start in only ?? new[] { "" }) {
            string path = Path.Combine(full, start);
            IEnumerable<string> files = System.IO.File.Exists(path) ? new[] { path } : Directory.EnumerateFiles(path, "*", SearchOption.AllDirectories);
            foreach (string f in files) { items[f.Substring(full.Length).Replace('\\', '/')] = File(f); }
        }
        return Combine(items);
    }
    // a ZIP of the listed files and folders below a folder, at their relative paths
    public static void MakeZip(string folder, string[] only, string zipPath) {
        string full = Path.GetFullPath(folder).TrimEnd('\\') + "\\";
        using (ZipArchive zip = ZipFile.Open(zipPath, ZipArchiveMode.Create)) {
            foreach (string start in only) {
                string path = Path.Combine(full, start);
                IEnumerable<string> files = System.IO.File.Exists(path) ? new[] { path } : Directory.EnumerateFiles(path, "*", SearchOption.AllDirectories);
                foreach (string f in files) {
                    zip.CreateEntryFromFile(f, f.Substring(full.Length).Replace('\\', '/'), CompressionLevel.Optimal);
                }
            }
        }
    }
}
'@ -ReferencedAssemblies 'System.IO.Compression.dll','System.IO.Compression.FileSystem.dll'
$updateDir = Join-Path $OutputDirectory 'update'
New-Item -ItemType Directory -Path $updateDir | Out-Null
# Files describing the build (its commit, its date) are left out of the misc part's id: a build whose application
# did not change is offered to nobody.
$miscFiles = @('launcher.args','adventure.args','adventure.ico','forge.profile.properties','decks','licenses','GUIDE.md','LICENSE.txt')
$miscDescriptive = @('BUILD.txt','README.txt','data/package-id.txt')
# Change this when the way data/res.zip is made from res\ changes (above): the id of the data part is otherwise
# computed from res\ alone, and installations would keep the old archive.
$dataLayout = 'res-zip-1'
# Forge writes its build time into these on every build (shown in its About box; nothing else reads them): two builds of
# the same Forge differ in these three entries only, so they are left out of its id.
$forgeBuildStamps = [string[]]@('build.txt','version.txt','META-INF/MANIFEST.MF')
$runtimeZip = Join-Path $updateDir 'update-runtime.zip'
[IO.Compression.ZipFile]::CreateFromDirectory((Join-Path $app 'runtime'), $runtimeZip, [IO.Compression.CompressionLevel]::Optimal, $false)
Copy-Item "$app/lib/forge.jar" "$updateDir/update-forge.jar"
Copy-Item "$app/lib/bench.jar" "$updateDir/update-bench.jar"
Copy-Item "$app/lib/adventure.jar" "$updateDir/update-adventure.jar"
Copy-Item "$app/data/res.zip" "$updateDir/update-res.zip"
[PartIds]::MakeZip($app, [string[]]($miscFiles + $miscDescriptive), (Join-Path $updateDir 'update-misc.zip'))
Copy-Item "$app/CommanderBench.exe" "$updateDir/update-launcher.exe"
$parts = @(
    @{ Name = 'runtime'; Id = [PartIds]::Text((Get-Content -Raw "$javaHome/release") + ($jlinkOptions[2..($jlinkOptions.Count - 1)] -join ' ')); File = 'update-runtime.zip'; Kind = 'dir'; Target = 'runtime' },
    @{ Name = 'forge'; Id = [PartIds]::Zip("$app/lib/forge.jar", $forgeBuildStamps); File = 'update-forge.jar'; Kind = 'file'; Target = 'lib/forge.jar' },
    @{ Name = 'bench'; Id = [PartIds]::Zip("$app/lib/bench.jar", $null); File = 'update-bench.jar'; Kind = 'file'; Target = 'lib/bench.jar' },
    @{ Name = 'adventure'; Id = [PartIds]::Zip("$app/lib/adventure.jar", $forgeBuildStamps); File = 'update-adventure.jar'; Kind = 'file'; Target = 'lib/adventure.jar' },
    @{ Name = 'data'; Id = [PartIds]::Text($dataLayout + ' ' + [PartIds]::Files($resSource, $null)); File = 'update-res.zip'; Kind = 'file'; Target = 'data/res.zip' },
    @{ Name = 'misc'; Id = [PartIds]::Files($app, [string[]]$miscFiles); File = 'update-misc.zip'; Kind = 'overlay'; Target = '.' },
    @{ Name = 'launcher'; Id = [PartIds]::Files("$root/scripts/windows", [string[]]@('CommanderBenchLauncher.cs','Updater.cs','Shortcuts.cs')); File = 'update-launcher.exe'; Kind = 'launcher'; Target = 'CommanderBench.exe' }
)
$buildId = [PartIds]::Text((($parts | ForEach-Object { "$($_.Name) $($_.Id)" }) -join "`n"))
$listing = @("# Commander Bench $benchCommit, package $packageId", "build $buildId") + @($parts | ForEach-Object {
    $file = Join-Path $updateDir $_.File
    "part $($_.Name) $($_.Id) $([PartIds]::File($file)) $((Get-Item $file).Length) $($_.File) $($_.Kind) $($_.Target)"
})
# LF line ends and no byte order mark, the same bytes the launcher writes
$listingText = ($listing -join "`n") + "`n"
[IO.File]::WriteAllText((Join-Path $updateDir 'update.txt'), $listingText, (New-Object Text.UTF8Encoding($false)))
[IO.File]::WriteAllText((Join-Path $app 'data/components.txt'), $listingText, (New-Object Text.UTF8Encoding($false)))
$listing | ForEach-Object { Write-Host $_ }
Write-Host ("Update parts: {0:0} MB in all" -f ((Get-ChildItem $updateDir -File | Measure-Object Length -Sum).Sum / 1MB))

# Structural checks; no long tournament tests.
foreach ($required in @('CommanderBench.exe','runtime/bin/java.exe','lib/forge.jar','lib/bench.jar','lib/adventure.jar','adventure.args','adventure.ico','data/res.zip','data/package-id.txt','data/components.txt','launcher.args','forge.profile.properties')) {
    if (-not (Test-Path (Join-Path $app $required))) { throw "Missing package component: $required" }
}
& "$app/runtime/bin/java.exe" -version
if ($LASTEXITCODE -ne 0) { throw 'Bundled Java failed to start.' }
$appFiles = @(Get-ChildItem -LiteralPath $app -Recurse -File).Count
Write-Host "The application folder holds $appFiles files."
$zip = Join-Path $OutputDirectory 'CommanderBench-windows-x64.zip'
& tar.exe -a -c -f $zip -C $OutputDirectory CommanderBench
if ($LASTEXITCODE -ne 0) { throw 'ZIP creation failed.' }

$setup = $null
if ($Installer) {
    $iscc = @("${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe", "$env:ProgramFiles\Inno Setup 6\ISCC.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
    if (-not $iscc) {
        $onPath = Get-Command ISCC.exe -ErrorAction SilentlyContinue
        if ($onPath) { $iscc = $onPath.Source }
    }
    if (-not $iscc) { throw 'Inno Setup 6 (ISCC.exe) is needed for -Installer: https://jrsoftware.org/isdl.php, or choco install innosetup.' }
    $version = (Get-Date).ToUniversalTime().ToString('yyyy.MM.dd.HHmm')
    & $iscc /Q "/DAppDir=$app" "/DAppVersion=$version" "/DOutputDir=$OutputDirectory" "$root/scripts/windows/CommanderBench.iss"
    $setup = Join-Path $OutputDirectory 'CommanderBench-Setup.exe'
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $setup)) { throw 'Installer creation failed.' }
    Write-Host ("Installer: {0} ({1:0} MB)" -f $setup, ((Get-Item $setup).Length / 1MB))
}

function Test-Start([string]$installed, [Diagnostics.Stopwatch]$watch, [string[]]$extra = @(), [string]$what = 'installation, first start, home screen', [string]$logName = 'launcher.log') {
    # 32 processors are emulated (the card loader sizes its thread pool from the count). Passes at the home screen.
    $exe = Join-Path $installed 'CommanderBench.exe'
    $arguments = @('--smoke-test','-J-XX:ActiveProcessorCount=32') + $extra
    $process = Start-Process -FilePath $exe -ArgumentList $arguments -PassThru
    $finished = $process.WaitForExit(900000)
    $logFile = Join-Path $installed $logName
    $logText = @()
    if (Test-Path $logFile) {
        $logText = @(Get-Content $logFile)
        Copy-Item $logFile (Join-Path $OutputDirectory "smoke-test-$logName")
        $logText | Where-Object { $_ -match '^\[(launcher|startup|update)\]|^(Commander Bench|Forge Adventure) launcher|^Windows:|Skipping card script' } | ForEach-Object { Write-Host $_ }
    }
    if (-not $finished) { $process.Kill(); throw 'Smoke test: Forge did not reach the home screen within 15 minutes.' }
    if ($process.ExitCode -ne 0) { throw "Smoke test failed: the launcher exited with code $($process.ExitCode). See smoke-test-$logName." }
    Write-Host ("Smoke test passed in {0:0.0} s ({1})." -f $watch.Elapsed.TotalSeconds, $what)
    return ,$logText
}

function Test-Adventure([string]$installed) {
    # Forge Adventure from the same installation: passes at Adventure's start screen. With -SoftwareOpenGL, Mesa's
    # OpenGL is put next to java.exe for this start and removed afterwards.
    $bin = Join-Path $installed 'runtime/bin'
    $added = @()
    if ($SoftwareOpenGL) {
        foreach ($dll in @('opengl32.dll','libgallium_wgl.dll','libglapi.dll')) {
            $from = Join-Path $SoftwareOpenGL $dll
            if (Test-Path $from) { Copy-Item $from $bin; $added += (Join-Path $bin $dll) }
        }
        if (-not ($added | Where-Object { $_ -like '*opengl32.dll' })) { throw "No opengl32.dll in $SoftwareOpenGL." }
        Write-Host "Smoke test: software OpenGL for Forge Adventure: $(($added | ForEach-Object { Split-Path $_ -Leaf }) -join ', ')"
    }
    # Mesa would pick its Direct3D 12 driver on a machine with a D3D12 adapter (a build server has Microsoft's software
    # one), which needs more DLLs and fails before Forge prints anything: use its CPU renderer, llvmpipe.
    $gallium = $env:GALLIUM_DRIVER
    if ($SoftwareOpenGL) { $env:GALLIUM_DRIVER = 'llvmpipe' }
    try {
        $watch = [Diagnostics.Stopwatch]::StartNew()
        $logText = Test-Start $installed $watch @('--adventure') 'Forge Adventure start screen' 'adventure.log'
        if (-not ($logText -match '^\[startup\] smoke test passed \(adventure\)')) { throw 'Smoke test: Forge Adventure did not open its start screen.' }
    } finally {
        $env:GALLIUM_DRIVER = $gallium
        $added | ForEach-Object { Remove-Item -Force $_ -ErrorAction SilentlyContinue }
    }
}

function Test-Update([string]$installed) {
    # An installation one build behind in four parts: the three JARs and the launcher itself. The update from the folder
    # of update parts must replace exactly those, start the new launcher, keep the unpacked data, and reach the home
    # screen; afterwards the installation lists the same parts as update.txt.
    $components = Join-Path $installed 'data/components.txt'
    $older = @(Get-Content $components | ForEach-Object {
        $f = $_ -split ' '
        if ($f[0] -eq 'build') { 'build older' }
        elseif ($f[0] -eq 'part' -and $f[1] -in @('forge','bench','adventure','launcher')) { $f[2] = 'older'; $f -join ' ' }
        else { $_ }
    })
    [IO.File]::WriteAllText($components, (($older -join "`n") + "`n"), (New-Object Text.UTF8Encoding($false)))
    $source = ([Uri]$updateDir).AbsoluteUri + '/'
    $watch = [Diagnostics.Stopwatch]::StartNew()
    $logText = Test-Start $installed $watch @('--update-source', $source) 'update of four parts, restart, home screen'
    $updated = @($logText | Where-Object { $_ -match '^\[update\] updated ' } | ForEach-Object { $_.Substring(17) } | Sort-Object)
    if (($updated -join ',') -ne 'adventure,bench,forge,the launcher') { throw "Update test: expected adventure, bench, forge and the launcher to be updated, got: $($updated -join ', ')." }
    if (-not ($logText -match '^\[update\] starting the new launcher')) { throw 'Update test: the new launcher was not started.' }
    if ($logText -match 'unpacking data') { throw 'Update test: the data was unpacked again although it did not change.' }
    $want = @(Get-Content (Join-Path $updateDir 'update.txt') | Where-Object { $_ -notmatch '^#' } | Sort-Object)
    $have = @(Get-Content $components | Sort-Object)
    if (($want -join "`n") -ne ($have -join "`n")) { throw "Update test: data\components.txt does not match update.txt:`n$($have -join "`n")" }
    if (Test-Path (Join-Path $installed 'data/update')) { throw 'Update test: the downloaded parts were not cleaned up.' }
}

if ($SmokeTest) {
    # A fresh folder whose path has a space, as a user's might.
    $trial = Join-Path ([IO.Path]::GetTempPath()) ("Commander Bench smoke " + [Guid]::NewGuid().ToString('N').Substring(0, 8))
    $watch = [Diagnostics.Stopwatch]::StartNew()
    if ($setup) {
        $install = Start-Process -FilePath $setup -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART',"/DIR=`"$trial`"" -PassThru -Wait
        if ($install.ExitCode -ne 0) { throw "Smoke test: the installer exited with code $($install.ExitCode)." }
        Write-Host ("Smoke test: installed in {0:0.0} s to {1}" -f $watch.Elapsed.TotalSeconds, $trial)
        $shortcut = Join-Path ([Environment]::GetFolderPath('Programs')) 'Commander Bench.lnk'
        if (-not (Test-Path $shortcut)) { throw "Smoke test: no Start menu shortcut at $shortcut." }
        Test-Start $trial $watch | Out-Null
        $adventureShortcut = Join-Path ([Environment]::GetFolderPath('Programs')) 'Forge Adventure.lnk'
        if (-not (Test-Path $adventureShortcut)) { throw "Smoke test: no Start menu shortcut at $adventureShortcut." }
        Test-Adventure $trial
        Test-Update $trial
        $uninstall = Start-Process -FilePath (Join-Path $trial 'unins000.exe') -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART' -PassThru -Wait
        if ($uninstall.ExitCode -ne 0) { throw "Smoke test: the uninstaller exited with code $($uninstall.ExitCode)." }
        # The uninstaller may hand over to a copy of itself in the temp folder and return at once: wait for it.
        for ($i = 0; $i -lt 60 -and ((Test-Path $shortcut) -or (Test-Path $adventureShortcut)); $i++) { Start-Sleep -Seconds 1 }
        if ((Test-Path $shortcut) -or (Test-Path $adventureShortcut)) { throw 'Smoke test: the uninstaller left a Start menu shortcut.' }
        $left = @('runtime','lib','data','CommanderBench.exe','CommanderBench.old.exe') | Where-Object { Test-Path (Join-Path $trial $_) }
        if ($left) { throw "Smoke test: the uninstaller left $($left -join ', ')." }
        Write-Host 'Smoke test: uninstalled.'
    } else {
        New-Item -ItemType Directory -Path $trial | Out-Null
        & tar.exe -x -f $zip -C $trial
        if ($LASTEXITCODE -ne 0) { throw 'Smoke test: the ZIP did not extract.' }
        Write-Host ("Smoke test: extracted in {0:0.0} s to {1}" -f $watch.Elapsed.TotalSeconds, $trial)
        Test-Start (Join-Path $trial 'CommanderBench') $watch | Out-Null
        Test-Adventure (Join-Path $trial 'CommanderBench')
    }
    Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
}

$source = Join-Path $OutputDirectory 'CommanderBench-source'
New-Item -ItemType Directory -Path $source | Out-Null
& git -C $root archive --format=zip "--output=$source/commander-bench.zip" HEAD
if ($LASTEXITCODE -ne 0) { throw 'Bench source archive failed.' }
& git -C $forge archive --format=zip "--output=$source/forge-upstream.zip" $forgeCommit
if ($LASTEXITCODE -ne 0) { throw 'Forge source archive failed.' }
& tar.exe -a -c -f (Join-Path $OutputDirectory 'CommanderBench-source.zip') -C $OutputDirectory CommanderBench-source
if ($LASTEXITCODE -ne 0) { throw 'Source ZIP creation failed.' }
$hashes = @(Get-ChildItem $OutputDirectory -File | Where-Object { $_.Name -like 'CommanderBench-*.zip' -or $_.Name -eq 'CommanderBench-Setup.exe' } | Sort-Object Name | ForEach-Object { "$((Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)" })
$hashes | Set-Content "$OutputDirectory/SHA256SUMS.txt" -Encoding Ascii
Write-Host "Portable package: $zip"
if ($setup) { Write-Host "Installer: $setup" }
