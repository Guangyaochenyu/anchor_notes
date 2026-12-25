$ErrorActionPreference = 'Continue'
$adb = 'D:\program\platform-tools\adb.exe'
$s = '10AD8M1F3H00220'
$dir = 'D:\program\anchor-notes'
function AdbRun([string[]]$a, [int]$sec) {
    $p = Start-Process -FilePath $adb -ArgumentList $a -NoNewWindow -PassThru -RedirectStandardOutput "$env:TEMP\ao.txt" -RedirectStandardError "$env:TEMP\ae.txt"
    if (-not $p.WaitForExit($sec * 1000)) { try { $p.Kill() } catch {}; return 'TIMEOUT' }
    $o = Get-Content "$env:TEMP\ao.txt" -Raw
    if ($o) { return $o.Trim() }
    return ''
}
function Grab([string]$tag) {
    AdbRun @('-s', $s, 'shell', 'screencap', '-p', ('/sdcard/' + $tag + '.png')) 60 | Out-Null
    AdbRun @('-s', $s, 'pull', ('/sdcard/' + $tag + '.png'), ($dir + '\' + $tag + '.png')) 120 | Out-Null
    AdbRun @('-s', $s, 'shell', 'uiautomator', 'dump', '--compressed', ('/sdcard/' + $tag + '.xml')) 60 | Out-Null
    AdbRun @('-s', $s, 'pull', ('/sdcard/' + $tag + '.xml'), ($dir + '\' + $tag + '.xml')) 120 | Out-Null
}
'== launch =='
AdbRun @('-s', $s, 'shell', 'am', 'force-stop', 'com.anchornotes.app') 30 | Out-Null
AdbRun @('-s', $s, 'shell', 'am', 'start', '-n', 'com.anchornotes.app/.MainActivity') 60 | Out-Null
Start-Sleep -Seconds 9
'== note tab =='
AdbRun @('-s', $s, 'shell', 'input', 'tap', '865', '2715') 30 | Out-Null
Start-Sleep -Seconds 3
Grab 'v21i_note'
'== tap replay =='
AdbRun @('-s', $s, 'shell', 'input', 'tap', '834', '1154') 30 | Out-Null
Start-Sleep -Seconds 3
Grab 'v21i_replay'
'== stop =='
AdbRun @('-s', $s, 'shell', 'input', 'tap', '834', '1154') 30 | Out-Null
Start-Sleep -Seconds 2
Grab 'v21i_stopped'
'== done =='