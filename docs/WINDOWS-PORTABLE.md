# Portable Windows x64 build

`scripts/package-windows.ps1` turns the developer build (`scripts/setup.sh`) into a folder that runs on Windows without Java, Git or Maven, and zips it. GitHub Actions (**Windows portable build**) builds it:
- for every push to `main`: after its smoke test passes (the installer is run silently, its Start menu shortcut checked, the installed app started to Forge's home screen, then updated from the build's own update parts, then uninstalled), it replaces the **latest** release, with the update parts the installed apps download, so [this link](https://github.com/Doomslair/commander-bench/releases/latest/download/CommanderBench-Setup.exe) always downloads the newest installer;
- for pull requests that change the engine, the patches or the packaging (build and smoke test only; the ZIP is a workflow artifact);
- for `v*` tags: a draft release, to review before publishing.

## End user

**Installer (recommended):** download [CommanderBench-Setup.exe](https://github.com/Doomslair/commander-bench/releases/latest/download/CommanderBench-Setup.exe) and run it.
- It installs for the current user, without administrator rights, into `%LOCALAPPDATA%\Programs\Commander Bench`.
- It adds Start menu and desktop shortcuts and starts the app.
- A newer installer replaces the installation and keeps `profile\` and `runs\`. Uninstalling (Settings, Apps) also keeps them.
- Updates: see [Updates](#updates). Running a newer installer also works and keeps the same folders.
- The installer is not code-signed, so Windows SmartScreen may warn ("Windows protected your PC"): **More info**, **Run anyway**.
- It is built with Inno Setup 6 from `scripts/windows/CommanderBench.iss` (`package-windows.ps1 -Installer`).

**Portable ZIP** (a workflow artifact and `v*` releases):
1. Extract `CommanderBench-windows-x64.zip` to a writable folder (right-click, **Extract All**). Do not start it from inside the ZIP, and do not put it under Program Files.
2. Double-click `CommanderBench.exe`.
   - The first start unpacks Forge's data into `res\` and shows a progress window. Later starts skip this.
   - It then starts Forge with the bundled Java.
3. If Forge does not start, `launcher.log` in the same folder records every step of the start and any error. Send that file with a report.

The profile, card image cache and results stay inside the folder (`profile\`, `runs\`). A stock Forge installation is not touched.

## Updates

The launcher checks for a newer build each time it starts (`scripts/windows/Updater.cs`), before it starts Java:
1. It downloads `update.txt` from the latest release (timeout 6 s). This lists the build and, for each part of the application, a content id, the SHA-256 and size of the file to download, and where it goes:

   | part | file | replaces |
   |---|---|---|
   | `runtime` | `update-runtime.zip` | the folder `runtime\` |
   | `forge`, `bench`, `adventure` | `update-forge.jar`, `update-bench.jar`, `update-adventure.jar` | `lib\forge.jar`, `lib\bench.jar`, `lib\adventure.jar` |
   | `data` | `update-res.zip` | `data\res.zip` (unpacked again into `res\` at the next step) |
   | `misc` | `update-misc.zip` | unzipped over the folder: `launcher.args`, `adventure.args`, `adventure.ico`, `forge.profile.properties`, the bundled decks, licences, `BUILD.txt`, `README.txt`, `GUIDE.md` |
   | `launcher` | `update-launcher.exe` | `CommanderBench.exe` itself (renamed to `CommanderBench.old.exe` while it runs, removed at the next start) |
2. It compares that list with `data\components.txt`, the list of what is installed. A part is downloaded only if its content id differs. The build computes the ids from what a part contains (the classes in a JAR, Forge's `res\` files, the JDK a runtime was made from, the launcher's sources), never from dates. (Forge stamps its build time into three entries of its JARs, `build.txt`, `version.txt` and the manifest; they are left out of the ids of `forge` and `adventure`. Two CI builds of the same source, run 47592020606 and 47592872521, gave the same id for every other part, and a local rebuild of Forge differed from the previous one in exactly those three entries of 18,951.) So a build that changes only Commander Bench downloads `bench.jar` (well under 1 MB) and the small misc part, not Forge, its data or Java. A build in which nothing changed (documentation only) is not offered at all.
3. If something changed, it asks (Yes/No), showing the download size, then downloads with a progress window into `data\update\` and checks every file's SHA-256.
4. Only when everything has downloaded and matched does it replace anything: the other parts first, the launcher last, which is then restarted with the same options. `data\components.txt` is rewritten after each part, so an update interrupted half way is completed at the next start, without downloading again the parts already in `data\update\`.

On any failure (no connection, GitHub not answering, a damaged download, a file that cannot be replaced), the installed version starts as it is; `launcher.log` has the `[update]` lines. `profile\` and `runs\` are never touched.

- **Opt out:** create an empty file `data\no-update-check`, or start with `--no-update`.
- **Another copy running** in the same folder: no update check (files in use are not replaced).
- **Not updated:** installations from before the update check (the first installer) and portable ZIPs from before it have no updater: run the current installer once.
- **Uninstalling** removes `runtime\`, `lib\` and `data\` whole (an update may have added files the installer did not install), and keeps `profile\`, `runs\` and `decks\`.
- **Trust:** the parts come over HTTPS from this repository's latest release and are checked against `update.txt` from the same place. They are not code-signed, like the installer.
- **Checked on every build:** the smoke test installs the new build, marks the installed `forge`, `bench`, `adventure` and `launcher` parts as older, starts it with `--update-source` pointing at the build's own `dist\update\` folder, and passes only if exactly those four are replaced, the new launcher is started, the data is not unpacked again, Forge reaches its home screen and `data\components.txt` then matches `update.txt`. Downloading from GitHub itself is not part of that test.

## Forge Adventure

The package also holds Forge Adventure (`lib\adventure.jar`): Forge's libGDX interface (`forge-gui-mobile-dev`), built from the same pinned and patched Forge, so its games use the same AI. The **Forge Adventure** shortcut runs `CommanderBench.exe --adventure`, which starts it with `adventure.args` and logs to `adventure.log`.

- It opens straight into Adventure mode (`-Dforge.startMode=Adventure`, patch 0056); its **Classic** button switches to Forge's other modes in the same interface.
- It shares `res\` (Forge's data already holds `res\adventure`) and the profile (`profile\user`: decks, settings, Adventure saves) with the desktop game.
- Its own check for upstream Forge versions is off (`-Dforge.noUpdateCheck=true`, patch 0056): it would offer an unpatched Forge. This package's launcher updates it like the other parts.
- Commander Bench and Forge Adventure can run at the same time from the same folder; the update check then waits for the next start with only one of them running.
- An installation that gets Adventure through an update (installed before it was added) gets a Start menu shortcut from the launcher at its next start; new installations get Start menu and desktop shortcuts from the installer. A portable folder has no shortcut: run `CommanderBench.exe --adventure`.
- Building it needs `FORGE_ADVENTURE=1 scripts/setup.sh`, which also builds `forge-gui-mobile-dev`; one of its libraries (TenPatch) comes from jitpack.io.
- **Checked on every build:** after the first start, the smoke test checks the Forge Adventure shortcut and starts `CommanderBench.exe --adventure --smoke-test`; it passes when Adventure's start screen opens (`[startup] smoke test passed (adventure)`). The build machine has no graphics driver, so for that start only Mesa's software OpenGL (llvmpipe, [mesa-dist-win](https://github.com/pal1000/mesa-dist-win) 26.2.8, `-SoftwareOpenGL`, with `GALLIUM_DRIVER=llvmpipe`) is put next to the test installation's `java.exe`; it is not part of the package. On Linux under Xvfb with Mesa, the packaged layout reached Adventure's start screen in 15 s.

## What is in the package

| path | what |
|---|---|
| `CommanderBench.exe` | the launcher (`scripts/windows/CommanderBenchLauncher.cs`, `Updater.cs` and `Shortcuts.cs`, .NET Framework 4.x, which Windows 10 and 11 include) |
| `runtime\` | a Java 21 runtime made with `jlink` |
| `lib\forge.jar`, `lib\bench.jar` | the patched Forge desktop game and Commander Bench |
| `lib\adventure.jar`, `adventure.args`, `adventure.ico` | Forge Adventure (see above), its JVM options and its shortcut icon |
| `data\res.zip` | Forge's data (`res\`), unpacked on the first start; inside it the card scripts are Forge's own `cardsfolder\cardsfolder.zip` |
| `launcher.args`, `forge.profile.properties` | the JVM options; the profile folders inside the package |
| `data\components.txt` | the installed parts and their content ids, for the update check |
| `decks\`, `licenses\`, `BUILD.txt`, `README.txt`, `GUIDE.md` | the bundled decks, licences, the exact source revisions and patch hashes, help |

The ZIP holds a few hundred files instead of about 57,000.

## The startup failure and the slow extraction (December 2026)

Reported on a machine with 32 logical processors:
- extracting the ZIP took a long time;
- Forge then stayed on its splash screen at "Loading cards, examining folder".

**Slow extraction.**
- The first package carried `res\` as loose files: 34,482 card scripts and about 22,000 other files (the quest worlds alone are 9,768, the adventure data 5,865). Windows Explorer extracts that many small files very slowly.
- Packing the card scripts into `cardsfolder.zip` (the previous commit on this branch) removed most of them, but left the 22,000.
- **Now:** the whole of `res\` is one archive, and the launcher unpacks it with .NET's zip code, once, behind a progress window.
  - On Linux under Mono that took 2.3 to 2.8 s for the 22,000 files plus the card archive.
  - On the GitHub Actions Windows Server 2022 machine (Defender on, as GitHub sets it up) it took 37.4 s. Unpacking the download itself (`tar`, a few hundred files) took 2.3 s there.

**The hang.** It could not be reproduced on Windows here (see below). Starting the packaged layout on Linux under Xvfb with 32 processors emulated (`-XX:ActiveProcessorCount=32`, which sizes Forge's card-loading pool at 64 threads) reached the home screen normally, also under Turkish and German locales. Four defects that leave a start stuck on the splash screen without any message were found instead, and are fixed by patch 0052:

1. **A card script in `cardsfolder.zip` that fails to load hangs the start for ever.**
   - Each loading task counts down a latch that the start waits on. For the archive, the count-down was skipped when a task threw.
   - Reproduced: with one malformed script in the archive, Forge printed nothing more and never left the splash screen (killed after 100 s).
   - Loose files had the opposite problem: one bad script dropped every card of its part, about 1,400 cards.
   - **Now:** a script that cannot be read is skipped and named in the log, and the start goes on. Reproduced with the same malformed script: "Skipping card script b/broken_card.txt ... NumberFormatException", home screen after 15 s.
2. **A failed start left the splash screen up.**
   - An exception during the start went to Forge's bug-report dialog, which a splash window can cover.
   - **Now:** the splash screen is closed, and the error is written to the log and shown in a dialog that stays on top ("Forge could not start (stage): error"). Forge then exits with code 1. Verified on Linux with the edition files removed (screenshot check).
3. **A dialog that the start waits for could stay hidden** behind the splash screen.
   - **Now:** a watchdog brings any modal dialog shown during the start to the front.
4. **Nothing said where a start had stopped.**
   - **Now:** each stage is logged (`[startup] 1.3 s: Loading cards from archive`).
   - A start that has not reached the home screen after 3 minutes logs `[startup] STALLED` with the last stage and a dump of every thread. The launcher then tells the user to send `launcher.log`.
   - Verified with the threshold lowered to 5 s.

**The launcher**, besides unpacking the data:
- It checks that the whole ZIP was extracted (a launcher started from inside the ZIP finds no `runtime\`) and that the folder is writable, and says so if not.
- It writes Forge's output to `launcher.log`.
- It shows the end of the log if Forge exits with an error.

## Verification

| check | where | result |
|---|---|---|
| packaged layout (`res\` + `cardsfolder.zip`, `launcher.args`, `forge.profile.properties`) starts to the home screen | Linux, Xvfb, 32 processors emulated | yes: 15 s, cards read from the archive in 1.1 s |
| same under Turkish and German locales | Linux | yes |
| a malformed card script in the archive | Linux | before: hung with no output; now: skipped and logged, home screen reached |
| a failed start (no edition files) | Linux | dialog on top, splash closed, exit code 1 |
| a stalled start | Linux, threshold 5 s | `STALLED` line, last stage, thread dump; the start then finished |
| launcher: first-start unpacking, progress window, log, exit code, `-J` options, smoke-test mode | Linux under Mono (WinForms) with the same C# source | yes: unpacked in 2.3 to 2.8 s; Forge's home screen reached |
| Commander Bench tests | Linux | 117 pass, 0 failures (4 skipped) |
| benchmark games unchanged | Linux, 22-game speed suite | 22 of 22 identical |
| the package built on Windows, extracted with `tar` into a path with spaces, started with `CommanderBench.exe --smoke-test` (32 processors emulated) | GitHub Actions `windows-2022`, every build (log uploaded as `smoke-test-launcher-log`) | yes, run 47556826648 (commit 8287262): extracted in 2.3 s; first-start unpacking 37.4 s; cards read from the archive in 4.3 s; home screen after 32.2 s; exit code 0. No Java, Git or Maven on the path the launcher used: it started the bundled `runtime\bin\java.exe` |

**Not verified:**
- Nothing has run on the reporting user's machine. The original hang was not reproduced on Windows: Wine could not run in the development environment (it aborts at start). The cause of the reported hang is therefore not confirmed. What is known:
  - the four defects above each produce exactly that symptom;
  - every one of them now ends in a message or a log entry instead.
  - If the start still stops, `launcher.log` will show where (the stage and a thread dump after 3 minutes).
- Explorer's own extraction time for the new ZIP (the build machine extracts with `tar`), and the first start's unpacking time on a desktop with real-time antivirus other than the build machine's.
- The build machine has Java installed (to build Forge). The launcher starts the bundled runtime by its full path, so it does not use that Java, but a machine with no Java at all has not been tried.
- Windows 10 and 11 desktops, high-DPI scaling and paths with non-ASCII characters. The build machine is Windows Server 2022.
- The .NET launcher's windows and messages on Windows: the smoke test runs it without windows. They were checked under Mono on Linux.
- Licensing and redistribution review before a public release, as before.

## Maintainer

1. From GitHub Actions, select **Windows portable build**, then **Run workflow**. A pull request that changes the packaging also builds it. On success, download the `CommanderBench-windows-x64` artifact: the application ZIP, the source ZIP and checksums.
2. A pushed `v*` tag builds a draft GitHub Release. Before publishing the draft:
   - inspect the package;
   - confirm the source and dependency licensing and redistribution obligations. External Spellbook data is excluded. The pinned Forge source and the Bench source with patches are provided separately; verify third-party notices and corresponding-source requirements.
3. Game tests and benchmark runs stay under five minutes. The smoke test only starts Forge to its home screen.
