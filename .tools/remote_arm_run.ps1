$ErrorActionPreference = 'Continue'
$adb = 'D:\program\platform-tools\adb.exe'
$s = '10AD8M1F3H00220'
$dir = 'D:\program\anchor-notes'
function AdbRun([string[]]$a, [int]$sec) {
    $p = Start-Process -FilePath $adb -ArgumentList $a -NoNewWindow -PassThru -RedirectStandardOutput "$env:TEMP\arm_out.txt" -RedirectStandardError "$env:TEMP\arm_err.txt"
    if (-not $p.WaitForExit($sec * 1000)) { try { $p.Kill() } catch {}; return 'TIMEOUT' }
    $o = Get-Content "$env:TEMP\arm_out.txt" -Raw
    if ($o) { return $o.Trim() }
    return ''
}
function InstallApk([string]$apk, [string]$tag) {
    $dst = '/data/local/tmp/' + $tag + '.apk'
    AdbRun @('-s', $s, 'push', $apk, $dst) 900 | Out-Null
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
            AdbRun @('-s', $s, 'shell', 'uiautomator', 'dump', '--compressed', '/sdcard/ui_t.xml') 45 | Out-Null
            AdbRun @('-s', $s, 'pull', '/sdcard/ui_t.xml', ($dir + '\ui_t.xml')) 60 | Out-Null
            $xml = ''
            if (Test-Path ($dir + '\ui_t.xml')) { $xml = Get-Content ($dir + '\ui_t.xml') -Raw }
            if ($xml -match 'button1') { AdbRun @('-s', $s, 'shell', 'input', 'tap', '630', '2643') 20 | Out-Null }
        }
    }
    $out = Receive-Job $job -ErrorAction SilentlyContinue
    Remove-Job $job -Force
    AdbRun @('-s', $s, 'shell', 'rm', '-f', $dst) 60
    return ($out -join ' ')
}
'== arm64 device =='
'abi: ' + (AdbRun @('-s', $s, 'shell', 'getprop', 'ro.product.cpu.abi') 30)
'android: ' + (AdbRun @('-s', $s, 'shell', 'getprop', 'ro.build.version.release') 30)
'model: ' + (AdbRun @('-s', $s, 'shell', 'getprop', 'ro.product.model') 30)
'== install app =='
'app: ' + (InstallApk 'D:\program\anchor-notes\anchor-notes-0.1.2-debug.apk' 'aapp')
'== install test apk =='
'test: ' + (InstallApk 'D:\program\anchor-notes\app-debug-androidTest.apk' 'atest')
'== suite on arm64 =='
$a = @('-s', $s, 'shell', 'am', 'instrument', '-w', '-e', 'class', 'com.anchornotes.app.HtmlTest,com.anchornotes.app.OcrTest,com.anchornotes.app.ShareTextTest,com.anchornotes.app.FrameCropsTest,com.anchornotes.app.OcrHtmlTest,com.anchornotes.app.TermBankTest,com.anchornotes.app.ConfidenceTest,com.anchornotes.app.LatexInlineTest,com.anchornotes.app.NoteTaskStateTest,com.anchornotes.app.BannedTest,com.anchornotes.app.BoardTest,com.anchornotes.app.TextDiffTest,com.anchornotes.app.NoteTest,com.anchornotes.app.SubtitleRenderTest,com.anchornotes.app.CloudAsrEngineTest,com.anchornotes.app.AudioResamplerTest,com.anchornotes.app.ImageDiagTest,com.anchornotes.app.WebPageTest,com.anchornotes.app.NoteImagesTest', '-e', 'timeout_msec', '120000', 'com.anchornotes.app.test/androidx.test.runner.AndroidJUnitRunner')
AdbRun $a 1500
'== done =='
