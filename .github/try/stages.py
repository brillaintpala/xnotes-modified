def back(n=1):
    for _ in range(n):
        keyboard_away()  # which the first Back would only close
        sh('input keyevent 4')
        time.sleep(0.8)


def field(which=0):
    hits = [n for n in dump() if 'EditText' in n.cls]
    if not hits:
        raise RuntimeError('no text field')
    tap(hits[which])


def fill(which, text, lines=False):
    field(which)
    sh('input keyevent --longpress 123')
    for _ in range(3):
        sh('input keyevent ' + '67 ' * 30)
    write(text)
    if API < 30 and not lines:
        sh('input keyevent 61')  # on Android 9 nothing can be read off the screen while a caret blinks
        time.sleep(0.4)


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
        time.sleep(0.3)
    return seen[-1] if seen else ''


def pause():
    sh('input keyevent 127')
    time.sleep(0.8)


def resume():
    sh('input keyevent 126')
    time.sleep(0.8)


CENTRE = (770, 300)


def controls():
    """The player's controls, which stay while it is paused."""
    pause()
    nodes = dump()
    if not match(nodes, '^Lock$'):
        tap(CENTRE)
        nodes = dump()
    return nodes


def jump(part):
    """Moves to a part of the way through, with a tap on the bar of the player in its pane."""
    bar = match(controls(), r'^\d\d:\d\d$')
    x1, x2 = min(n.box[0] for n in bar), max(n.box[2] for n in bar)
    sh(f'input tap {int(x1 + 4 + (x2 - x1 - 8) * part)} {min(n.y for n in bar) - 22}')
    time.sleep(0.6)


def double_tap(x, y):
    sh(f'input tap {x} {y} & sleep 0.13; input tap {x} {y}; wait')


def pick(pill, choice, name=None):
    """Opens the menu of a pill and takes a choice from it."""
    hits = match(controls(), pill)
    if not hits:
        raise RuntimeError('no pill ' + pill)
    tap(hits[0])
    if name:
        shot(name)
    press(choice)


def open_study_tube(words):
    hits = wait('^Notepad$')
    n = max(hits, key=lambda n: n.x)
    sh(f'input tap {n.x} {n.y}; input tap {n.x} {n.y}; input tap {n.x} {n.y}')
    time.sleep(1.2)
    press('^Study Tube$')
    look_for(words)


def look_for(words):
    fill(0, words)
    press('^Search$')
    s = watch_status(45, r'^Found|No results|YouTube is|could not')
    time.sleep(2)
    return s


def watch(i=0, secs=40):
    """Opens a result and says how long it took to play."""
    found = rows()
    say(f'  opening {found[i].text!r}')
    t = time.time()
    tap(found[i])
    while time.time() - t < secs:
        m = media()
        if m and m[0] == 'playing' and m[1] > 0:
            say(f'  plays after {time.time() - t:.1f}s: {m}')
            return True
        time.sleep(0.2)
    say('  does not play: ' + (status() or str(media())))
    return False


@stage('tube', 'ai', 'old')
def first_start():
    launch()
    press('^Use App Storage$', 40)
    time.sleep(1.5)
    shot('home')


# ---- Study Tube

@stage('tube')
def without_a_key():
    open_study_tube('wave optics class 12 physics')
    shot('results')
    if not watch():
        raise RuntimeError('no playback')
    time.sleep(1)
    shot('playing', texts=False)
    say('  asked of YouTube and others: ' + ' / '.join(l[9:110] for l in asked('player|sponsor|integrate')[-6:]))


@stage('tube')
def adverts():
    follow(24)
    end = time.time() + 25
    last = media()[1]
    while time.time() < end:
        png = picture()
        m = media()
        if m[1] - last > 8:
            keep(png, 'before-the-skip')
            for i in range(3):
                keep(picture(), 'after-the-skip')
            say(f'  went from {last:.1f} to {m[1]:.1f}')
            break
        last = m[1]
    else:
        say(f'  no advert was skipped, now at {last:.1f}')
    follow(4)


@stage('tube')
def the_controls():
    controls()
    shot('controls')
    pick(r'^1(\.0)?x$', '^2.0x$', 'speeds')
    resume()
    follow(8)
    pick(r'^2(\.0)?x$', '^1.0x$')
    for fit in ('Fit', 'Fill', 'Zoom'):
        press(f'^{fit}$')
        shot('after-' + fit.lower(), texts=False)
    press('^Loop$')
    press('^Lock$')
    shot('locked')
    tap(CENTRE)
    shot('locked-tapped', texts=False)
    press('^Unlock$')
    time.sleep(1)
    press('^Loop: On$')


