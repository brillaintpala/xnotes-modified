def back(n=1):
    for _ in range(n):
        sh('input keyevent 4')
        time.sleep(0.8)


def field(which=0):
    hits = [n for n in dump() if 'EditText' in n.cls]
    if not hits:
        raise RuntimeError('no text field')
    tap(hits[which])


def status():
    """Study Tube's status line, which stands right of its badge."""
    nodes = dump(1)
    badge = match(nodes, '^Gate: Active$')
    return next((n.text for n in nodes if badge and n.text and n.x > badge[0].box[2] and abs(n.y - badge[0].y) < 24), '') if badge else ''


def rows():
    return [n for n in dump() if ' • ' in n.text]


def watch_status(secs, until):
    seen, end = [], time.time() + secs
    while time.time() < end:
        s = status()
        if s and (not seen or seen[-1] != s):
            seen.append(s)
            say('  status: ' + s)
        if s and re.search(until, s):
            break
        if not s and media():
            break
        time.sleep(0.4)
    return seen[-1] if seen else ''


def follow(secs, every=2):
    out = []
    end = time.time() + secs
    while time.time() < end:
        m = media()
        out.append(f'{m[0]}@{m[1] / 1000:.1f}x{m[2]}' if m else 'none')
        time.sleep(every)
    say('  playback: ' + '  '.join(out))


def controls():
    """Shows the player's controls while paused, when they stay, and returns what is on them."""
    if not match(dump(1), r'^Lock$'):
        sh('input tap 640 330')
        time.sleep(0.8)
    return dump()


@stage
def first_start():
    launch()
    shot('01-first')
    press('^Use App Storage$', 40)
    time.sleep(2)
    shot('02-home')


@stage
def secret_menu():
    hits = wait('^Notepad$')
    n = max(hits, key=lambda n: n.x)
    for _ in range(3):
        sh(f'input tap {n.x} {n.y}')
        time.sleep(0.15)
    time.sleep(1.5)
    shot('03-importer')
    press('^Study Tube$')
    shot('04-study-tube')


@stage
def search():
    field()
    write('wave optics class 12 physics')
    press('^Search$')
    watch_status(45, r'^Found|No results|YouTube|could not')
    time.sleep(4)
    shot('05-results')
    n = 0
    seen = set()
    for _ in range(14):
        for r in rows():
            seen.add(r.text)
        sh('input swipe 640 700 640 180 200')
        time.sleep(0.7)
    say(f'  different rows seen while scrolling: {len(seen)}')
    shot('06-scrolled')


@stage
def lists():
    press('^Channels$')
    watch_status(40, r'^Found|No results|YouTube|could not')
    time.sleep(3)
    shot('07-channels')
    tap(rows()[0])
    watch_status(40, r'Study Gate checks|Nothing|YouTube|could not')
    time.sleep(3)
    shot('08-channel')
    back()
    shot('09-back-to-channels')
    press('^Playlists$')
    watch_status(40, r'^Found|No results|YouTube|could not')
    time.sleep(2)
    shot('10-playlists')
    tap(rows()[0])
    watch_status(40, r'Study Gate checks|Nothing|YouTube|could not')
    time.sleep(2)
    shot('11-playlist')
    back()


@stage
def play():
    press('^Videos$')
    watch_status(40, r'^Found|No results|YouTube|could not')
    time.sleep(1)
    for i in range(5):
        found = rows()
        if i >= len(found):
            break
        say(f'  opening {found[i].text!r}')
        tap(found[i])
        last = watch_status(45, r'YouTube says|could not|limiting|Blocked|gave nothing|Playing')
        time.sleep(2)
        if media():
            break
        say('  not played: ' + last)
    follow(12)
    shot('12-player', texts=False)


@stage
def player_controls():
    if not media():
        raise RuntimeError('nothing plays')
    sh('input keyevent 127')
    time.sleep(1)
    follow(3, 1)
    nodes = controls()
    shot('13-controls')
    for label, name in ((r'x$', '14-speeds'), (r'^Auto|\d+p$', '15-qualities'), (r'^Sub:', '16-subtitles')):
        hits = match(controls(), label)
        if not hits:
            say('  no pill ' + label)
            continue
        tap(hits[0])
        shot(name)
        back()
    press(r'^Full$')
    time.sleep(2)
    shot('17-full')
    press(r'^Exit Full$')
    time.sleep(1.5)
    sh('input keyevent 126')
    follow(6)
    sh('input tap 1000 330; input tap 1000 330')
    time.sleep(0.4)
    shot('18-double-tap', texts=False)
    follow(4)


@stage
def in_background():
    if not media():
        raise RuntimeError('nothing plays')
    sh('input keyevent 3')
    time.sleep(3)
    follow(10)
    say('  services: ' + ' '.join(re.findall(r'(?:ServiceRecord\{[^}]*|isForeground=\w+)', sh(f'dumpsys activity services {PKG}'))[:8]))
    sh('cmd statusbar expand-notifications')
    time.sleep(2)
    shot('19-notification')
    sh('cmd statusbar collapse')
    sh('input keyevent 223')
    time.sleep(2)
    follow(10)
    sh('input keyevent 224; wm dismiss-keyguard')
    time.sleep(1)
    launch()
    shot('20-returned', texts=False)
    follow(4)


@stage
def small_window():
    if not media():
        raise RuntimeError('nothing plays')
    sh('input keyevent 4')
    time.sleep(1.5)
    shot('21-small-window', texts=False)
    follow(4)


@stage
def downloads():
    press('^GitHub$')
    press('^IIT-JEE-Materials$')
    wait('Quick search PDFs', 60)
    time.sleep(1)
    shot('22-github')
    fields = [n for n in dump() if 'EditText' in n.cls]
    tap(fields[-1])
    write('Group 16 22')
    time.sleep(1.5)
    shot('23-github-search')
    hits = [n for n in match(dump(), 'Group 16 22') if 'EditText' not in n.cls]
    tap(hits[0])
    time.sleep(1)
    shot('24-picked')
    if match(dump(), '^Download Selected'):
        press('^Download Selected')
    time.sleep(6)
    shot('25-downloads')
    press('^Import to Notepad$')
    time.sleep(3)
    shot('26-import-question')
    hits = match(dump(), '^Make a note$')
    if hits:
        tap(hits[0])
        time.sleep(4)
    shot('27-imported')


@stage
def note_and_ai():
    for _ in range(4):
        if wait('^New$', 3):
            break
        back()
    press('^New$')
    shot('28-new-menu')
    press('^New note$')
    time.sleep(1.5)
    press('^Create$')
    time.sleep(4)
    shot('29-note')
    press('^AI Chats$')
    time.sleep(1.5)
    shot('30-ai-chats')
    press('^AI Settings$')
    time.sleep(1)
    shot('31-ai-settings')
    press('^Select model$')
    time.sleep(6)
    shot('32-models')
    field(-1)
    write('nemo 120')
    time.sleep(1)
    shot('33-model-search')
    sh('input keyevent 66')
    time.sleep(1)
    shot('34-model-picked')


@stage
def video_over_the_note():
    if not media():
        raise RuntimeError('nothing plays')
    back(2)
    time.sleep(1)
    shot('35-note-with-video', texts=False)
    follow(6)
