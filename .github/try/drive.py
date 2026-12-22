"""Drives the app on an emulator through adb, and keeps screenshots and a log of it in out/."""
import os, re, subprocess, time, traceback
import xml.etree.ElementTree as ET

PKG = 'com.zui.notes'
os.makedirs('out', exist_ok=True)
LOG = open('out/log.txt', 'w')
T0 = time.time()


def say(msg):
    line = f'{time.time() - T0:6.1f} {msg}'
    print(line, flush=True)
    LOG.write(line + '\n')
    LOG.flush()


def adb(*args, timeout=60):
    try:
        return subprocess.run(['adb', *args], capture_output=True, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return b''


def sh(cmd, timeout=60):
    return adb('shell', cmd, timeout=timeout).decode(errors='replace')


class Node:
    def __init__(self, n):
        self.text = n.get('text') or ''
        self.desc = n.get('content-desc') or ''
        self.cls = n.get('class') or ''
        self.pkg = n.get('package') or ''
        x1, y1, x2, y2 = map(int, re.findall(r'-?\d+', n.get('bounds')))
        self.box = (x1, y1, x2, y2)
        self.x, self.y = (x1 + x2) // 2, (y1 + y2) // 2

    def __repr__(self):
        return f'{self.text or self.desc!r}@{self.x},{self.y}'


def dump(tries=3):
    for _ in range(tries):
        if 'dumped' in sh('uiautomator dump /sdcard/u.xml', 30):
            try:
                return [Node(n) for n in ET.fromstring(adb('exec-out', 'cat', '/sdcard/u.xml')).iter('node')]
            except ET.ParseError:
                pass
        time.sleep(0.5)
    return []


def match(nodes, pattern):
    return [n for n in nodes if re.search(pattern, n.text) or re.search(pattern, n.desc)]


def wait(pattern, secs=20):
    end = time.time() + secs
    while time.time() < end:
        hits = match(dump(1), pattern)
        if hits:
            return hits
        time.sleep(0.5)
    say(f'  not seen in {secs}s: {pattern}')
    return []


def tap(n):
    x, y = (n.x, n.y) if isinstance(n, Node) else n
    sh(f'input tap {x} {y}')
    time.sleep(0.8)


def press(pattern, secs=20, which=0):
    hits = wait(pattern, secs)
    if not hits:
        raise RuntimeError(f'nothing to press: {pattern}')
    tap(hits[which])
    return hits[which]


def write(text):
    sh("input text '" + text.replace(' ', '%s') + "'")
    time.sleep(0.6)


def shot(name, texts=True):
    open(f'out/{name}.png', 'wb').write(adb('exec-out', 'screencap', '-p'))
    seen = ''
    if texts:
        seen = ' | '.join(t for t in ((n.text or n.desc).replace('\n', ' ')[:70] for n in dump(1)) if t)[:900]
    say(f'[{name}] {seen}')


def alive():
    return sh(f'pidof {PKG}').strip()


def media():
    out = sh('dumpsys media_session')
    m = re.search(r'package=' + re.escape(PKG) + r'.*?state=PlaybackState \{state=([^,]+), position=(-?\d+).*?speed=([\d.]+)', out, re.S)
    return (m.group(1), int(m.group(2)), m.group(3)) if m else None


def launch():
    sh(f'am start -W -n {PKG}/com.xnotes.MainActivity')
    time.sleep(2)


STAGES = []


def stage(f):
    STAGES.append(f)
    return f


exec(open('.github/try/stages.py').read())

say('device ' + sh('getprop ro.build.version.sdk').strip() + ' ' + sh('wm size').strip())
for setting in ('window_animation_scale', 'transition_animation_scale'):
    sh(f'settings put global {setting} 0')
sh('settings put secure show_ime_with_hard_keyboard 0')
sh('settings put secure immersive_mode_confirmations confirmed')
sh('logcat -b all -c')
say('install: ' + adb('install', '-g', 'apk/Notepad-All-Versions-com.zui.notes.apk', timeout=240).decode(errors='replace').strip()[-200:])

for f in STAGES:
    say(f'== {f.__name__}')
    before = alive()
    try:
        f()
    except Exception as e:
        say(f'  FAILED: {e!r}'[:400] if isinstance(e, RuntimeError) else '  FAILED: ' + traceback.format_exc()[-900:])
        shot(f'failed-{f.__name__}')
    if before and alive() != before:
        say(f'  !! process {before} is now {alive() or "gone"}')
        crash = sh('logcat -b crash -d -t 80')
        say('  crash: ' + crash[-2500:])
        launch()
say('crash log: ' + (sh('logcat -b crash -d')[-1500:] or 'empty'))
