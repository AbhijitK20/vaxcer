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

    # Directory.Move renames the whole directory or fails. Move-Item can move only some files when one is in use.
    if (Test-Path "$root\cli") { [IO.Directory]::Move("$root\cli", "$tmp\old") }
    [IO.Directory]::Move("$tmp\vaxcer", "$root\cli")
  } finally {
    # Restore the old version if the new one is not in place.
    if ((Test-Path "$tmp\old") -and -not (Test-Path "$root\cli")) {
      [IO.Directory]::Move("$tmp\old", "$root\cli")
    }
    Remove-Item -Recurse -Force $tmp
  }

  $bin = "$root\cli\bin"
  # Edit the registry value directly. [Environment] expands references such as %JAVA_HOME% in the user PATH.
  $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey('Environment', $true)
  try {
    $path = $key.GetValue('Path', '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
    if (($path -split ';') -notcontains $bin) {
      $kind = [Microsoft.Win32.RegistryValueKind]::ExpandString
      if ($key.GetValueNames() -contains 'Path') { $kind = $key.GetValueKind('Path') }
      $newPath = if ($path) { $path.TrimEnd(';') + ";$bin" } else { $bin }
      $key.SetValue('Path', $newPath, $kind)
      # Registry edits do not notify running programs. Removing an unused variable sends the notification.
      [Environment]::SetEnvironmentVariable('VAXCER_INSTALL_REFRESH', $null, 'User')
    }
  } finally {
    $key.Close()
  }
  Write-Host "Installed vaxcer to $bin. Open a new terminal to use it."
  if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    Write-Host 'Install JDK 25 before you run vaxcer.'
  }
}
