$ErrorActionPreference = 'Continue'
$adb = 'D:\program\platform-tools\adb.exe'
$s = '10AD8M1F3H00220'
function AdbRun([string[]]$a, [int]$sec) {
    $p = Start-Process -FilePath $adb -ArgumentList $a -NoNewWindow -PassThru -RedirectStandardOutput "$env:TEMP\arm_out.txt" -RedirectStandardError "$env:TEMP\arm_err.txt"
    if (-not $p.WaitForExit($sec * 1000)) { try { $p.Kill() } catch {}; return 'TIMEOUT' }
    $o = Get-Content "$env:TEMP\arm_out.txt" -Raw
    if ($o) { return $o.Trim() }
    return ''
}
'== arm64 device =='
'abi: ' + (AdbRun @('-s', $s, 'shell', 'getprop', 'ro.product.cpu.abi') 30)
'android: ' + (AdbRun @('-s', $s, 'shell', 'getprop', 'ro.build.version.release') 30)
'model: ' + (AdbRun @('-s', $s, 'shell', 'getprop', 'ro.product.model') 30)
'== suite =='
$a = @('-s', $s, 'shell', 'am', 'instrument', '-w', '-e', 'class', 'com.anchornotes.app.HtmlTest,com.anchornotes.app.OcrTest,com.anchornotes.app.ShareTextTest,com.anchornotes.app.FrameCropsTest,com.anchornotes.app.OcrHtmlTest,com.anchornotes.app.TermBankTest,com.anchornotes.app.ConfidenceTest,com.anchornotes.app.LatexInlineTest,com.anchornotes.app.NoteTaskStateTest,com.anchornotes.app.BannedTest,com.anchornotes.app.BoardTest,com.anchornotes.app.TextDiffTest,com.anchornotes.app.NoteTest,com.anchornotes.app.SubtitleRenderTest,com.anchornotes.app.CloudAsrEngineTest,com.anchornotes.app.AudioResamplerTest,com.anchornotes.app.ImageDiagTest,com.anchornotes.app.WebPageTest,com.anchornotes.app.NoteImagesTest', '-e', 'timeout_msec', '120000', 'com.anchornotes.app.test/androidx.test.runner.AndroidJUnitRunner')
AdbRun $a 1500
'== done =='
