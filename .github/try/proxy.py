"""For mitmdump: hands the requests the stand-in answers to it, lets everything else through, and notes it all down."""
import json, re, time
from mitmproxy import ctx, http

STANDIN = [
    (r'^youtubei\.googleapis\.com$', r'^/youtubei/v1/player'),
    (r'googlevideo\.com$', r''),
    (r'^www\.youtube\.com$', r'^/api/timedtext'),
    (r'^integrate\.api\.nvidia\.com$', r'^/v1/(systemone|chat/completions)'),
    (r'^ai\.api\.nvidia\.com$', r''),
    (r'^annas-archive\.is$', r''),
    (r'\.test$', r''),
]
# What the real service answers is noted down first, to compare the stand-in's answer with.
ALSO_ASKED = [(r'^sponsor\.ajay\.app$', r'')]
QUIET = r'(\.google|googleapis|gstatic|ggpht|ytimg|gvt\d|app-measurement|android)\.com$'
LOG = open('out/requests.txt', 'a')


def note(line):
    LOG.write(time.strftime('%H:%M:%S ') + line + '\n')
    LOG.flush()


def named(flow, rules):
    return any(re.search(h, flow.request.pretty_host) and re.search(p, flow.request.path) for h, p in rules)


class Proxy:
    def load(self, loader):
        ctx.options.connection_strategy = 'lazy'

    def request(self, flow: http.HTTPFlow):
        r = flow.request
        flow.metadata['was'] = f'{r.method} {r.pretty_host}{r.path[:150]}'
        if r.pretty_host == 'integrate.api.nvidia.com' and r.path.startswith('/v1/models'):
            r.headers.pop('authorization', None)  # the list is open to anyone, a made-up key is not welcome
        if named(flow, STANDIN):
            flow.metadata['standin'] = True
            r.headers['x-was'] = r.pretty_host
            r.scheme, r.host, r.port = 'http', '127.0.0.1', 8899

    def responseheaders(self, flow: http.HTTPFlow):
        if re.match('text/event-stream|application/pdf', flow.response.headers.get('content-type', '')) and flow.metadata.get('standin'):
            flow.response.stream = True

    async def response(self, flow: http.HTTPFlow):
        a = flow.response
        host = flow.metadata['was'].split(' ')[1].split('/')[0]
        size = 'streamed' if a.stream else f'{len(a.raw_content or b"")}B'
        who = 'stand-in' if flow.metadata.get('standin') else 'real'
        extra = ''
        if who == 'real' and re.search(r'tavily|sponsor\.ajay|integrate\.api\.nvidia', host):
            extra = ' ' + re.sub(r'\s+', ' ', a.get_text(strict=False) or '')[:700]
        if any(re.search(h, host) for h, _ in ALSO_ASKED):
            import urllib.request
            a.status_code = 200
            a.headers['content-type'] = 'application/json'
            a.headers.pop('content-encoding', None)
            a.content = urllib.request.urlopen('http://127.0.0.1:8899' + flow.request.path).read()
        if who == 'real' and re.search(QUIET, host) and a.status_code < 400:
            return
        note(f'{a.status_code} {who} {flow.metadata["was"]} {size}{extra}')

    def error(self, flow: http.HTTPFlow):
        note(f'ERR {flow.metadata.get("was")} {flow.error}')


addons = [Proxy()]
