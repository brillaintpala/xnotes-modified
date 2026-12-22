"""Stands in for the services the app cannot be tried against from a test machine: YouTube refuses to
send it videos, and NVIDIA wants a key. Media, captions and answers are made here.

standin.py media DIR     makes the media
standin.py serve DIR     answers on 127.0.0.1:8899"""
import base64, glob, http.server, json, os, re, shutil, socket, struct, subprocess, sys, threading, time, urllib.parse

PORT = 8899
SECONDS = 300
# itag, codec, width, height, name of the size
PICTURES = [
    (160, 'avc', 256, 144, '144p'), (134, 'avc', 640, 360, '360p'), (244, 'vp9', 854, 480, '480p'),
    (136, 'avc', 1280, 720, '720p'), (137, 'avc', 1920, 1080, '1080p'),
]
SOUNDS = [('en-IN', 'English original', 4, 440), ('hi', 'Hindi', 3, 880)]


def ffmpeg():
    if shutil.which('ffmpeg'):
        return 'ffmpeg'
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()


def make(folder):
    os.makedirs(folder, exist_ok=True)
    ff = [ffmpeg(), '-hide_banner', '-loglevel', 'error', '-y']
    fonts = [f for f in glob.glob('/usr/share/fonts/**/*.ttf', recursive=True) if 'DejaVuSans' in f]
    for itag, codec, w, h, name in PICTURES:
        out = f'{folder}/{itag}.' + ('webm' if codec == 'vp9' else 'mp4')
        if os.path.exists(out):
            continue
        label = f",drawtext=fontfile={fonts[0]}:text='{name} {codec}':fontsize=h/9:x=(w-tw)/2:y=h*0.72:fontcolor=white:box=1:boxcolor=black" if fonts else ''
        source = ['-f', 'lavfi', '-i', f'testsrc=size={w}x{h}:rate=30', '-t', str(SECONDS), '-vf', 'format=yuv420p' + label, '-g', '150']
        if codec == 'vp9':
            how = ['-c:v', 'libvpx-vp9', '-deadline', 'realtime', '-cpu-used', '8', '-row-mt', '1', '-b:v', '400k', '-cues_to_front', '1']
        else:
            how = ['-c:v', 'libx264', '-preset', 'veryfast', '-crf', '30', '-keyint_min', '150', '-sc_threshold', '0', '-movflags', '+frag_keyframe+empty_moov+default_base_moof+global_sidx']
        subprocess.run(ff + source + how + [out], check=True)
    for lang, _, _, tone in SOUNDS:
        out = f'{folder}/140.{lang}.mp4'
        if not os.path.exists(out):
            subprocess.run(ff + ['-f', 'lavfi', '-i', f'sine=frequency={tone}:beep_factor=3:sample_rate=44100', '-t', str(SECONDS), '-ac', '2', '-c:a', 'aac', '-b:a', '128k',
                                 '-movflags', '+empty_moov+default_base_moof+global_sidx', '-frag_duration', '5000000', out], check=True)
    if not os.path.exists(f'{folder}/drawn.jpg'):
        subprocess.run(ff + ['-f', 'lavfi', '-i', 'gradients=size=512x512:c0=0x3355ff:c1=0xffcc33:duration=1:speed=0.00001', '-frames:v', '1', f'{folder}/drawn.jpg'], check=True)


def boxes(data):
    p = 0
    while p + 8 <= len(data):
        size, kind = struct.unpack('>I4s', data[p:p + 8])
        yield kind, p, size
        p += size


def ebml(data, p):
    """An element of a WebM file: its id, where its content starts and how long that is."""
    n = next(i for i in range(1, 5) if data[p] & (0x80 >> (i - 1)))
    ident = data[p:p + n].hex()
    p += n
    n = next(i for i in range(1, 9) if data[p] & (0x80 >> (i - 1)))
    size = int.from_bytes(data[p:p + n], 'big') & ((1 << (7 * n)) - 1)
    return ident, p + n, size


def index(path):
    """Where a file's header ends and where the index of its segments is."""
    data = open(path, 'rb').read(200000)
    if path.endswith('.mp4'):
        _, at, size = next(b for b in boxes(data) if b[0] == b'sidx')
        return at - 1, at, at + size - 1
    _, p, size = ebml(data, 0)
    _, p, _ = ebml(data, p + size)
    while True:
        ident, content, size = ebml(data, p)
        if ident == '1c53bb6b':  # Cues
            return p - 1, p, content + size - 1
        p = content + size


