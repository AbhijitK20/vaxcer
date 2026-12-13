# Installs the latest vaxcer CLI. Run the script again to update.
& {
  $ErrorActionPreference = 'Stop'
  $ProgressPreference = 'SilentlyContinue'
  $url = 'https://vaxcer.github.io/vaxcer/cli/vaxcer.zip'
  $root = Join-Path $env:LOCALAPPDATA 'vaxcer'
  $tmp = Join-Path $root ([guid]::NewGuid())

  New-Item -ItemType Directory -Force $tmp | Out-Null
  try {
    Invoke-WebRequest -UseBasicParsing $url -OutFile "$tmp\vaxcer.zip"
    Expand-Archive "$tmp\vaxcer.zip" $tmp

    # Move the old version instead of deleting it. A file in use then stops the update before any file is lost.
    if (Test-Path "$root\cli") { Move-Item "$root\cli" "$tmp\old" }
    try {
      Move-Item "$tmp\vaxcer" "$root\cli"
    } catch {
      if (Test-Path "$tmp\old") { Move-Item "$tmp\old" "$root\cli" }
      throw
    }
  } finally {
    Remove-Item -Recurse -Force $tmp
  }

  $bin = "$root\cli\bin"
  $path = [Environment]::GetEnvironmentVariable('Path', 'User')
  $entries = @("$path" -split ';' | Where-Object { $_ })
  if ($entries -notcontains $bin) {
    [Environment]::SetEnvironmentVariable('Path', (($entries + $bin) -join ';'), 'User')
  }
  Write-Host "Installed vaxcer to $bin. Open a new terminal to use it."
  if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    Write-Host 'Install JDK 25 before you run vaxcer.'
  }
}