@stage('tube')
def qualities():
    pick(r'^Auto|^\d+p$', '^480p$', 'qualities')
    resume()
    time.sleep(5)
    shot('at-480p', texts=False)
    pick(r'^480p$', '^1080p$')
    resume()
    time.sleep(5)
    shot('at-1080p', texts=False)
    pick(r'^1080p$', '^144p$')
    resume()
    time.sleep(5)
    shot('at-144p', texts=False)
    pick(r'^144p$', '^Auto$')
    resume()
    time.sleep(6)
    controls()
    shot('at-auto')
    say('  files asked for: ' + ' '.join(sorted(set(re.findall(r'file=([\w.-]+)', '\n'.join(asked('videoplayback')))))))


@stage('tube')
def soundtrack():
    n = len(asked('', 0))
    pick('^Audio: ', '^Hindi$', 'soundtracks')
    resume()
    follow(6)
    say('  Hindi parts asked for: ' + str(len(asked('140.hi', n))))
    controls()
    shot('in-hindi')
    pick('^Audio: ', '^English original$')


@stage('tube')
def captions():
    pick('^Sub: ', '^Original$', 'caption-languages')
    resume()
    time.sleep(5)
    shot('captions', texts=False)
    pick('^Sub: ', '^Hindi$')
    resume()
    time.sleep(5)
    shot('captions-in-hindi', texts=False)
    press_dub()
    resume()
    time.sleep(6)
    shot('dubbed', texts=False)
    press_dub()
    pick('^Sub: ', '^Malayalam$')
    resume()
    time.sleep(5)
    controls()
    shot('captions-without-a-key')
    pick('^Sub: ', '^Off$')
    say('  captions asked for: ' + ' / '.join(l[9:130] for l in asked('timedtext')))


def press_dub():
    hits = match(controls(), '^Dub: ')
    tap(hits[0])
    shot('dub')


@stage('tube')
def gestures():
    resume()
    time.sleep(4)
    for x, name in ((1100, 'forward'), (400, 'backward')):
        for _ in range(5):
            a, t = media()[1], time.time()
            double_tap(x, 420)
            png = picture()
            moved = media()[1] - a - (time.time() - t)
            if abs(moved) > 5:
                keep(png, name)
                break
            time.sleep(0.5)
        say(f'  double tap {name}: {moved:+.1f}s besides what played')
    held = threading.Thread(target=lambda: sh('input swipe 700 420 700 420 3500'))
    held.start()
    time.sleep(1.8)
    keep(picture(), 'held')
    say(f'  held: {media()}')
    held.join()
    time.sleep(0.5)
    say(f'  let go: {media()}')
    for x, name in ((400, 'brightness'), (1100, 'volume')):
        t = threading.Thread(target=lambda: sh(f'input swipe {x} 600 {x} 300 1500'))
        t.start()
        time.sleep(1.2)
        keep(picture(), name)
        t.join()
    time.sleep(1)


@stage('tube')
def full_screen():
    controls()
    press('^Full$')
    time.sleep(1.5)
    shot('full')
    pills = match(dump(), '^Sub: ')
    if pills:
        tap(pills[0])
        shot('full-menu', texts=False)
        back()
    resume()
    time.sleep(4.5)
    shot('full-playing', texts=False)
    back()
    time.sleep(1)
    shot('full-left', texts=False)
    follow(4)


@stage('tube')
def addresses_run_out():
    control('turn=2')
    n = len(asked('', 0))
    jump(0.8)
    resume()
    follow(12, 1)
    say('  refused: %d, fetched again: %d' % (len(asked('^.{9}403', n)), len(asked('v1/player', n))))
    shot('after-new-addresses', texts=False)


@stage('tube')
def in_background():
    sh('input keyevent 3')
    time.sleep(2)
    n = len(asked('', 0))
    follow(10)
    say('  services: ' + ' '.join(re.findall(r'(?:ServiceRecord\{[^}]*|isForeground=\w+)', sh(f'dumpsys activity services {PKG}'))[:8]))
    sh('cmd statusbar expand-notifications')
    time.sleep(2)
    shot('notification')
    sh('cmd statusbar collapse')
    sh('input keyevent 223')
    time.sleep(2)
    follow(12)
    say('  pictures fetched meanwhile: ' + str(len(asked(r'file=1[36]\d|file=244', n))))
    sh('input keyevent 224; wm dismiss-keyguard')
    time.sleep(1)
    launch()
    time.sleep(2)
    shot('returned', texts=False)
    follow(4)


@stage('tube')
def small_window():
    jump(0.05)
    resume()
    back()
    time.sleep(1)
    shot('small-window')
    follow(4)
    sh('input swipe 1100 480 500 640 900')
    time.sleep(0.6)
    shot('small-window-moved', texts=False)
    press('^PDF Importer$|^Back$', which=0)
    time.sleep(1)
    shot('small-window-over-home', texts=False)


