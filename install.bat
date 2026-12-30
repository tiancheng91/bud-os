@echo off
setlocal
set "BUD_CHANNEL=release"
if /i "%~1"=="test" set "BUD_CHANNEL=test"
if not "%~1"=="" if /i not "%~1"=="test" if /i not "%~1"=="release" (
  echo Usage: install.bat [release^|test]
  pause
  exit /b 1
)
echo BudOS - Downloading the latest installer from cdn.appsvc.net...
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -Command ^
  "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue';" ^
  "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12;" ^
  "$url='https://cdn.appsvc.net/apk/bud-os/install.ps1'; $stamp=[DateTime]::UtcNow.Ticks;" ^
  "$dir=Join-Path ([IO.Path]::GetTempPath()) ('BudOS-'+[guid]::NewGuid()); $rc=1;" ^
  "try {" ^
  "  New-Item -ItemType Directory -Path $dir | Out-Null; $file=Join-Path $dir 'install.ps1';" ^
  "  Invoke-WebRequest -UseBasicParsing -MaximumRedirection 0 -TimeoutSec 45 -Uri ($url+'.sha256?t='+$stamp) -OutFile ($file+'.sha256'); $hash=(Get-Content -Raw -LiteralPath ($file+'.sha256')).Trim();" ^
  "  if ($hash -notmatch '^[0-9a-f]{64}$') {throw 'Invalid installer checksum. Please retry.'};" ^
  "  Invoke-WebRequest -UseBasicParsing -MaximumRedirection 0 -TimeoutSec 60 -Uri ($url+'?v='+$hash) -OutFile $file;" ^
  "  if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $hash) {throw 'Installer checksum mismatch. Please retry.'};" ^
  "  & $file $env:BUD_CHANNEL; $rc=$LASTEXITCODE;" ^
  "} catch { Write-Host $_ -ForegroundColor Red } finally { Remove-Item -LiteralPath $dir -Recurse -Force -ErrorAction SilentlyContinue }; exit $rc"
set "rc=%errorlevel%"
pause
exit /b %rc%
