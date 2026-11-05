param([Parameter(Mandatory=$true)][string]$Version)
$ErrorActionPreference = 'Stop'
if ($Version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid package version' }
$root = Split-Path -Parent $PSScriptRoot
$app = Join-Path $root 'android/desktop/build/compose/binaries/main/app/KVN by Uncle Misha'
$dest = Join-Path $root 'android/desktop/build/compose/binaries/main/msi'
$resources = Join-Path $root 'android/desktop/installer-ru'
if (!(Test-Path -LiteralPath "$app/KVN by Uncle Misha.exe")) { throw 'Application image is missing' }
New-Item -ItemType Directory -Path $dest -Force | Out-Null
& "$env:JAVA_HOME/bin/jpackage.exe" --type msi --app-image $app --dest $dest --name 'KVN by Uncle Misha' --app-version $Version --vendor 'Mikhail Manin' --win-menu --win-shortcut --win-dir-chooser --win-upgrade-uuid 'c93297b6-fdec-46c2-abc2-75e3701271be' --resource-dir $resources --verbose
if ($LASTEXITCODE -ne 0) { throw 'Russian MSI packaging failed' }
$msi = Get-ChildItem -LiteralPath $dest -Filter '*.msi' | Where-Object Name -like "*-$Version.msi" | Select-Object -First 1
if (!$msi) { throw 'MSI is missing' }
$installer = New-Object -ComObject WindowsInstaller.Installer
$db = $installer.OpenDatabase($msi.FullName, 0)
$view = $db.OpenView("SELECT Value FROM Property WHERE Property = 'ProductLanguage'")
$view.Execute()
if ($view.Fetch().StringData(1) -ne '1049') { throw 'MSI language is not Russian' }
$view.Close()
[System.Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) | Out-Null
[System.Runtime.InteropServices.Marshal]::FinalReleaseComObject($db) | Out-Null
[System.Runtime.InteropServices.Marshal]::FinalReleaseComObject($installer) | Out-Null
$view = $null; $db = $null; $installer = $null
[GC]::Collect(); [GC]::WaitForPendingFinalizers()
Write-Host 'Russian MSI verified: ProductLanguage=1049, stable upgrade identity.'

Rename-Item -LiteralPath $msi.FullName -NewName 'KVNUncleMisha.msi'