@stage('tube')
def over_a_note():
    if not match(dump(), '^New$'):
        back()
    press('^New$')
    press('^New Note$')
    time.sleep(1.5)
    shot('new-note', texts=False)
    press('^Create$')
    time.sleep(3)
    shot('note-with-video')
    press('^Pen$')
    for i in range(5):
        sh(f'input stylus swipe {330 + i * 60} 250 {360 + i * 60} 330 120; input stylus swipe {360 + i * 60} 330 {390 + i * 60} 250 120')
    time.sleep(1)
    shot('written-beside-the-video', texts=False)
    follow(4)
    press('^AI Chats$')
    time.sleep(1.5)
    shot('chats-and-video', texts=False)
    follow(2)
    back()
    if not match(dump(), '^Full screen$'):
        shot('no-video')
    press('^Full screen$')
    time.sleep(2)
    shot('note-video-full', texts=False)
    back()
    time.sleep(1.2)
    shot('note-video-small-again', texts=False)
    follow(3)


@stage('tube')
def recording():
    """An audio recording pauses the lecture, so that is not what is recorded."""
    press('^Insert$')
    time.sleep(0.8)
    shot('insert-menu')
    press('^Record audio$|^Audio$|^Recording$')
    time.sleep(1.5)
    shot('recording')
    say(f'  the video while recording: {media()}')
    hits = match(dump(), '^Discard$|^Stop')
    if hits:
        tap(hits[0])
    time.sleep(1)
    shot('recorded', texts=False)


@stage('tube')
def to_the_end():
    press('^Full screen$')
    time.sleep(1)
    jump(0.985)
    resume()
    follow(10)
    shot('ended')
    back()
    time.sleep(1.5)
    shot('ended-small', texts=False)
    say(f'  small: {media()}')
    press('^Full screen$')
    time.sleep(1.5)
    shot('ended-full-again', texts=False)
    sh('input tap 640 400')
    time.sleep(3)
    say(f'  played again: {media()}')
    back()


@stage('tube')
def swiped_away():
    words = 'young double slit experiment lecture'
    hits = match(dump(), '^Close the video$')
    if hits:
        tap(hits[0])
    say(f'  closed: session {media()}')
    launch()
    for _ in range(4):
        if match(dump(), '^New$|^Study Tube$'):
            break
        back()
    if not match(dump(), '^Study Tube$'):
        open_study_tube(words)
    else:
        look_for(words)
    whose = rows()[1].text.split(' • ')[0]
    watch(1)
    time.sleep(2)
    jump(0.5)
    resume()
    time.sleep(6)
    a = media()
    was = alive()
    sh('input keyevent 187')
    time.sleep(2)
    shot('recents', texts=False)
    sh('input swipe 640 420 640 20 150')
    time.sleep(3)
    if media():
        say('  the swipe opened it instead, so its task is removed as a swipe would')
        sh('input keyevent 3')
        time.sleep(1)
        say(f'  still there: {media()}')
        task = re.search(r'taskId=(\d+): ' + re.escape(PKG), sh('am stack list'))
        say('  ' + (sh(f'am stack remove {task.group(1)}').strip() or 'removed') if task else '  no task')
        time.sleep(3)
    say(f'  was {a}, after the swipe: session {media()}, process {alive() or "gone"}')
    shot('swiped', texts=False)
    sh('input keyevent 3')
    launch()
    time.sleep(2)
    if match(dump(), '^Use App Storage$'):
        say('  !! asked for storage again')
    open_study_tube(words)
    for _ in range(5):
        same = [n for n in rows() if n.text.split(' • ')[0] == whose]
        if same:
            break
        sh('input swipe 770 680 770 330 400')
        time.sleep(1.5)
    say(f'  {whose!r} again: {same[0].text if same else None}')
    if same:
        tap(same[0])
        for _ in range(60):
            m = media()
            if m and m[0] == 'playing' and m[1] > 0:
                break
            time.sleep(0.3)
        say(f'  opened again at {media()}')


def turn(rotation):
    sh(f'settings put system accelerometer_rotation 0; settings put system user_rotation {rotation}')
    time.sleep(3)


def size():
    return Image.open(io.BytesIO(picture())).size


