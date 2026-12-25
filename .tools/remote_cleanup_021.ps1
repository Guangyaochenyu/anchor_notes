$ErrorActionPreference = 'Continue'
$adb = 'D:\program\platform-tools\adb.exe'
$s = '10AD8M1F3H00220'
function AdbRun([string[]]$a, [int]$sec) {
    $p = Start-Process -FilePath $adb -ArgumentList $a -NoNewWindow -PassThru -RedirectStandardOutput "$env:TEMP\ao.txt" -RedirectStandardError "$env:TEMP\ae.txt"
    if (-not $p.WaitForExit($sec * 1000)) { try { $p.Kill() } catch {}; return 'TIMEOUT' }
    $o = Get-Content "$env:TEMP\ao.txt" -Raw
    if ($o) { return $o.Trim() }
    return ''
}
'== stop app =='
AdbRun @('-s', $s, 'shell', 'am', 'force-stop', 'com.anchornotes.app') 30 | Out-Null
'== clean test leftovers =='
AdbRun @('-s', $s, 'shell', 'run-as', 'com.anchornotes.app', 'rm', '-f', 'files/notes/8534a08707c67447.state') 60
AdbRun @('-s', $s, 'shell', 'run-as', 'com.anchornotes.app', 'rm', '-rf', 'files/exports') 60
'== notes dir =='
AdbRun @('-s', $s, 'shell', 'run-as', 'com.anchornotes.app', 'ls', '-l', 'files/notes') 60
'== app running? =='
AdbRun @('-s', $s, 'shell', 'pidof', 'com.anchornotes.app') 30
'== done =='