$ErrorActionPreference = 'Continue'
$adb = 'D:\program\platform-tools\adb.exe'
'== adb devices =='
& $adb devices -l
'== usb android devices =='
Get-CimInstance Win32_PnPEntity | Where-Object { $_.Name -like '*ADB*' -or $_.Name -like '*Android*' } | Select-Object -Property Name, Status | Format-Table -AutoSize
'== done =='