def middle():
    """The middle of the player in its pane."""
    tab = match(dump(), '^Study Tube$')
    w, h = size()
    return ((tab[0].box[0] if tab else w // 2) + w) // 2 if w > h else w // 2, ((tab[0].box[3] if tab else h // 3) + h) // 2


def video_in_pane(words='young double slit experiment lecture'):
    """Has a video playing in Study Tube's own player."""
    launch()
    for _ in range(4):
        if match(dump(), '^New$|^Study Tube$'):
            break
        back()
    if match(dump(), '^Study Tube$'):
        if not match(dump(), '^Search$'):
            return
        look_for(words)
    else:
        open_study_tube(words)
    watch(1)
    time.sleep(2)


@stage('tube')
def turned():
    """Full turns a tablet held upright to landscape, and back."""
    video_in_pane()
    turn(1)
    say(f'  upright: {size()}')
    shot('upright', texts=False)
    pause()
    if not match(dump(), '^Full$'):
        tap(middle())
    shot('upright-controls')
    press('^Full$')
    time.sleep(3)
    say(f'  full: {size()}')
    shot('upright-full', texts=False)
    back()
    time.sleep(3)
    say(f'  left: {size()}')
    shot('upright-left', texts=False)
    turn(0)


@stage('tube')
def as_a_phone():
    video_in_pane()
    sh('wm size 1080x2280; wm density 420')
    for rotation, name in ((0, 'phone'), (1, 'phone-sideways')):
        turn(rotation)
        resume()
        time.sleep(3)
        shot(name + '-player', texts=False)
        pause()
        if not match(dump(), '^Full$'):
            tap(middle())
        shot(name + '-controls')
        hits = match(dump(), r'^1(\.0)?x$')
        if hits:
            tap(hits[0])
            shot(name + '-speeds', texts=False)
            back()
        press('^Full$')
        time.sleep(3)
        shot(name + '-full')
        back()
        time.sleep(2)
        shot(name + '-left-full', texts=False)
    turn(0)
    back()
    time.sleep(1)
    shot('phone-lists')
    hits = match(dump(), '^Close the video$')
    if hits:
        tap(hits[0])
    for tab in ('GitHub', 'Downloads'):
        press(f'^{tab}')
        time.sleep(0.6)
        shot('phone-' + tab.lower(), texts=False)
    sh('wm size reset; wm density reset')
    time.sleep(2)


# ---- NVIDIA AI and notes

@stage('ai')
def ai_settings():
    press('^New$')
    press('^New Note$')
    time.sleep(1.5)
    press('^Create$')
    time.sleep(3)
    press('^AI Chats$')
    time.sleep(1)
    shot('ai-chats')
    press('^AI Settings$')
    time.sleep(1)
    shot('ai-settings')
    fill(0, 'nvapi-standin')
    press('^Select model$')
    time.sleep(4)
    shot('models')
    say('  model list: ' + ' / '.join(l[9:300] for l in asked('v1/models')))
    fill(-1, 'nemo 120')
    shot('models-nemo-120')
    fill(-1, 'vision')
    shot('models-vision')
    fill(-1, 'zzz')
    shot('models-none')
    fill(-1, 'someone/some-model-1')
    shot('models-typed-id')
    fill(-1, 'super')
    time.sleep(0.5)
    hits = [n for n in dump() if re.search('^nvidia/.*super', n.text) and 'EditText' not in n.cls]
    if hits:
        tap(hits[0])
    time.sleep(1)
    shot('model-picked')


@stage('ai')
def more_settings():
    keyboard_away()
    for i in range(3):
        sh('input swipe 900 650 900 250 300')
        time.sleep(0.8)
        shot(f'settings-scrolled-{i}')
        if match(dump(), '^Save$'):
            break
    press('^Save$')
    time.sleep(1)
    shot('saved')


def ask(text, button='^Send$'):
    keyboard_away()
    fill(-1, text, lines=True)
    press(button)


def answered(secs=60):
    end = time.time() + secs
    while time.time() < end:
        nodes = dump(1)
        if nodes and match(nodes, '^Send$') and not match(nodes, '^Queue$'):
            return True
        time.sleep(0.5)
    say('  no end of the answer in time')
    return False


@stage('ai')
def chat():
    t = time.time()
    ask('Explain fringe width in the double slit experiment')
    for i in range(3):
        time.sleep(0.7)
        shot(f'streaming-{i}', texts=False)
    answered()
    say(f'  answered {time.time() - t:.1f}s after the question')
    time.sleep(2)
    shot('answer')
    sh('input swipe 900 300 900 600 300')
    time.sleep(1.2)
    shot('answer-scrolled', texts=False)


@stage('ai')
def stop_and_queue():
    ask('A long one please')
    time.sleep(6)
    fill(-1, 'And this next')
    press('^Queue$')
    time.sleep(1)
    shot('queued')
    stats = sh(f'dumpsys gfxinfo {PKG}')
    say('  frames: ' + ' '.join(re.findall(r'(?:Total frames rendered|Janky frames|50th percentile|90th percentile|99th percentile): [^\n]+', stats)))
    queue = match(dump(), '^Queue$')
    say(f'  queue button {queue[0].box if queue else None}')
    if queue:
        sh(f'input tap {queue[0].box[0] - 34} {queue[0].y}')
    time.sleep(1)
    shot('stopped', texts=False)
    answered()
    time.sleep(1)
    shot('next-answered')


@stage('ai')
def reasoning():
    press('^AI Settings$')
    time.sleep(0.8)
    keyboard_away()
    for _ in range(4):
        if match(dump(), '^High$'):
            break
        sh('input swipe 900 650 900 350 300')
        time.sleep(0.6)
    press('^High$')
    shot('reasoning-high')
    press('^AI Settings$')
    time.sleep(0.8)
    press('^New chat$')
    ask('Why is the middle fringe bright?')
    time.sleep(1)
    shot('thinking', texts=False)
    answered()
    time.sleep(1.5)
    shot('thought')


@stage('ai')
def web_search():
    press('^New chat$')
    press('^Search: OFF$')
    ask('Who first showed the double slit experiment?')
    for i in range(3):
        time.sleep(0.8)
        shot(f'searching-{i}', texts=False)
    answered()
    time.sleep(1.5)
    for _ in range(4):
        sh('input swipe 900 600 900 250 200')
    time.sleep(1)
    shot('searched')
    say('  search: ' + ' / '.join(l[9:900] for l in asked('tavily')))
    press('^Search: ON$')


@stage('ai')
def broken_off():
    """An answer that stops halfway, a question that gets none, and the one after it."""
    press('^New chat$')
    ask('Please break off halfway')
    answered()
    time.sleep(1)
    for _ in range(3):
        sh('input swipe 900 420 900 250 150')
    time.sleep(1)
    shot('broken-off')
    ask('Now refuse this')
    answered()
    time.sleep(1)
    shot('refused')
    ask('And again, what is light?')
    answered()
    time.sleep(1)
    shot('after-a-refusal')
    say('  what was sent: ' + ' // '.join(l for l in open('out/standin.log').read().split('\n') if l.startswith('chat: '))[-700:])


@stage('ai')
def draw_a_picture():
    drawn = lambda: len(asked('v1/genai'))
    ask('A blue and yellow sky', '^Gen Image$')
    time.sleep(6)
    shot('drawn')
    n = drawn()
    press('^Regenerate$')
    time.sleep(6)
    shot('drawn-again', texts=False)
    say(f'  asked for a picture {n} times, and {drawn()} times after Regenerate')
    copies = match(dump(), '^Copy$')
    if copies:
        tap(copies[-1])
        shot('picture-copied', texts=False)
    ask('What colour is it?')
    answered()
    time.sleep(1)
    for i in range(3):
        sh('input swipe 900 300 900 560 300')
        time.sleep(0.8)
        shot(f'after-the-picture-{i}', texts=False)
        nodes = dump()
        what = match(nodes, '^Generate image: ')
        edit = [e for e in match(nodes, '^Edit$') if what and 0 < e.y - what[0].y < 60]
        if edit:
            tap(edit[0])
            shot('edit-the-prompt', texts=False)
            press('^Resubmit$')
            time.sleep(6)
            shot('prompt-edited')
            say(f'  asked for a picture {drawn()} times after the edit')
            break


@stage('ai')
def crop_and_ask():
    back()
    time.sleep(1)
    for i in range(6):
        sh(f'input stylus swipe {330 + i * 50} 250 {360 + i * 50} 330 120; input stylus swipe {360 + i * 50} 330 {380 + i * 50} 250 120')
    shot('written', texts=False)
    press(r'^Ask AI \(Crop\)$')
    time.sleep(1.5)
    shot('crop')
    hits = match(dump(), '^Ask AI$')
    if hits:
        tap(hits[0])
        time.sleep(2)
        shot('crop-asked')
        ask('What is this?')
        answered()
        time.sleep(1)
        shot('crop-answered')


@stage('ai')
def chat_history():
    press('^Chat history$')
    time.sleep(1)
    shot('history')
    back()
    time.sleep(0.8)
    shot('history-left', texts=False)
    for _ in range(3):
        if match(dump(), '^New$'):
            break
        back()
    shot('home-again')


@stage('ai')
def lesson_check():
    open_study_tube('wave optics class 12 physics')
    watch()
    follow(4)
    say('  asked NVIDIA: ' + ' / '.join(l[9:120] for l in asked('systemone')))
    back()
    time.sleep(1)
    look_for('funny cat videos')
    n = len(rows())
    tap(rows()[0])
    watch_status(20, 'Blocked|Playing|skipped')
    time.sleep(1)
    shot('blocked')
    control('decide=403')
    look_for('organic chemistry class 12 lecture')
    since = len(asked('', 0))
    watch(1)
    say('  asked NVIDIA: ' + ' / '.join(l[9:120] for l in asked('api.nvidia', since)))
    shot('approved', texts=False)


@stage('ai')
def captions_by_ai():
    pick('^Sub: ', '^Malayalam$')
    resume()
    time.sleep(7)
    shot('captions-by-ai', texts=False)
    controls()
    shot('captions-by-ai-note')
    pick('^Sub: ', '^Off$')
    back()
    hits = match(dump(), '^Close the video$')
    if hits:
        tap(hits[0])


@stage('ai', 'old')
def pull_from_web():
    if not match(dump(), '^Pull from Web$'):
        n = max(wait('^Notepad$'), key=lambda n: n.x)
        sh(f'input tap {n.x} {n.y}; input tap {n.x} {n.y}; input tap {n.x} {n.y}')
        time.sleep(1.2)
    press('^Pull from Web$')
    time.sleep(5)
    shot('web')
    press('Wave Optics Notes')
    time.sleep(2)
    shot('web-downloading')
    press('^Downloads')
    time.sleep(0.5)
    shot('downloads-running')
    time.sleep(8)
    shot('downloads-done')
    press('^Import to Notepad$')
    time.sleep(2)
    press('^Make a note$')
    time.sleep(4)
    shot('imported')


def open_note_of_pdf():
    launch()
    for _ in range(5):
        if match(dump(), '^New$'):
            break
        back()
    hits = match(dump(), '^Wave Optics Notes$|^untitled_1$')
    if hits:
        tap((hits[0].x, hits[0].y - 90))
    time.sleep(3)


@stage('ai')
def with_a_keyboard():
    sh('settings put secure show_ime_with_hard_keyboard 1')
    open_note_of_pdf()
    shot('note-of-the-pdf', texts=False)
    press('^AI Chats$')
    time.sleep(1)
    press('^New chat$')
    time.sleep(0.6)
    box = [n for n in dump() if 'EditText' in n.cls][-1]
    measured(lambda: (tap(box), time.sleep(2)), 'the keyboard opens over a note')
    say(f'  keyboard up: {keyboard()}')
    shot('ai-with-keyboard')
    fill(-1, 'What is on this page?', lines=True)
    shot('typed-with-keyboard')
    send = match(dump(), '^Send$')
    say(f'  Send while the keyboard is up: {send[0].box if send else "not to be seen"}')
    if send:
        tap(send[0])
        time.sleep(3)
        shot('sent-with-keyboard', texts=False)
        answered()
        shot('answered-with-keyboard', texts=False)
    keyboard_away()
    press('^AI Settings$')
    time.sleep(0.8)
    for i in range(4):
        if len([n for n in dump() if 'EditText' in n.cls]) > 1:
            break
        sh('input swipe 900 650 900 350 300')
        time.sleep(0.6)
    field(-1)
    time.sleep(2)
    say(f'  keyboard up: {keyboard()}')
    shot('last-setting-with-keyboard')
    keyboard_away()
    back(2)


@stage('ai')
def dialogs_with_a_keyboard():
    press('^Split screen$')
    time.sleep(1.5)
    field(0)
    time.sleep(2)
    write('wave')
    shot('split-picker-with-keyboard')
    keyboard_away()
    back()
    for _ in range(4):
        if match(dump(), '^New$'):
            break
        back()
    n = max(wait('^Notepad$'), key=lambda n: n.x)
    sh(f'input tap {n.x} {n.y}; input tap {n.x} {n.y}; input tap {n.x} {n.y}')
    time.sleep(1.2)
    press('^Downloads')
    press('^Rename$')
    time.sleep(1)
    field(0)
    time.sleep(2)
    shot('rename-with-keyboard')
    keyboard_away()
    back()


@stage('ai')
def secret_menu_with_a_keyboard():
    press('^Pull from Web$')
    time.sleep(4)
    for _ in range(4):
        sh('input swipe 770 650 770 250 200')
    time.sleep(1)
    field(-1)
    time.sleep(2)
    write('optics')
    time.sleep(1)
    shot('web-with-keyboard')
    keyboard_away()
    press('^GitHub$')
    press('^IIT-JEE-Materials$')
    hits = wait(r'\d+ PDF|limit|ould not|ailed', 60)
    say(f'  scan: {hits[0].text[:90] if hits else None}')
    if len([n for n in dump() if 'EditText' in n.cls]) > 2:
        fill(-1, 'optics')
        time.sleep(1)
        shot('github-search-with-keyboard')
        for _ in range(6):
            sh('input swipe 770 380 770 120 120')
        time.sleep(1)
        shot('github-end-with-keyboard')
    keyboard_away()
    sh('settings put secure show_ime_with_hard_keyboard 0')
    for _ in range(4):
        if match(dump(), '^New$'):
            break
        back()


@stage('ai')
def ai_as_a_phone():
    sh('wm size 1080x2280; wm density 420')
    turn(0)
    open_note_of_pdf()
    shot('phone-note', texts=False)
    hits = match(dump(), '^AI Chats$')
    for _ in range(4):
        tools = match(dump(), '^Pen$|^Pan$|^Eraser$|^Lasso$|^Ruler$|^Text$')
        if hits or not tools:
            break
        sh(f'input swipe 900 {tools[0].y} 200 {tools[0].y} 300')
        time.sleep(0.8)
        hits = match(dump(), '^AI Chats$')
    if not hits:
        raise RuntimeError('no AI Chats on a phone')
    tap(hits[0])
    time.sleep(1)
    shot('phone-chats')
    press('^New chat$')
    ask('Explain fringe width')
    time.sleep(2)
    shot('phone-answering')
    answered()
    time.sleep(1)
    shot('phone-answer')
    press('^AI Settings$')
    time.sleep(1)
    shot('phone-ai-settings')
    sh('wm size reset; wm density reset')
    time.sleep(2)


@stage('old')
def ai_on_an_old_android():
    """Read off the screen only while no field has a caret in it."""
    press('^New$')
    press('^New Note$')
    time.sleep(1.5)
    press('^Create$')
    time.sleep(3)
    press('^AI Chats$')
    time.sleep(1)
    press('^AI Settings$')
    time.sleep(1)
    fill(0, 'nvapi-standin')
    press('^Select model$')
    time.sleep(4)
    shot('models')
    fill(-1, 'nemo 120')
    shot('models-nemo-120')
    back()
    for _ in range(4):
        if match(dump(), '^Save$'):
            break
        sh('input swipe 900 650 900 250 300')
        time.sleep(0.8)
    press('^Save$')
    time.sleep(1)
    for text, button in (('Explain fringe width', '^Send$'), ('A blue and yellow sky', '^Gen Image$')):
        nodes = dump()
        go, history = match(nodes, button)[0], match(nodes, '^Chat history$')[0]
        fill(-1, text, lines=True)
        tap(go)
        for i in range(3):
            time.sleep(1.5)
            shot(f'answering-{i}', texts=False)
        time.sleep(12)
        shot('answered', texts=False)
        tap(history)
        time.sleep(1)
        shot('history')
        press('^Explain fringe width')
        time.sleep(2)
        shot('chat-again')
    back()
    for _ in range(3):
        if match(dump(), '^New$'):
            break
        back()


# ---- From the version before

def install(apk, *how):
    r = subprocess.run(['adb', 'install', *how, apk], capture_output=True, timeout=240)
    return (r.stdout + b' ' + r.stderr).decode(errors='replace').strip().replace('\n', ' ')[-300:]


def threads():
    """Seconds of processor time each of the app's threads has used."""
    out = {}
    for line in sh(f'cat /proc/{alive()}/task/*/stat 2>/dev/null').split('\n'):
        m = re.match(r'(\d+) \((.*)\) \S+ (.*)', line)
        if m:
            f = m.group(3).split()
            out[m.group(1), m.group(2)] = (int(f[10]) + int(f[11])) / 100
    return out


def frame_times():
    """How long the last frames kept the main thread, and the one that draws, in milliseconds."""
    ui, draw = [], []
    for block in sh(f'dumpsys gfxinfo {PKG} framestats').split('---PROFILEDATA---')[1::2]:
        lines = [l.rstrip(',').split(',') for l in block.strip().split('\n')]
        at = {n: i for i, n in enumerate(lines[0])}
        for l in lines[1:]:
            try:
                v = lambda n: int(l[at[n]])
                if l[0] == '0' and v('FrameCompleted') > 0:
                    ui.append((v('SyncQueued') - v('HandleInputStart')) / 1e6)
                    draw.append((v('FrameCompleted') - v('SyncStart')) / 1e6)
            except (KeyError, IndexError, ValueError):
                pass
    of = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(len(xs) * p))] if xs else 0
    return f'{len(ui)} frames: main thread {of(ui, .5):.1f} ms, 90th {of(ui, .9):.1f}; drawing {of(draw, .5):.1f} ms, 90th {of(draw, .9):.1f}'


