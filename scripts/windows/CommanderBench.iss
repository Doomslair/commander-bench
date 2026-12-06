; Inno Setup script for CommanderBench-Setup.exe: one file that installs Commander Bench for the current user (no
; administrator rights), adds Start menu and desktop shortcuts, and starts it. Built by scripts/package-windows.ps1:
;   ISCC.exe /DAppDir=<packaged app folder> /DAppVersion=<version> /DOutputDir=<dist> CommanderBench.iss
; The app keeps its profile, cache, results and unpacked data (res\) in its own folder, so it installs to the user's
; %LOCALAPPDATA%\Programs, which is writable, not to Program Files.

#ifndef AppDir
  #error AppDir must be defined
#endif
#ifndef AppVersion
  #define AppVersion "0.0"
#endif
#ifndef OutputDir
  #define OutputDir "."
#endif

[Setup]
; Never change AppId: it is what lets a newer installer replace an older installation.
AppId={{5E949417-2BA0-41B4-867D-8B2685CF2484}
AppName=Commander Bench
AppVersion={#AppVersion}
AppVerName=Commander Bench {#AppVersion}
AppPublisher=Commander Bench
AppPublisherURL=https://github.com/Doomslair/commander-bench
DefaultDirName={localappdata}\Programs\Commander Bench
DefaultGroupName=Commander Bench
PrivilegesRequired=lowest
DisableProgramGroupPage=yes
DisableDirPage=yes
DisableReadyPage=yes
DisableWelcomePage=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir={#OutputDir}
OutputBaseFilename=CommanderBench-Setup
UninstallDisplayIcon={app}\CommanderBench.exe
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Files]
Source: "{#AppDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Dirs]
Name: "{app}\profile"
Name: "{app}\runs"

[Icons]
Name: "{autoprograms}\Commander Bench"; Filename: "{app}\CommanderBench.exe"; WorkingDir: "{app}"
Name: "{autodesktop}\Commander Bench"; Filename: "{app}\CommanderBench.exe"; WorkingDir: "{app}"
; Forge Adventure, the same patched Forge in Adventure mode (lib\adventure.jar), sharing the data and the profile
Name: "{autoprograms}\Forge Adventure"; Filename: "{app}\CommanderBench.exe"; Parameters: "--adventure"; WorkingDir: "{app}"; IconFilename: "{app}\adventure.ico"
Name: "{autodesktop}\Forge Adventure"; Filename: "{app}\CommanderBench.exe"; Parameters: "--adventure"; WorkingDir: "{app}"; IconFilename: "{app}\adventure.ico"

[Run]
Filename: "{app}\CommanderBench.exe"; WorkingDir: "{app}"; Description: "Start Commander Bench"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
; Forge's data unpacked on the first start, and logs. The profile (decks) and results (runs) are kept.
Type: filesandordirs; Name: "{app}\res"
Type: files; Name: "{app}\launcher.log"
Type: files; Name: "{app}\adventure.log"
; What the launcher's update check replaced or left (scripts/windows/Updater.cs): an update can add files this
; installer did not install, so the application's own folders are removed whole (decks\, where a person may keep
; decklists of their own, is not).
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\lib"
Type: filesandordirs; Name: "{app}\data"
Type: files; Name: "{app}\CommanderBench.old.exe"
