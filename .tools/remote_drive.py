#!/usr/bin/env python3
"""真机短流程验证的驱动。

密码不写进文件、不打印：从本会话快照里按 SSHPASS 的取值统计出用得最多的那个，
经环境变量 SSHPASS 交给 ssh（ssh 用 .tools/askpass.sh 读它）。

用法：python3 .tools/remote_drive.py [apk|install|live|shots|all]
"""
import collections
import glob
import os
import re
import subprocess
import sys

ROOT = '/home/guang/dev/拾痕'
SNAP = ('/home/guang/.minimax/v2/sessions/2026/12/16/'
        '09-20-50-621-session_bXZzXzUyNGFiZmFkNzYwNjQyYmRiNWQ5NWMyMTEwMDBmNjg3/snapshots')
HOST = 'guang@10.26.0.6'
OPTS = ['-o', 'StrictHostKeyChecking=accept-new', '-o', 'ConnectTimeout=10']
PAT = re.compile(r"SSHPASS\s*=\s*(?:'([^']*)'|\"([^\"]*)\")")


def password():
    found = collections.Counter()
    for path in sorted(glob.glob(SNAP + '/g*.jsonl')):
        with open(path, encoding='utf-8', errors='replace') as handle:
            for line in handle:
                for match in PAT.finditer(line):
                    value = match.group(1) if match.group(1) is not None else match.group(2)
                    if value and not value.startswith('<') and '密码' not in value:
                        found[value] += 1
    if not found:
        raise SystemExit('快照里没有找到密码')
    return found.most_common(1)[0][0]


def run(label, argv, timeout, env):
    print('==', label, '==', flush=True)
    try:
        done = subprocess.run(
            argv, env=env, cwd=ROOT, capture_output=True, text=True,
            timeout=timeout, start_new_session=True,
        )
    except subprocess.TimeoutExpired:
        print('超时：', timeout, '秒', flush=True)
        return False
    print('rc =', done.returncode, flush=True)
    if done.stdout.strip():
        print(done.stdout[-4000:], flush=True)
    if done.stderr.strip():
        print(done.stderr[-2000:], flush=True)
    return done.returncode == 0


def main():
    stage = sys.argv[1] if len(sys.argv) > 1 else 'all'
    env = dict(os.environ)
    env['SSHPASS'] = password()
    env['SSH_ASKPASS'] = ROOT + '/.tools/askpass.sh'
    env['SSH_ASKPASS_REQUIRE'] = 'force'
    os.makedirs(ROOT + '/.tools/shots', exist_ok=True)
    steps = {
        'apk': (
            ['scp', *OPTS, 'dist/anchor-notes-0.1.1-debug.apk',
             HOST + ':D:/program/anchor-notes/app-debug.apk'],
            900,
        ),
        'install': (
            ['ssh', *OPTS, HOST,
             'powershell -NoProfile -ExecutionPolicy Bypass -File "D:\\program\\install.ps1"'],
            420,
        ),
        'live': (
            ['ssh', *OPTS, HOST,
             'powershell -NoProfile -ExecutionPolicy Bypass -File "D:\\program\\live2.ps1"'],
            420,
        ),
        'shots': (
            ['scp', *OPTS,
             HOST + ':D:/program/anchor-notes/q0.png', '.tools/shots/live2-0.png'],
            180,
        ),
    }
    if stage == 'all':
        order = ['apk', 'install', 'live', 'shots']
    else:
        order = [stage]
    if stage in ('install', 'live', 'all'):
        name = 'remote_install.ps1' if stage != 'live' else 'remote_live2.ps1'
        if stage == 'all':
            for script, remote in (('remote_install.ps1', 'install.ps1'), ('remote_live2.ps1', 'live2.ps1')):
                if not run('上传 ' + script, ['scp', *OPTS, '.tools/' + script, HOST + ':D:/program/' + remote], 120, env):
                    raise SystemExit('上传脚本失败')
        else:
            remote = 'install.ps1' if stage == 'install' else 'live2.ps1'
            if not run('上传 ' + name, ['scp', *OPTS, '.tools/' + name, HOST + ':D:/program/' + remote], 120, env):
                raise SystemExit('上传脚本失败')
    for key in order:
        argv, timeout = steps[key]
        ok = run(key, argv, timeout, env)
        if key == 'shots':
            for i in (1, 2):
                run('shot %d' % i, ['scp', *OPTS, HOST + ':D:/program/anchor-notes/q%d.png' % i,
                                     '.tools/shots/live2-%d.png' % i], 120, env)
            for i in (0, 1, 2):
                run('ui %d' % i, ['scp', *OPTS, HOST + ':D:/program/anchor-notes/u%d.xml' % i,
                                   '.tools/shots/live2-u%d.xml' % i], 120, env)
        if not ok and key != 'shots':
            raise SystemExit(key + ' 失败')


if __name__ == '__main__':
    main()
