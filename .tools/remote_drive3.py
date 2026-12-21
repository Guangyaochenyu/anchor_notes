#!/usr/bin/env python3
"""这一轮真机复验的驱动：上传 APK → 安装 → 启动取样 → 播放取样 → 停播抓界面 → 拉回截图。

密码仍由 remote_drive.password() 从会话快照里取，经环境变量交给 ssh，不打印、不写文件。
用法：python3 .tools/remote_drive3.py [apk|testapk|install|live|raw|shots|ps1 <脚本> [秒]|all]
"""
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import remote_drive as base

ROOT = base.ROOT
HOST = base.HOST
OPTS = base.OPTS
REMOTE_DIR = 'D:/program/anchor-notes'
STARTUP_SHOTS = 12
PLAY_SHOTS = 4


def env_with_password():
    env = dict(os.environ)
    env['SSHPASS'] = base.password()
    env['SSH_ASKPASS'] = ROOT + '/.tools/askpass.sh'
    env['SSH_ASKPASS_REQUIRE'] = 'force'
    return env


def decode_out(raw):
    # 远端控制台默认 GBK，UTF-8 解不了就按 GBK 再试
    if not raw:
        return ''
    try:
        return raw.decode('utf-8')
    except UnicodeDecodeError:
        return raw.decode('gbk', 'replace')


def run(label, argv, timeout, env):
    print('==', label, '==', flush=True)
    try:
        done = subprocess.run(
            argv, env=env, cwd=ROOT, capture_output=True,
            timeout=timeout, start_new_session=True,
        )
    except subprocess.TimeoutExpired:
        print('超时：', timeout, '秒', flush=True)
        return False
    out = decode_out(done.stdout) if isinstance(done.stdout, bytes) else (done.stdout or '')
    err = decode_out(done.stderr) if isinstance(done.stderr, bytes) else (done.stderr or '')
    print('rc =', done.returncode, flush=True)
    if out.strip():
        print(out[-4000:], flush=True)
    if err.strip():
        print(err[-2000:], flush=True)
    return done.returncode == 0


def main():
    stage = sys.argv[1] if len(sys.argv) > 1 else 'all'
    env = env_with_password()
    os.makedirs(ROOT + '/.tools/shots', exist_ok=True)

    if stage == 'ps1':
        name = sys.argv[2]
        timeout = int(sys.argv[3]) if len(sys.argv) > 3 else 300
        remote = 'D:/program/' + os.path.basename(name)
        if not run('上传 ' + name, ['scp', *OPTS, name, HOST + ':' + remote], 120, env):
            raise SystemExit('上传脚本失败')
        if not run('运行 ' + name,
                   ['ssh', *OPTS, HOST,
                    'powershell -NoProfile -ExecutionPolicy Bypass -File "%s"'
                    % remote.replace('/', '\\')],
                   timeout, env):
            raise SystemExit('运行失败')
        return

    if stage == 'get':
        remote = sys.argv[2]
        local = sys.argv[3]
        if not run('拉回 ' + remote, ['scp', *OPTS, HOST + ':' + remote, local], 300, env):
            raise SystemExit('拉回失败')
        return

    if stage in ('apk', 'all'):
        if not run('apk', ['scp', *OPTS, 'dist/anchor-notes-0.1.1-debug.apk',
                            HOST + ':' + REMOTE_DIR + '/app-debug.apk'], 900, env):
            raise SystemExit('上传 APK 失败')

    if stage in ('testapk', 'all'):
        if not run('上传测试包',
                   ['scp', *OPTS, 'dist/anchor-notes-0.1.1-debug-androidTest.apk',
                    HOST + ':' + REMOTE_DIR + '/app-debug-androidTest.apk'],
                   300, env):
            raise SystemExit('上传测试包失败')

    if stage in ('install', 'all'):
        if not run('上传 remote_install.ps1',
                   ['scp', *OPTS, '.tools/remote_install.ps1', HOST + ':D:/program/install.ps1'],
                   120, env):
            raise SystemExit('上传安装脚本失败')
        if not run('install',
                   ['ssh', *OPTS, HOST,
                    'powershell -NoProfile -ExecutionPolicy Bypass -File "D:\\program\\install.ps1"'],
                   420, env):
            raise SystemExit('安装失败')

    if stage in ('live', 'all'):
        if not run('上传 remote_live3.ps1',
                   ['scp', *OPTS, '.tools/remote_live3.ps1', HOST + ':D:/program/live3.ps1'],
                   120, env):
            raise SystemExit('上传取样脚本失败')
        if not run('live',
                   ['ssh', *OPTS, HOST,
                    'powershell -NoProfile -ExecutionPolicy Bypass -File "D:\\program\\live3.ps1"'],
                   600, env):
            raise SystemExit('取样失败')

    if stage in ('raw', 'all'):
        if not run('上传 remote_live4.ps1',
                   ['scp', *OPTS, '.tools/remote_live4.ps1', HOST + ':D:/program/live4.ps1'],
                   120, env):
            raise SystemExit('上传断网取样脚本失败')
        if not run('raw',
                   ['ssh', *OPTS, HOST,
                    'powershell -NoProfile -ExecutionPolicy Bypass -File "D:\\program\\live4.ps1"'],
                   600, env):
            raise SystemExit('断网取样失败')
        names = [('r%d.png' % i, 'live4-r%d.png' % i) for i in range(4)]
        names += [('r4.xml', 'live4-r4.xml')]
        for remote, local in names:
            run('拉回 ' + remote,
                ['scp', *OPTS, HOST + ':' + REMOTE_DIR + '/' + remote, '.tools/shots/' + local],
                120, env)

    if stage in ('shots', 'all'):
        names = [('s%d.png' % i, 'live3-s%d.png' % i) for i in range(STARTUP_SHOTS)]
        names += [('p%d.png' % i, 'live3-p%d.png' % i) for i in range(PLAY_SHOTS)]
        names += [('u0.xml', 'live3-u0.xml'), ('u1.xml', 'live3-u1.xml')]
        for remote, local in names:
            run('拉回 ' + remote,
                ['scp', *OPTS, HOST + ':' + REMOTE_DIR + '/' + remote, '.tools/shots/' + local],
                120, env)


if __name__ == '__main__':
    main()
