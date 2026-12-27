#!/usr/bin/env pwsh
# Packages sideloaded Cevlon Windows app images into:
#   <ExeName>-windows-x64-portable.zip  / <ExeName>-windows-arm64-portable.zip
#   <ExeName>-windows-x64.exe           (Inno Setup 6 machine-wide admin installer)
#
# Usage:
#   desktop/app/packaging/windows/build-installer.ps1 -X64AppDir <image> [-Arm64AppDir <image>] -Version <X.Y.Z> [-OutputDir <dir>]
#   desktop/app/packaging/windows/build-installer.ps1 ... -EmitScriptOnly
#
# Silent install / upgrade / uninstall (Inno Setup 6):
#   Cevlon-windows-x64.exe /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /NORUN=1
#   unins000.exe /VERYSILENT /SUPPRESSMSGBOXES /NORESTART

param(
    [string]$X64AppDir,
    [string]$Arm64AppDir,
    [Parameter(Mandatory)][string]$Version,
    [string]$OutputDir = ".",
    [switch]$EmitScriptOnly
)

function Get-AppIdentity {
    $IdentityPath = Join-Path (Resolve-Path (Join-Path $PSScriptRoot "..\..\..\..")).Path "app-identity.json"
    $DisplayName = "Cevlon"
    $ExePrefix = "Cevlon"
    $UriScheme = "cevlon"
    if (Test-Path -LiteralPath $IdentityPath -PathType Leaf) {
        $Ident = Get-Content -LiteralPath $IdentityPath -Raw | ConvertFrom-Json
        if ($Ident.displayName) { $DisplayName = [string]$Ident.displayName }
        if ($Ident.exeName) { $ExePrefix = [string]$Ident.exeName }
        if ($Ident.uriScheme) { $UriScheme = [string]$Ident.uriScheme }
    }
    return @{ DisplayName = $DisplayName; ExePrefix = $ExePrefix; UriScheme = $UriScheme }
}

