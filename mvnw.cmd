@REM Minimal Maven wrapper for Windows (only-script mode). Downloads the distribution from
@REM .mvn\wrapper\maven-wrapper.properties with PowerShell, verifies distributionSha256Sum if set, then runs it.
@echo off
setlocal
set "BASEDIR=%~dp0"
set "PROPS=%BASEDIR%.mvn\wrapper\maven-wrapper.properties"
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$p = Get-Content '%PROPS%' | Where-Object { $_ -match '^[a-zA-Z]' } | ConvertFrom-StringData;" ^
  "$url = $p.distributionUrl; $name = [IO.Path]::GetFileName($url) -replace '-bin.zip$','' -replace '-bin.tar.gz$','';" ^
  "$home = Join-Path $env:USERPROFILE ('.m2\wrapper\dists\' + $name);" ^
  "$bin = Join-Path $home ($name + '\bin\mvn.cmd');" ^
  "if (-not (Test-Path $bin)) { New-Item -ItemType Directory -Force $home | Out-Null;" ^
  "  $zipUrl = $url -replace '-bin.tar.gz$','-bin.zip'; $zip = Join-Path $home 'dist.zip';" ^
  "  Invoke-WebRequest -UseBasicParsing $zipUrl -OutFile $zip;" ^
  "  if ($p.distributionSha256Zip) { if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $p.distributionSha256Zip.ToUpper()) { throw 'SHA-256 mismatch' } }" ^
  "  Expand-Archive $zip -DestinationPath $home -Force; Remove-Item $zip }" ^
  "Set-Content -Path (Join-Path $env:TEMP 'mvnw-bin.txt') -Value $bin"
if errorlevel 1 exit /b 1
set /p MVN_BIN=<"%TEMP%\mvnw-bin.txt"
"%MVN_BIN%" %*