def measured(what, name):
    """Does what, then says what it cost."""
    sh(f'dumpsys gfxinfo {PKG} reset')
    before, t = threads(), time.time()
    what()
    after, took = threads(), time.time() - t
    used = sorted(((s - before.get(k, 0), k[1]) for k, s in after.items()), reverse=True)
    memory = re.search(r'TOTAL(?: PSS)?:?\s+(\d+)', sh(f'dumpsys meminfo {PKG}'))
    say(f'  {name}: {sum(u for u, _ in used):.1f}s of processor in {took:.1f}s (' + ', '.join(f'{n} {u:.2f}' for u, n in used[:6] if u > 0.03) +
        f'), memory {int(memory.group(1)) // 1024 if memory else "?"} MB, {frame_times()}')


def idle(name):
    time.sleep(3)
    measured(lambda: time.sleep(8), name + ', left alone')


def scrolled(name):
    def go():
        for y1, y2 in ((650, 250), (650, 250), (650, 250), (250, 650), (650, 250), (250, 650)):
            sh(f'input swipe 770 {y1} 770 {y2} 250')
            time.sleep(0.5)
    measured(go, name)


def secret_menu(name):
    """The two long lists there."""
    n = max(wait('^Notepad$'), key=lambda n: n.x)
    sh(f'input tap {n.x} {n.y}; input tap {n.x} {n.y}; input tap {n.x} {n.y}')
    time.sleep(1.2)
    press('^GitHub$')
    time.sleep(0.5)
    t = time.time()
    press('^IIT-JEE-Materials$')
    hits = wait(r'\d+ PDF|limit|ould not|ailed', 60)
    say(f'  {name} scan: {time.time() - t:.1f}s, {hits[0].text[:90] if hits else None}')
    if len([n for n in dump() if 'EditText' in n.cls]) > 2:
        fill(-1, 'e')
        keyboard_away()
    shot(name + '-github')
    scrolled(name + ' GitHub list')
    press('^Study Tube$')
    look_for('wave optics class 12 physics')
    shot(name + '-tube')
    scrolled(name + ' lecture list')
    idle(name + ' lecture list')


