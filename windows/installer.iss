; Installer OurVid untuk Windows (Inno Setup 6)
; Dipasang per pengguna (tanpa izin admin), supaya yt-dlp bisa memperbarui dirinya sendiri.

#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif

[Setup]
AppId={{6B0E2C1D-4F7A-4E55-9C3B-0F5D6A8E2B71}
AppName=OurVid
AppVersion={#AppVersion}
AppPublisher=Offiziell Ned
DefaultDirName={localappdata}\Programs\OurVid
DefaultGroupName=OurVid
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\out
OutputBaseFilename=OurVid-Setup-{#AppVersion}
SetupIconFile=ourvid.ico
UninstallDisplayIcon={app}\OurVid.exe
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Buat ikon di Desktop"; GroupDescription: "Pintasan:"

[Files]
Source: "dist\OurVid\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\OurVid"; Filename: "{app}\OurVid.exe"
Name: "{autodesktop}\OurVid"; Filename: "{app}\OurVid.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\OurVid.exe"; Description: "Buka OurVid sekarang"; Flags: nowait postinstall skipifsilent
