#!/usr/bin/env python3
"""把编译好的 APK 发布到远端电脑桌面；版本号没变时只传差分。

用法：
    python3 .tools/publish.py               发布（自动判断走差分还是全量）
    python3 .tools/publish.py --install     发布后再从桌面装到手机
    python3 .tools/publish.py --full        强制全量上传
    python3 .tools/publish.py --apk PATH    指定要发布的包
    python3 .tools/publish.py --dry-run     只看会怎么做，不动文件

规则（按用户要求）：
    版本号没变 + 远端桌面有上一份 -> 只传差分，远端还原成完整包覆盖桌面
    版本号变了 / 远端没有上一份   -> 直接传整包
    远端桌面始终保留一份完整的 APK，装机也从桌面这份取。
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import remote_drive as base

ROOT = base.ROOT
HOST = base.HOST
OPTS = base.OPTS
DESKTOP = 'D:/Desktop'
WORK = 'D:/program/anchor-notes'
TOOL_REMOTE = 'D:/program/tools/apply_patch.py'
BASELINE_DIR = ROOT + '/.tools/baseline'
DEFAULT_APK = 'dist/anchor-notes-0.1.1-debug.apk'
WIRE = '10.137.175.80:5555'


def env_with_password():
    env = dict(os.environ)
    env['SSHPASS'] = base.password()
    env['SSH_ASKPASS'] = ROOT + '/.tools/askpass.sh'
    env['SSH_ASKPASS_REQUIRE'] = 'force'
    return env


def decode_out(raw):
    # 远端是中文 Windows，控制台默认 GBK，UTF-8 解不了就按 GBK 再试
    if not raw:
        return ''
    try:
        return raw.decode('utf-8')
    except UnicodeDecodeError:
        return raw.decode('gbk', 'replace')


def run(label, argv, timeout, env):
    print('== ' + label + ' ==', flush=True)
    started = time.time()
    try:
        done = subprocess.run(argv, env=env, cwd=ROOT, capture_output=True,
                              timeout=timeout, start_new_session=True)
    except subprocess.TimeoutExpired:
        print('!! 超时 %d 秒' % timeout, flush=True)
        return 124, '', timeout
    out = decode_out(done.stdout or b'')
    err = decode_out(done.stderr or b'')
    cost = time.time() - started
    print('rc=%d 用时 %.1fs' % (done.returncode, cost), flush=True)
    if out.strip():
        print(out.strip()[-4000:], flush=True)
    if err.strip():
        print(err.strip()[-1500:], flush=True)
    return done.returncode, out, cost


def sha256_file(path):
    import hashlib
    h = hashlib.sha256()
    with open(path, 'rb') as fh:
        while True:
            data = fh.read(1 << 20)
            if not data:
                break
            h.update(data)
    return h.hexdigest()


def default_apk():
    # 按 build.gradle.kts 里的版本号找 dist 下的包
    version, _ = read_version()
    return 'dist/anchor-notes-%s-debug.apk' % version


def read_version():
    gradle = ROOT + '/src/app/build.gradle.kts'
    text = open(gradle, encoding='utf-8').read()
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    code = re.search(r'versionCode\s*=\s*(\d+)', text)
    return (name.group(1) if name else 'unknown', code.group(1) if code else '0')


def upload(local, remote, env, timeout=1800):
    rc, _, cost = run('上传 %s (%.1f MB)' % (os.path.basename(local),
                                             os.path.getsize(local) / 1048576.0),
                      ['scp', *OPTS, local, HOST + ':' + remote], timeout, env)
    if rc != 0:
        raise SystemExit('上传失败: ' + local)
    return cost


def run_ps1(script, args, env, timeout=900):
    local = ROOT + '/.tools/' + script
    remote = 'D:/program/' + script
    rc, _, _ = run('上传脚本 ' + script,
                   ['scp', *OPTS, local, HOST + ':' + remote], 120, env)
    if rc != 0:
        raise SystemExit('上传脚本失败: ' + script)
    line = 'powershell -NoProfile -ExecutionPolicy Bypass -File "D:\\program\\%s"' % script
    if args:
        line += ' ' + ' '.join(args)
    return run('远端执行 ' + script, ['ssh', *OPTS, HOST, line], timeout, env)


def remote_state(path, env):
    rc, out, _ = run_ps1('remote_desktop_state.ps1', ['-Path', path], env, 300)
    text = out.strip().splitlines()
    for line in text:
        line = line.strip()
        if line.startswith('EXISTS|'):
            _, size, sha, mtime = line.split('|', 3)
            return {'exists': True, 'size': int(size), 'sha': sha.lower(), 'mtime': mtime}
    return {'exists': False, 'size': 0, 'sha': '', 'mtime': ''}


def ensure_dirs(env):
    run('准备远端目录', ['ssh', *OPTS, HOST,
        'powershell -NoProfile -Command "New-Item -ItemType Directory -Force -Path D:\\program\\tools,D:\\program\\anchor-notes | Out-Null"'],
        120, env)


def publish(apk_rel, name, force_full, install, dry_run):
    apk = os.path.join(ROOT, apk_rel)
    if not os.path.exists(apk):
        raise SystemExit('找不到包: ' + apk)
    size = os.path.getsize(apk)
    sha = sha256_file(apk)
    version, version_code = read_version()
    desktop = DESKTOP + '/' + name
    baseline = BASELINE_DIR + '/' + name
    meta_path = BASELINE_DIR + '/' + name + '.json'
    os.makedirs(BASELINE_DIR, exist_ok=True)

    env = env_with_password()
    ensure_dirs(env)
    state = remote_state(desktop, env)

    meta = {}
    if os.path.exists(meta_path):
        try:
            meta = json.load(open(meta_path, encoding='utf-8'))
        except Exception:
            meta = {}

    print('---- 发布计划 ----', flush=True)
    print('包        : %s (%d 字节)' % (apk_rel, size), flush=True)
    print('sha256    : %s' % sha, flush=True)
    print('版本      : %s (code %s)' % (version, version_code), flush=True)
    print('远端桌面  : %s' % desktop, flush=True)
    if state['exists']:
        print('桌面现状  : %d 字节 sha=%s %s' % (state['size'], state['sha'], state['mtime']), flush=True)
    else:
        print('桌面现状  : 没有这一份', flush=True)
    print('本地基线  : %s' % ('sha=' + str(meta.get('sha')) + ' version=' + str(meta.get('version')) if meta else '无'), flush=True)

    if state['exists'] and state['sha'] == sha:
        mode = 'current'
    elif force_full or not state['exists']:
        mode = 'full'
    elif (meta.get('sha') == state['sha'] and meta.get('version') == version
          and os.path.exists(baseline)):
        mode = 'diff'
    else:
        mode = 'full'

    if mode == 'current':
        print('---- 桌面已经是这一版，什么都不用传 ----', flush=True)
        if not os.path.exists(baseline):
            shutil.copyfile(apk, baseline)
            save_meta(meta_path, sha, version)
        if install:
            do_install(env, desktop)
        return mode, 0

    if mode == 'diff':
        patch_path = BASELINE_DIR + '/' + name + '.patch'
        started = time.time()
        done = subprocess.run([sys.executable, ROOT + '/.tools/mkpatch.py', baseline, apk, patch_path],
                              cwd=ROOT, capture_output=True, text=True)
        if done.returncode != 0:
            print(done.stdout + done.stderr)
            raise SystemExit('生成补丁失败')
        patch_size = os.path.getsize(patch_path)
        print('---- 走差分：补丁 %d 字节（整包 %.1f MB，只传 %.1f MB，省 %.1f%%）----'
              % (patch_size, size / 1048576.0, patch_size / 1048576.0,
                 100.0 * (1 - patch_size / float(size))), flush=True)
        print('生成补丁用时 %.1fs' % (time.time() - started), flush=True)
        if dry_run:
            return mode, patch_size
        upload(ROOT + '/.tools/apply_patch.py', TOOL_REMOTE, env, 300)
        upload(patch_path, WORK + '/' + name + '.patch', env)
        rc, out, _ = run_ps1('remote_publish.ps1',
                              ['-Mode', 'patch', '-Old', desktop,
                               '-Patch', WORK + '/' + name + '.patch',
                               '-Dst', desktop, '-Expect', sha,
                               '-Tool', TOOL_REMOTE, '-Sweep', '1'], env, 1800)
        transferred = patch_size
    else:
        print('---- 走全量：整包 %d 字节 ----' % size, flush=True)
        if dry_run:
            return mode, size
        upload(apk, WORK + '/upload-' + name, env)
        rc, out, _ = run_ps1('remote_publish.ps1',
                              ['-Mode', 'copy', '-Old', WORK + '/upload-' + name,
                               '-Dst', desktop, '-Expect', sha, '-Sweep', '1'], env, 1800)
        transferred = size

    if rc != 0:
        raise SystemExit('远端发布失败，桌面保持原样')

    after = remote_state(desktop, env)
    if not after['exists'] or after['sha'] != sha:
        raise SystemExit('发布后校验不过：桌面 sha=' + str(after.get('sha')))

    shutil.copyfile(apk, baseline)
    save_meta(meta_path, sha, version)
    print('---- 发布完成：桌面 %s（%d 字节 sha=%s）实际传输 %d 字节 ----'
          % (desktop, after['size'], after['sha'], transferred), flush=True)

    if install:
        do_install(env, desktop)
    return mode, transferred


def save_meta(path, sha, version):
    with open(path, 'w', encoding='utf-8') as fh:
        json.dump({'sha': sha, 'version': version, 'time': time.strftime('%Y-%m-%d %H:%M:%S')},
                  fh, ensure_ascii=False, indent=2)


def do_install(env, desktop):
    run_ps1('remote_install_desktop.ps1', ['-Apk', desktop, '-Wire', WIRE], env, 900)


def main():
    parser = argparse.ArgumentParser(description='把 APK 发布到远端桌面，版本没变时只传差分')
    parser.add_argument('--apk', default='', help='要发布的 APK（相对仓库根），默认按版本号取 dist 下的包')
    parser.add_argument('--full', action='store_true', help='强制全量上传')
    parser.add_argument('--install', action='store_true', help='发布后从桌面装到手机')
    parser.add_argument('--dry-run', action='store_true', help='只打印计划')
    parser.add_argument('--name', default='', help='远端桌面上的文件名，默认跟 APK 同名')
    args = parser.parse_args()
    apk = args.apk or default_apk()
    name = args.name or os.path.basename(apk)
    publish(apk, name, args.full, args.install, args.dry_run)


if __name__ == '__main__':
    main()
