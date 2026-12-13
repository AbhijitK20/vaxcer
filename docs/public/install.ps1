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

    # Replace the old version only after the download and extraction succeed.
    if (Test-Path "$root\cli") { Remove-Item -Recurse -Force "$root\cli" }
    Move-Item "$tmp\vaxcer" "$root\cli"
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