def starts(name):
    took = [int((re.search(r'TotalTime: (\d+)', sh(f'am start -S -W -n {PKG}/com.xnotes.MainActivity')) or [0, 0])[1]) for _ in range(6)]
    say(f'  {name} starts in ' + ' '.join(map(str, took)) + ' ms')


def a_long_answer(name):
    """The same question to both versions, and the cost of its answer."""
    press('^New chat$')
    fill(-1, 'Explain fringe width in detail', lines=True)
    keyboard_away()
    send = match(dump(), '^Send$')[0]

    def go():
        tap(send)
        time.sleep(14)
    measured(go, name)


@stage('upgrade')
def as_downloaded():
    """Whether Android puts the new APK over the one people have, just as both are published."""
    say('  old: ' + install('old/old.apk', '-g'))
    say('  new over it: ' + install('apk/Notepad-All-Versions-com.zui.notes.apk', '-g', '-r'))
    sh(f'pm uninstall {PKG}')


@stage('upgrade')
def the_old_app():
    """The same two signed alike, to see the new one take over what the old one kept."""
    say('  old: ' + install('same/old.apk', '-g'))
    launch()
    press('^Use App Storage$', 40)
    time.sleep(1.5)
    press('^New$')
    press('^New Note$')
    time.sleep(1.5)
    press('^Create$')
    time.sleep(3)
    press('^Pen$')
    for i in range(5):
        sh(f'input stylus swipe {330 + i * 60} 250 {360 + i * 60} 330 120; input stylus swipe {360 + i * 60} 330 {390 + i * 60} 250 120')
    time.sleep(1)
    shot('old-note', texts=False)
    idle('old note')
    press('^AI Chats$')
    time.sleep(1)
    press('^AI Settings$')
    time.sleep(1)
    fill(0, 'nvapi-standin')
    time.sleep(3)
    shot('old-settings')
    for _ in range(4):
        if match(dump(), '^Save$'):
            break
        sh('input swipe 900 650 900 250 300')
        time.sleep(0.8)
    press('^Save$')
    time.sleep(1)
    fill(-1, 'Explain fringe width')
    press('^Send$')
    answered()
    time.sleep(1)
    shot('old-answer')
    a_long_answer('old answer')
    shot('old-long-answer', texts=False)
    idle('old chat')
    for _ in range(4):
        if match(dump(), '^New$'):
            break
        back()
    shot('old-home')
    idle('old home')
    try:
        secret_menu('old')
    except RuntimeError as e:
        say(f'  the old secret menu: {e!r}')
    starts('old')


