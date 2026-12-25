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
'== push =='
$dst = '/data/local/tmp/anchor021.apk'
AdbRun @('-s', $s, 'push', 'D:\Desktop\anchor-notes-0.2.1-debug.apk', $dst) 900
$job = Start-Job -ScriptBlock {
    param($adbPath, $serial, $target)
    & $adbPath -s $serial shell pm install -r $target
} -ArgumentList $adb, $s, $dst
for ($i = 0; $i -le 30; $i++) {
    Start-Sleep -Seconds 4
    $state = (Get-Job -Id $job.Id).State
    if ($state -eq 'Completed' -or $state -eq 'Failed') { break }
    $focus = (AdbRun @('-s', $s, 'shell', 'dumpsys', 'window') 20)
    $focus = ($focus -split "`n" | Select-String -Pattern 'mCurrentFocus' | Select-Object -First 1)
    if ($focus -and ($focus -join ' ') -match 'packageinstaller') {
        AdbRun @('-s', $s, 'shell', 'uiautomator', 'dump', '--compressed', '/sdcard/ui21.xml') 45 | Out-Null
        AdbRun @('-s', $s, 'pull', '/sdcard/ui21.xml', ($dir + '\ui21.xml')) 60 | Out-Null
        $xml = ''
        if (Test-Path ($dir + '\ui21.xml')) { $xml = Get-Content ($dir + '\ui21.xml') -Raw }
        if ($xml -match 'button1') { AdbRun @('-s', $s, 'shell', 'input', 'tap', '630', '2643') 20 | Out-Null }
    }
}
$out = Receive-Job $job -ErrorAction SilentlyContinue
Remove-Job $job -Force
'install: ' + ($out -join ' ')
AdbRun @('-s', $s, 'shell', 'rm', '-f', $dst) 60
'== version =='
AdbRun @('-s', $s, 'shell', 'dumpsys', 'package', 'com.anchornotes.app') 60 | Select-String -Pattern 'versionName|versionCode' | Select-Object -First 2
'== done =='