function New-InnoSetupScript {
    param(
        [Parameter(Mandatory)][string]$Version,
        [Parameter(Mandatory)][System.Collections.Specialized.OrderedDictionary]$AppDirs,
        [string]$SetupIconFile = ""
    )

    $Id = Get-AppIdentity
    $DisplayName = $Id.DisplayName
    $ExePrefix = $Id.ExePrefix
    $UriScheme = $Id.UriScheme

    # Unique stable GUID for uninstall/upgrade tracking.
    $AppGuid = '8f3c6b21-4a92-4d17-b84e-29d7f51c04ab'
    $SetupIconLine = if ($SetupIconFile -and (Test-Path -LiteralPath $SetupIconFile -PathType Leaf)) {
        "SetupIconFile=$SetupIconFile"
    } else {
        "; SetupIconFile not present"
    }

    if ($AppDirs.Count -eq 2) {
        $ArchAllowed = 'x64compatible arm64'
        $OutputBase = "$ExePrefix-windows-installer"
        $FilesSection = @"
Source: "$($AppDirs['x64'])\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs; Check: IsX64
Source: "$($AppDirs['arm64'])\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs solidbreak; Check: IsArm64
"@
    } elseif ($AppDirs.Contains('x64')) {
        $ArchAllowed = 'x64compatible'
        $OutputBase = "$ExePrefix-windows-x64"
        $FilesSection = "Source: ""$($AppDirs['x64'])\*""; DestDir: ""{app}""; Flags: ignoreversion recursesubdirs createallsubdirs"
    } else {
        $ArchAllowed = 'arm64'
        $OutputBase = "$ExePrefix-windows-arm64"
        $FilesSection = "Source: ""$($AppDirs['arm64'])\*""; DestDir: ""{app}""; Flags: ignoreversion recursesubdirs createallsubdirs"
    }

    return @"
#define Name "$DisplayName"
#define Version "$Version"
#define Publisher "FaserF"
#define ExePrefix "$ExePrefix"
#define ExeName "$ExePrefix.exe"
#define CtlExeName "${ExePrefix}Ctl.exe"
#define ServiceExeName "${ExePrefix}Service.exe"
#define ServiceName "${ExePrefix}Service"
#define TaskName "${ExePrefix}Autostart"
#define UriScheme "$UriScheme"
#define SharedDataDir "C:\ProgramData\FaserF\$ExePrefix"

[Setup]
AppId={{$AppGuid}
AppName={#Name}
AppVersion={#Version}
VersionInfoVersion={#Version}
AppPublisher={#Publisher}
DefaultDirName={autopf}\{#Name}
DefaultGroupName={#Name}
AllowNoIcons=yes
OutputBaseFilename=$OutputBase
$SetupIconLine
UninstallDisplayIcon={app}\{#ExeName}
Compression=lzma
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=admin
CloseApplications=yes
RestartApplications=no
UsePreviousTasks=no
ArchitecturesAllowed=$ArchAllowed
ArchitecturesInstallIn64BitMode=$ArchAllowed

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "autostart"; Description: "Install {#Name} Background Service (pre-login) & elevated logon autostart"; GroupDescription: "Windows Integration:"
Name: "firewall"; Description: "Allow Phone Link, Companion & MCP ports in Windows Firewall (TCP 8765/8766/8000, UDP 5353)"; GroupDescription: "Windows Integration:"

[InstallDelete]
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
$FilesSection

[Registry]
Root: HKLM; Subkey: "Software\Classes\{#UriScheme}"; ValueType: string; ValueName: ""; ValueData: "URL:{#Name}"; Flags: uninsdeletekey
Root: HKLM; Subkey: "Software\Classes\{#UriScheme}"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKLM; Subkey: "Software\Classes\{#UriScheme}\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"",0"
Root: HKLM; Subkey: "Software\Classes\{#UriScheme}\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"" --data-dir ""{#SharedDataDir}"" ""%1"""
Root: HKLM; Subkey: "Software\Classes\faserf-app"; ValueType: string; ValueName: ""; ValueData: "URL:{#Name}"; Flags: uninsdeletekey
Root: HKLM; Subkey: "Software\Classes\faserf-app"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKLM; Subkey: "Software\Classes\faserf-app\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"",0"
Root: HKLM; Subkey: "Software\Classes\faserf-app\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"" --data-dir ""{#SharedDataDir}"" ""%1"""

[Icons]
Name: "{group}\{#Name}"; Filename: "{app}\{#ExeName}"; Parameters: "--data-dir ""{#SharedDataDir}"""; AppUserModelID: "FaserF.{#ExePrefix}"
Name: "{group}\{cm:UninstallProgram,{#Name}}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#Name}"; Filename: "{app}\{#ExeName}"; Parameters: "--data-dir ""{#SharedDataDir}"""; Tasks: desktopicon

[Run]
Filename: "cmd.exe"; Parameters: "/c mkdir ""{#SharedDataDir}"" 2>nul & icacls ""{#SharedDataDir}"" /grant ""*S-1-5-18:(OI)(CI)F"" ""*S-1-5-32-544:(OI)(CI)F"" ""*S-1-5-32-545:(OI)(CI)M"" /T /C"; Flags: runhidden waituntilterminated
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""SmartHomeLauncher Companion 8765"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""SmartHomeLauncher PhoneLink 8766"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""SmartHomeLauncher mDNS 5353"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} Companion 8765"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} PhoneLink 8766"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} MCP 8000"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} mDNS 5353"""; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""{#Name} Companion 8765"" dir=in action=allow protocol=TCP localport=8765 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""{#Name} PhoneLink 8766"" dir=in action=allow protocol=TCP localport=8766 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""{#Name} MCP 8000"" dir=in action=allow protocol=TCP localport=8000 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""{#Name} mDNS 5353"" dir=in action=allow protocol=UDP localport=5353 profile=private,domain"; Flags: runhidden waituntilterminated; Tasks: firewall
Filename: "sc.exe"; Parameters: "stop {#ServiceName}"; Flags: runhidden waituntilterminated; Tasks: autostart; Check: ServiceFileExists
Filename: "sc.exe"; Parameters: "delete {#ServiceName}"; Flags: runhidden waituntilterminated; Tasks: autostart; Check: ServiceFileExists
Filename: "sc.exe"; Parameters: "create {#ServiceName} binPath= ""\""{app}\{#ServiceExeName}\"" --data-dir \""{#SharedDataDir}\"""" start= auto DisplayName= ""{#Name} Background Service"""; Flags: runhidden waituntilterminated; Tasks: autostart; Check: ServiceFileExists
Filename: "sc.exe"; Parameters: "failure {#ServiceName} reset= 86400 actions= restart/5000/restart/15000/restart/30000"; Flags: runhidden waituntilterminated; Tasks: autostart; Check: ServiceFileExists
Filename: "sc.exe"; Parameters: "start {#ServiceName}"; Flags: runhidden waituntilterminated; Tasks: autostart; Check: ServiceFileExists
Filename: "schtasks.exe"; Parameters: "/Create /F /TN ""{#TaskName}"" /SC ONLOGON /RL HIGHEST /TR ""\""{app}\{#ExeName}\"" --minimized --data-dir \""{#SharedDataDir}\"""""; Flags: runhidden waituntilterminated; Tasks: autostart
Filename: "{app}\{#ExeName}"; Parameters: "--data-dir ""{#SharedDataDir}"""; Description: "{cm:LaunchProgram,{#Name}}"; Flags: nowait postinstall; Check: not IsNoRun

[UninstallRun]
Filename: "sc.exe"; Parameters: "stop {#ServiceName}"; Flags: runhidden waituntilterminated; RunOnceId: "StopService"
Filename: "sc.exe"; Parameters: "delete {#ServiceName}"; Flags: runhidden waituntilterminated; RunOnceId: "DeleteService"
Filename: "schtasks.exe"; Parameters: "/Delete /F /TN ""{#TaskName}"""; Flags: runhidden waituntilterminated; RunOnceId: "DeleteAutostartTask"
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} Companion 8765"""; Flags: runhidden waituntilterminated; RunOnceId: "DelFw8765"
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} PhoneLink 8766"""; Flags: runhidden waituntilterminated; RunOnceId: "DelFw8766"
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} MCP 8000"""; Flags: runhidden waituntilterminated; RunOnceId: "DelFw8000"
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""{#Name} mDNS 5353"""; Flags: runhidden waituntilterminated; RunOnceId: "DelFw5353"

[Code]
const
  UninstallSubkey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{$AppGuid}_is1';
  LegacyHermesSubkey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{8D4F51D2-9072-4E2A-9D2B-411F5B789A1C}_is1';
  LegacyProtocolSubkey = 'Software\Classes\faserf-app';

procedure StopExistingService;
var
  ResultCode: Integer;
begin
  Exec('sc.exe', 'stop {#ServiceName}', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  Sleep(500);
end;

procedure UninstallLegacyUserInstalls;
var
  UninstallPath, PreviousGroup: String;
  ResultCode: Integer;
begin
  RegDeleteValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'HermesSuperApp');
  RegDeleteValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'SmartHomeLauncher');
  if RegQueryStringValue(HKCU, LegacyHermesSubkey, 'QuietUninstallString', UninstallPath) or
     RegQueryStringValue(HKCU, LegacyHermesSubkey, 'UninstallString', UninstallPath) or
     RegQueryStringValue(HKLM, LegacyHermesSubkey, 'QuietUninstallString', UninstallPath) or
     RegQueryStringValue(HKLM, LegacyHermesSubkey, 'UninstallString', UninstallPath) then
  begin
    UninstallPath := RemoveQuotes(UninstallPath);
    if FileExists(UninstallPath) then
      Exec(UninstallPath, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  end;
  if RegQueryStringValue(HKCU, UninstallSubkey, 'QuietUninstallString', UninstallPath) or
     RegQueryStringValue(HKCU, UninstallSubkey, 'UninstallString', UninstallPath) then
  begin
    UninstallPath := RemoveQuotes(UninstallPath);
    if FileExists(UninstallPath) and (Pos(Uppercase(ExpandConstant('{app}')), Uppercase(UninstallPath)) = 0) then
      Exec(UninstallPath, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
    if not RegQueryStringValue(HKCU, UninstallSubkey, 'Inno Setup: Icon Group', PreviousGroup) then
      PreviousGroup := '';
    RegDeleteKeyIncludingSubkeys(HKCU, UninstallSubkey);
    RegDeleteKeyIncludingSubkeys(HKCU, LegacyProtocolSubkey);
    RegDeleteKeyIncludingSubkeys(HKCU, 'Software\Classes\{#UriScheme}');
    if PreviousGroup <> '' then
      DelTree(ExpandConstant('{userprograms}') + '\' + PreviousGroup, True, True, True);
  end;
end;

function ServiceFileExists: Boolean;
begin
  Result := FileExists(ExpandConstant('{app}\{#ServiceExeName}'));
end;

function IsNoRun: Boolean;
begin
  Result := ExpandConstant('{param:NORUN|0}') = '1';
end;

function IsX64: Boolean;
begin
  Result := not IsArm64;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  StopExistingService;
  Result := '';
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
    UninstallLegacyUserInstalls;
end;
"@
}

function Find-Tool {
    param(
        [Parameter(Mandatory)][string]$Command,
        [Parameter(Mandatory)][string[]]$Paths,
        [Parameter(Mandatory)][string]$ChocoPackage
    )

    $Found = Get-Command $Command -ErrorAction SilentlyContinue
    if ($Found) { return $Found.Source }
    foreach ($Path in $Paths) {
        if (Test-Path -LiteralPath $Path -PathType Leaf) { return $Path }
    }
    if (-not (Get-Command choco -ErrorAction SilentlyContinue)) {
        throw "$Command not found in PATH or at $($Paths -join ', '), and Chocolatey is unavailable for $ChocoPackage"
    }
    Invoke-Tool -Tool "choco" -Arguments @("install", $ChocoPackage, "-y")
    foreach ($Path in $Paths) {
        if (Test-Path -LiteralPath $Path -PathType Leaf) { return $Path }
    }
    throw "$ChocoPackage installed, but $Command is not at $($Paths -join ', ')"
}

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$DesktopRoot = (Resolve-Path (Join-Path $ScriptDir "..\..")).Path
. (Join-Path $ScriptDir "app-image.ps1")

if ($Version -notmatch '^\d+\.\d+\.\d+$') {
    throw "Version must be major.minor.patch; got '$Version'"
}
$AppDirs = [ordered]@{}
if ($X64AppDir) { $AppDirs["x64"] = (Resolve-Path -LiteralPath $X64AppDir).Path }
if ($Arm64AppDir) { $AppDirs["arm64"] = (Resolve-Path -LiteralPath $Arm64AppDir).Path }
if ($AppDirs.Count -eq 0) {
    throw "Pass -X64AppDir and/or -Arm64AppDir"
}

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$ResolvedOutput = (Resolve-Path $OutputDir).Path
$SetupScript = Join-Path $ResolvedOutput "setup.iss"
$Utf8Bom = New-Object System.Text.UTF8Encoding($true)

$Identity = Get-AppIdentity
$ExePrefix = $Identity.ExePrefix
$SetupIcon = Join-Path $DesktopRoot "icons\$ExePrefix.ico"

if ($EmitScriptOnly) {
    [System.IO.File]::WriteAllText($SetupScript, (New-InnoSetupScript -Version $Version -AppDirs $AppDirs -SetupIconFile $SetupIcon), $Utf8Bom)
    Write-Host "Created: $SetupScript" -ForegroundColor Green
    exit 0
}

foreach ($Architecture in $AppDirs.Keys) {
    Assert-AppImage -AppDir $AppDirs[$Architecture] -Architecture $Architecture -Flavor SIDELOADED -Version $Version -DesktopRoot $DesktopRoot
}

$Iscc = Find-Tool -Command "ISCC" -Paths @(
    "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
    (Join-Path $env:LOCALAPPDATA "Programs\Inno Setup 6\ISCC.exe")
) -ChocoPackage "innosetup"

foreach ($Architecture in $AppDirs.Keys) {
    $PortableZip = Join-Path $ResolvedOutput "$ExePrefix-windows-$Architecture-portable.zip"
    if (Test-Path -LiteralPath $PortableZip) { Remove-Item -LiteralPath $PortableZip -Force }
    Compress-Archive -Path (Join-Path $AppDirs[$Architecture] "*") -DestinationPath $PortableZip -CompressionLevel Optimal
    Write-Host "Created: $PortableZip" -ForegroundColor Green
}

[System.IO.File]::WriteAllText($SetupScript, (New-InnoSetupScript -Version $Version -AppDirs $AppDirs -SetupIconFile $SetupIcon), $Utf8Bom)
Invoke-Tool -Tool $Iscc -Arguments @("/Q", "/O$ResolvedOutput", $SetupScript)
Remove-Item -LiteralPath $SetupScript -Force
Write-Host "Created installer in $ResolvedOutput ($($AppDirs.Keys -join ', '))" -ForegroundColor Green
