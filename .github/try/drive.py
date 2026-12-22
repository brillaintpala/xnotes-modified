"""Drives the app on an emulator through adb, and keeps screenshots and a log of it in out/.

drive.py PART     goes through the stages of PART"""
import io, os, re, subprocess, sys, threading, time, traceback, urllib.request
import xml.etree.ElementTree as ET
from PIL import Image

PKG = 'com.zui.notes'
PART = sys.argv[1]
os.makedirs('out', exist_ok=True)
LOG = open('out/log.txt', 'w')
T0 = time.time()
SHOTS = [0]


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
        x1, y1, x2, y2 = map(int, re.findall(r'-?\d+', n.get('bounds')))
        self.box = (x1, y1, x2, y2)
        self.x, self.y = (x1 + x2) // 2, (y1 + y2) // 2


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
        time.sleep(0.4)
    say(f'  not seen in {secs}s: {pattern}')
    return []


def tap(n):
    x, y = (n.x, n.y) if isinstance(n, Node) else n
    sh(f'input tap {x} {y}')
    time.sleep(0.7)


def keyboard():
    """Whether the on-screen keyboard is up."""
    return bool(re.search('mInputShown=true|mIsInputViewShown=true', sh('dumpsys input_method')))


def keyboard_away():
    if keyboard():
        sh('input keyevent 4')
        time.sleep(1)


def press(pattern, secs=15, which=0):
    hits = wait(pattern, secs)
    if not hits and keyboard():
        say('  the keyboard is in the way')
        keyboard_away()
        hits = wait(pattern, 6)
    if not hits:
        raise RuntimeError(f'nothing to press: {pattern}')
    tap(hits[which])
    return hits[which]


def write(text):
    sh("input text '" + text.replace(' ', '%s') + "'")
    time.sleep(0.6)


def picture():
    return adb('exec-out', 'screencap', '-p')


def keep(png, name):
    SHOTS[0] += 1
    try:
        Image.open(io.BytesIO(png)).convert('RGB').save(f'out/{SHOTS[0]:02d}-{name}.jpg', quality=82)
    except Exception as e:
        say(f'  no picture of {name}: {e!r}')


def shot(name, texts=True):
    keep(picture(), name)
    seen = ''
    if texts:
        seen = ' | '.join(t for t in ((n.text or n.desc).replace('\n', ' ')[:70] for n in dump(1)) if t)[:900]
    say(f'[{SHOTS[0]:02d}-{name}] {seen}')


def alive():
    return sh(f'pidof {PKG}').strip()


def media():
    """What the app's media session says: state, place in seconds, speed. None when there is no session."""
    out = sh('dumpsys media_session; cat /proc/uptime')
    m = re.search(r'package=' + re.escape(PKG) + r'.*?state=PlaybackState \{state=([^,]+), position=(-?\d+).*?speed=([\d.]+), updated=(\d+)', out, re.S)
    if not m:
        return None
    state = re.sub(r'\D', '', m.group(1))
    at = int(m.group(2))
    if state == '3':
        at += (float(out.strip().split('\n')[-1].split()[0]) * 1000 - int(m.group(4))) * float(m.group(3))
    return {'2': 'paused', '3': 'playing', '6': 'loading', '1': 'stopped', '7': 'error', '0': 'none'}.get(state, state), at / 1000, float(m.group(3))


def follow(secs, every=2.0):
    out = []
    end = time.time() + secs
    while time.time() < end:
        t = time.time()
        m = media()
        out.append(f'{m[0]}@{m[1]:.1f}' + (f'x{m[2]:g}' if m[2] != 1 else '') if m else 'none')
        time.sleep(max(0, every - (time.time() - t)))
    say('  playback: ' + '  '.join(out))


def control(what):
    say(f'  stand-in {what}: ' + urllib.request.urlopen('http://127.0.0.1:8899/control?' + what).read().decode())


def asked(pattern, since=0):
    """The requests that went through the proxy and match."""
    try:
        return [l for l in open('out/requests.txt').read().split('\n')[since:] if re.search(pattern, l)]
    except FileNotFoundError:
        return []


def launch():
    sh(f'am start -W -n {PKG}/com.xnotes.MainActivity')
    time.sleep(1.5)


STAGES = []


def stage(*parts):
    def add(f):
        if PART in parts:
            STAGES.append(f)
        return f
    return add


def trust():
    """Has the emulator trust the proxy, and use it."""
    pem = os.path.expanduser('~/.mitmproxy/mitmproxy-ca-cert.pem')
    name = subprocess.run(['openssl', 'x509', '-inform', 'PEM', '-subject_hash_old', '-noout', '-in', pem], capture_output=True, text=True).stdout.split()[0] + '.0'
    adb('root')
    time.sleep(3)
    adb('wait-for-device')
    adb('push', pem, f'/data/local/tmp/{name}')
    open('trust.sh', 'w').write(f'''set -e
SYSTEM=/system/etc/security/cacerts
APEX=/apex/com.android.conscrypt/cacerts
mkdir -p /data/local/tmp/ca
if [ -d $APEX ]; then cp $APEX/* /data/local/tmp/ca/; else cp $SYSTEM/* /data/local/tmp/ca/; fi
mount -t tmpfs tmpfs $SYSTEM
cp /data/local/tmp/ca/* /data/local/tmp/{name} $SYSTEM/
chown root:root $SYSTEM/*
chmod 644 $SYSTEM/*
chcon u:object_r:system_file:s0 $SYSTEM/*
if [ -d $APEX ]; then
  for p in $(pidof zygote64) $(pidof zygote); do nsenter --mount=/proc/$p/ns/mnt -- /bin/mount --bind $SYSTEM $APEX; done
fi
settings put global http_proxy 10.0.2.2:8080
echo trusted $(ls $SYSTEM | wc -l)
''')
    adb('push', 'trust.sh', '/data/local/tmp/trust.sh')
    say('proxy: ' + sh('id -u; sh /data/local/tmp/trust.sh 2>&1').strip().replace('\n', ' ')[-300:])


def online():
    """Waits for the emulator's network, which does not always come up again by itself."""
    for i in range(6):
        if ' 0% packet loss' in sh('ping -c 1 -W 2 10.0.2.2'):
            say(f'network: up, attempt {i + 1}')
            return
        sh('svc wifi disable; svc data disable; sleep 2; svc wifi enable; svc data enable')
        time.sleep(8)
    say('network: down')


API = int(sh('getprop ro.build.version.sdk').strip() or 0)
exec(open('.github/try/stages.py').read())

say('device ' + sh('getprop ro.build.version.sdk').strip() + ' ' + sh('wm size').strip())
for setting in ('window_animation_scale', 'transition_animation_scale'):
    sh(f'settings put global {setting} 0')
sh('settings put secure show_ime_with_hard_keyboard 0')
sh('settings put secure immersive_mode_confirmations confirmed')
trust()
online()
sh('logcat -b all -c; logcat -G 8M')
if PART != 'upgrade':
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