@stage('upgrade')
def the_new_app():
    say('  new over it: ' + install('same/new.apk', '-g', '-r'))
    say('  version: ' + ' '.join(re.findall(r'version(?:Name|Code)=\S+', sh(f'dumpsys package {PKG}'))[:2]))
    launch()
    time.sleep(2)
    shot('new-home')
    hits = match(dump(), 'untitled_1')
    if hits:
        tap((hits[0].x, hits[0].y - 90))
    time.sleep(3)
    shot('new-note', texts=False)
    idle('new note')
    press('^AI Chats$')
    time.sleep(3)
    shot('new-chats')
    hits = match(dump(), 'Explain fringe width')
    if hits:
        tap(hits[0])
        time.sleep(2)
        shot('old-chat-opened')
    fill(-1, 'And the wavelength?')
    press('^Send$')
    answered()
    time.sleep(1)
    shot('asked-with-the-new-app')
    say('  asked NVIDIA: ' + ' / '.join(l[9:140] for l in asked('api.nvidia')[-4:]))
    a_long_answer('new answer')
    shot('new-long-answer', texts=False)
    idle('new chat')
    for _ in range(4):
        if match(dump(), '^New$'):
            break
        back()
    idle('new home')
    secret_menu('new')
    watch()
    follow(4)
    shot('video-after-the-upgrade', texts=False)
    idle('new video')
    starts('new')