class Standin:
    def __init__(self, folder):
        self.folder = folder
        self.turn = 1       # addresses of an earlier turn are refused, as YouTube's are after some hours
        self.decide = 200   # what the decision models answer with
        self.video = ''
        self.files = {}
        for itag, codec, w, h, name in PICTURES:
            path = f'{folder}/{itag}.' + ('webm' if codec == 'vp9' else 'mp4')
            mime = 'video/webm; codecs="vp9"' if codec == 'vp9' else 'video/mp4; codecs="%s"' % {144: 'avc1.64000c', 360: 'avc1.64001e', 720: 'avc1.64001f', 1080: 'avc1.640028'}[h]
            self.files[str(itag)] = (path, dict(itag=itag, mimeType=mime, width=w, height=h, fps=30, qualityLabel=name))
        for lang, label, kind, _ in SOUNDS:
            part = lambda n, text: bytes([n * 8 + 2, len(text)]) + text
            tag = base64.b64encode(b''.join(part(1, part(1, k) + part(2, v)) for k, v in ((b'acont', b'original' if kind == 4 else b'dubbed'), (b'lang', lang.encode())))).decode()
            extra = dict(itag=140, mimeType='audio/mp4; codecs="mp4a.40.2"', audioSampleRate='44100', audioChannels=2, xtags=tag,
                         audioTrack=dict(displayName=label, id=f'{lang}.{kind}', audioIsDefault=kind == 4))
            self.files[f'140.{lang}'] = (f'{folder}/140.{lang}.mp4', extra)

    def player(self, video):
        self.video = video
        formats = []
        for name, (path, about) in self.files.items():
            header, start, end = index(path)
            size = os.path.getsize(path)
            url = f'https://rr1---sn-standin.googlevideo.com/videoplayback?expire=1999999999&itag={about["itag"]}&file={name}&turn={self.turn}&c=VISIONOS&cver=1.04'
            formats.append(dict(about, url=url, bitrate=size * 8 // SECONDS * 5 // 4, averageBitrate=size * 8 // SECONDS, contentLength=str(size), approxDurationMs=str(SECONDS * 1000),
                                initRange=dict(start='0', end=str(header)), indexRange=dict(start=str(start), end=str(end)), lastModified='1735339010343492'))
        captions = [dict(baseUrl=f'https://www.youtube.com/api/timedtext?v={video}&lang=en', name=dict(runs=[dict(text='English')]), vssId='.en', languageCode='en', isTranslatable=True, trackName='')]
        return dict(
            responseContext={}, playabilityStatus=dict(status='OK', playableInEmbed=True),
            streamingData=dict(expiresInSeconds='21540', adaptiveFormats=formats),
            captions=dict(playerCaptionsTracklistRenderer=dict(captionTracks=captions, translationLanguages=[dict(languageCode='hi', languageName=dict(runs=[dict(text='Hindi')]))])),
            videoDetails=dict(videoId=video, title='Stand-in lecture', lengthSeconds=str(SECONDS), channelId='UCBa659QWEk1AI4Tg--mrJ2A', isOwnerViewing=False, shortDescription='Made for a test.',
                              isCrawlable=True, thumbnail=dict(thumbnails=[dict(url=f'https://i.ytimg.com/vi/{video}/hqdefault.jpg', width=480, height=360)]),
                              allowRatings=True, viewCount='1234', author='Stand-in', isPrivate=False, isUnpluggedCorpus=False, isLiveContent=False),
        )

    def captions(self, query):
        to = query.get('tlang', [''])[0]
        if to == 'ml':
            return 429, 'text/html', b''  # as YouTube does when it is asked often, so the app's own way of translating is seen
        line = {'hi': 'प्रकाश एक तरंग की तरह चलता है, पंक्ति %d'}.get(to, 'Light spreads out as a wave, line %d of the lecture')
        events = [dict(tStartMs=i * 5000 + 500, dDurationMs=4300, segs=[dict(utf8=line % (i + 1))]) for i in range(SECONDS // 5)]
        return 200, 'application/json', json.dumps(dict(events=events), ensure_ascii=False).encode()


ANSWER = """**Young's double slit** splits one beam into two that overlap, so the screen shows bright and dark fringes.

The path difference at a point $y$ on the screen is $\\Delta = \\dfrac{y d}{D}$, and a bright fringe needs

$$ y_n = \\frac{n \\lambda D}{d}, \\qquad n = 0, 1, 2, \\dots $$

| Quantity | Symbol | Value |
|---|---|---|
| Slit gap | $d$ | 0.5 mm |
| Distance to the screen | $D$ | 1.0 m |
| Wavelength | $\\lambda$ | 600 nm |

1. Put the values in: $\\beta = \\dfrac{\\lambda D}{d}$
2. That gives $\\beta = 1.2 \\times 10^{-3}$ m

```python
beta = 600e-9 * 1.0 / 0.5e-3
print(beta)  # 0.0012
```

So the fringes are **1.2 mm** apart."""


PAGE = """<html><head><meta name=viewport content="width=device-width"></head><body style="font:18px sans-serif">
<h2>A page of books</h2><p><a href="/book/1">A book</a></p><p><a href="https://files.standin.test/d3/Wave%20Optics%20Notes.pdf?token=1">Wave Optics Notes (PDF)</a></p>
<p><a href="https://elsewhere.test/">Another site</a></p><div style="height:900px"></div>
<p><input placeholder="Search the books" style="font:18px sans-serif;width:300px"></p><p>The end of the page</p></body></html>"""


def pdf(pages, padding):
    """A PDF of a few pages with a line of text on each, made larger by a comment."""
    objects = ['<< /Type /Catalog /Pages 2 0 R >>', '<< /Type /Pages /Kids [%s] /Count %d >>' % (' '.join(f'{4 + 2 * i} 0 R' for i in range(pages)), pages),
               '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>']
    for i in range(pages):
        text = f'BT /F1 28 Tf 60 740 Td (Wave Optics Notes, page {i + 1}) Tj ET'
        objects.append(f'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents {5 + 2 * i} 0 R >>')
        objects.append(f'<< /Length {len(text)} >>\nstream\n{text}\nendstream')
    out = b'%PDF-1.4\n%' + b'x' * padding + b'\n'
    places = []
    for n, body in enumerate(objects, 1):
        places.append(len(out))
        out += f'{n} 0 obj\n{body}\nendobj\n'.encode()
    start = len(out)
    out += f'xref\n0 {len(objects) + 1}\n0000000000 65535 f \n'.encode() + b''.join(b'%010d 00000 n \n' % p for p in places)
    return out + f'trailer << /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{start}\n%%EOF\n'.encode()


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    s = None

    def log_message(self, *a):
        pass

    def send(self, code, kind, body):
        if not isinstance(body, bytes):
            body = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def answer(self):
        s = self.s
        size = int(self.headers.get('Content-Length') or 0)
        raw = self.rfile.read(size)
        url = urllib.parse.urlparse(self.path)
        q = urllib.parse.parse_qs(url.query)
        path = url.path
        if path == '/control':
            for k, v in q.items():
                setattr(s, k, type(getattr(s, k))(v[0]))
            return self.send(200, 'application/json', dict(turn=s.turn, decide=s.decide))
        if path == '/youtubei/v1/player':
            return self.send(200, 'application/json', s.player(json.loads(raw)['videoId']))
        if path == '/videoplayback':
            if int(q['turn'][0]) != s.turn:
                return self.send(403, 'text/plain', b'')
            file, about = s.files[q['file'][0]]
            data = open(file, 'rb')
            if 'range' in q:
                a, b = q['range'][0].split('-')
                data.seek(int(a))
                body = data.read(int(b) - int(a) + 1) if b else data.read()
            else:
                body = data.read()
            return self.send(200, about['mimeType'].split(';')[0], body)
        if path == '/api/timedtext':
            return self.send(*s.captions(q))
        if path.startswith('/api/skipSegments/'):
            mark = dict(category='sponsor', actionType='skip', segment=[40.0, 60.5], UUID='x', videoDuration=SECONDS, locked=0, votes=3, description='')
            return self.send(200, 'application/json', [dict(videoID='AAAAAAAAAAA', hash='0', segments=[]), dict(videoID=s.video, hash='0', segments=[mark])])
        if path == '/v1/systemone':
            if s.decide != 200:
                return self.send(s.decide, 'application/json', dict(detail='Authorization failed'))
            state = json.loads(raw)['state'].lower()
            return self.send(200, 'application/json', dict(answers=dict(answer=dict(noul=0.97 if re.search('physics|optic|lecture|class', state) else 0.08))))
        if path == '/v1/chat/completions':
            return self.chat(json.loads(raw))
        if path.startswith('/v1/genai/'):
            return self.send(200, 'application/json', dict(artifacts=[dict(base64=base64.b64encode(open(f'{s.folder}/drawn.jpg', 'rb').read()).decode(), finishReason='SUCCESS', seed=1)]))
        if self.headers.get('X-Was') == 'annas-archive.is':
            return self.send(200, 'text/html', PAGE.encode())
        if path.endswith('.pdf'):
            data = pdf(4, 3000000)
            self.send_response(200)
            self.send_header('Content-Type', 'application/pdf')
            self.send_header('Content-Length', str(len(data)))
            self.end_headers()
            try:
                for i in range(0, len(data), 60000):  # slowly, so the progress is seen
                    self.wfile.write(data[i:i + 60000])
                    time.sleep(0.15)
            except (BrokenPipeError, ConnectionResetError):
                print('download: the app hung up', flush=True)
            return
        self.send(404, 'application/json', dict(detail='not here'))

    def chat(self, body):
        asked = body['messages'][-1]['content']
        if not isinstance(asked, str):
            asked = ' '.join(p.get('text', '') for p in asked)
        if not body.get('stream'):
            if asked.startswith('Title:'):
                text = 'YES' if re.search('physics|optic|lecture|class', asked.lower()) else 'NO'
            else:
                text = '\n'.join(re.sub(r'^(\d+)\. .*', r'\1. പ്രകാശം ഒരു തരംഗമായി പരക്കുന്നു, വരി \1', l) for l in asked.split('\n'))
            return self.send(200, 'application/json', dict(choices=[dict(message=dict(role='assistant', content=text))]))
        roles = [m['role'] for m in body['messages'] if m['role'] != 'system']
        print('chat: ' + ' '.join(roles) + ' | ' + asked[:120].replace('\n', ' / '), flush=True)
        if any(a == b for a, b in zip(roles, roles[1:])):  # as Gemma's and Mistral's templates do
            return self.send(400, 'application/json', dict(detail='Conversation roles must alternate user/assistant/user/assistant/...'))
        if 'refuse' in asked and 'again' not in asked:
            return self.send(500, 'application/json', dict(detail='Something went wrong here.'))
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.send_header('Transfer-Encoding', 'chunked')
        self.end_headers()

        def event(data):
            line = f'data: {data if isinstance(data, str) else json.dumps(data, ensure_ascii=False)}\n\n'.encode()
            self.wfile.write(b'%x\r\n%s\r\n' % (len(line), line))
            self.wfile.flush()

        def delta(**d):
            event(dict(id='x', object='chat.completion.chunk', model=body['model'], choices=[dict(index=0, delta=d, finish_reason=None)]))

        try:
            if body.get('chat_template_kwargs', {}).get('thinking'):
                for word in 'The user asks about interference. I should give the fringe width and an example.'.split(' '):
                    delta(reasoning_content=word + ' ')
                    time.sleep(0.05)
            for part in range(2 if 'long' in asked else 1):
                pieces = re.findall(r'\S+\s*|\s+', ANSWER)
                for i, piece in enumerate(pieces):
                    if 'break off' in asked and i > len(pieces) // 3:
                        self.close_connection = True
                        self.connection.shutdown(socket.SHUT_RDWR)
                        return
                    delta(content=piece)
                    time.sleep(0.03)
                if part == 0 and 'long' in asked:  # a pause, in which the screen can be read while it still answers
                    for _ in range(90):
                        time.sleep(1)
                        self.wfile.write(b'3\r\n:\n\n\r\n')
                        self.wfile.flush()
            event(dict(id='x', object='chat.completion.chunk', model=body['model'], choices=[], usage=dict(prompt_tokens=120, completion_tokens=240, total_tokens=360)))
            event('[DONE]')
            self.wfile.write(b'0\r\n\r\n')
        except (BrokenPipeError, ConnectionResetError):
            print('chat: the app hung up', flush=True)

    do_GET = do_POST = answer


def serve(folder):
    Handler.s = Standin(folder)
    http.server.ThreadingHTTPServer(('127.0.0.1', PORT), Handler).serve_forever()


if __name__ == '__main__':
    {'media': make, 'serve': serve}[sys.argv[1]](sys.argv[2])
