# MPyIDE's turtle: the common commands, drawn on the app's own canvas
import atexit, heapq, json, math, os, select, sys, threading, time

if sys.stdout.isatty():
    raise ImportError('turtle drawing works with the Run button, not in the terminal')

_out, _buf, _lock, _mode = sys.__stdout__, [['new']], threading.RLock(), [1.0]
_tracing = [True]
_keys, _clicks, _timers, _alive = {}, [], [], [True]

def _flush():
    with _lock:
        while _buf:
            # Writes under 4096 bytes cannot be split apart by a print()
            count, size = 0, 0
            for op in _buf:
                size += len(json.dumps(op)) + 2
                if count and size > 3900:
                    break
                count += 1
            part = _buf[:count]
            del _buf[:count]
            _out.write('\x1e' + json.dumps({'turtle': part}) + '\x1f')
            _out.flush()

def _emit(*op):
    with _lock:
        _buf.append(list(op))

def _pump():
    while True:
        time.sleep(0.05)
        if _tracing[0]:
            _flush()

threading.Thread(target=_pump, daemon=True).start()
atexit.register(_flush)

def _color(c):
    if len(c) == 1:
        c = c[0]
    if isinstance(c, str):
        return c if c.startswith('#') else c.replace(' ', '')
    k = 255 / _mode[0]
    return '#%02x%02x%02x' % tuple(max(0, min(255, round(v * k))) for v in c)

def _listening():
    _emit('ev', sorted({k for k, _ in _keys}), bool(_clicks))

def _bind_key(kind, fun, key):
    if key is None:
        return
    if fun:
        _keys[key, kind] = fun
    else:
        _keys.pop((key, kind), None)
    _listening()

def _bind_click(owner, fun, add):
    if not fun or not add:
        _clicks[:] = [c for c in _clicks if c[0] is not owner]
    if fun:
        _clicks.append((owner, fun))
    _listening()

def _dispatch(line):
    try:
        e = json.loads(line)
        kind = e['e']
    except (ValueError, KeyError, TypeError):
        return
    if kind == 'key':
        for part in ('press', 'release'):
            fun = _keys.get((e['k'], part))
            if fun:
                fun()
    elif kind == 'click':
        x, y = e['x'], e['y']
        for owner, fun in list(_clicks):
            if owner is None or (owner._shown and owner.distance(x, y) <= 10 * max(owner._size)):
                fun(x, y)

class Turtle:
    _count = 0

    def __init__(self):
        Turtle._count += 1
        self._id = Turtle._count
        self._reset_state()
        self._cursor()

    def _reset_state(self):
        self._x = self._y = self._h = 0.0
        self._down = self._shown = True
        self._pen = self._fill = 'white'
        self._width, self._speed = 1, 3
        self._path, self._lines = None, []
        self._shape, self._size = 'classic', (1, 1)

    def _cursor(self):
        color = self._pen if self._shape in ('classic', 'arrow') else self._fill
        _emit('cur', self._id, self._x, self._y, self._h, self._shown, color, self._shape, *self._size)

    def _wait(self):
        self._cursor()
        if _tracing[0] and 0 < self._speed < 11:
            time.sleep((11 - self._speed) * 0.008)

    def goto(self, x, y=None):
        if y is None:
            x, y = x
        if self._down:
            line = ['l', self._x, self._y, x, y, self._pen, self._width, self._id]
            _emit(*line)
            if self._path is not None:
                self._lines.append(line)
        self._x, self._y = float(x), float(y)
        if self._path is not None:
            self._path.append([self._x, self._y])
        self._wait()

    def forward(self, d):
        a = math.radians(self._h)
        self.goto(self._x + d * math.cos(a), self._y + d * math.sin(a))

    def backward(self, d):
        self.forward(-d)

    def left(self, a):
        self._h = (self._h + a) % 360
        self._wait()

    def right(self, a):
        self.left(-a)

    def setheading(self, a):
        self._h = a % 360
        self._wait()

    def setx(self, x):
        self.goto(x, self._y)

    def sety(self, y):
        self.goto(self._x, y)

    def home(self):
        self.goto(0, 0)
        self.setheading(0)

    def circle(self, radius, extent=360, steps=None):
        n = steps or max(1, int(min(11 + abs(radius) / 6, 59) * abs(extent) / 360) + 1)
        turn = extent / n
        step = 2 * radius * math.sin(math.radians(turn / 2))
        if radius < 0:
            step, turn = -step, -turn
        self._h += turn / 2
        for i in range(n):
            self.forward(step)
            self._h += turn if i < n - 1 else turn / 2
        self._h %= 360
        self._cursor()

    def penup(self):
        self._down = False

    def pendown(self):
        self._down = True

    def isdown(self):
        return self._down

    def pensize(self, w=None):
        if w is None:
            return self._width
        self._width = w

    def speed(self, s):
        names = {'fastest': 0, 'fast': 10, 'normal': 6, 'slow': 3, 'slowest': 1}
        self._speed = names.get(s, s)

    def pencolor(self, *c):
        if not c:
            return self._pen
        self._pen = _color(c)
        self._cursor()

    def fillcolor(self, *c):
        if not c:
            return self._fill
        self._fill = _color(c)
        self._cursor()

    def color(self, *c):
        if not c:
            return self._pen, self._fill
        if len(c) == 3:
            c = (c,)
        self.pencolor(c[0])
        self.fillcolor(c[-1])

    def begin_fill(self):
        self._path, self._lines = [[self._x, self._y]], []

    def end_fill(self):
        if self._path is None:
            return
        _emit('f', self._path, self._fill, self._id)
        for line in self._lines:  # keep the outline on top of the fill
            _emit(*line)
        self._path, self._lines = None, []

    def dot(self, size=None, *c):
        size = size or max(self._width + 4, self._width * 2)
        _emit('d', self._x, self._y, size, _color(c) if c else self._pen, self._id)

    def write(self, text, move=False, align='left', font=('Arial', 8, 'normal')):
        _emit('t', self._x, self._y, str(text), self._pen, font[1], align, self._id)

    def hideturtle(self):
        self._shown = False
        self._cursor()

    def showturtle(self):
        self._shown = True
        self._cursor()

    def position(self):
        return (self._x, self._y)

    def xcor(self):
        return self._x

    def ycor(self):
        return self._y

    def heading(self):
        return self._h

    def distance(self, x, y=None):
        if isinstance(x, Turtle):
            x, y = x.position()
        elif y is None:
            x, y = x
        return math.hypot(x - self._x, y - self._y)

    def shape(self, name=None):
        if name is None:
            return self._shape
        if name not in ('classic', 'arrow', 'turtle', 'circle', 'square', 'triangle'):
            raise ValueError("MPyIDE's turtle has no shape '%s'" % name)
        self._shape = name
        self._cursor()

    def shapesize(self, stretch_wid=None, stretch_len=None, outline=None):
        wid = stretch_wid or 1
        self._size = (wid, stretch_len or wid)
        self._cursor()

    def onclick(self, fun, btn=1, add=None):
        _bind_click(self, fun, add)

    def clear(self):
        _emit('c', self._id)

    def reset(self):
        _emit('c', self._id)
        self._reset_state()
        self._cursor()

    fd = forward
    bk = back = backward
    lt = left
    rt = right
    setpos = setposition = goto
    seth = setheading
    pu = up = penup
    pd = down = pendown
    width = pensize
    pos = position
    ht = hideturtle
    st = showturtle

class _Screen:
    def bgcolor(self, *c):
        _emit('bg', _color(c))

    def colormode(self, m=None):
        if m is None:
            return _mode[0]
        _mode[0] = m

    def tracer(self, n=None, delay=None):
        if n is not None:
            _tracing[0] = n != 0

    def update(self):
        _flush()

    def onscreenclick(self, fun, btn=1, add=None):
        _bind_click(None, fun, add)

    onclick = onscreenclick

    def onkey(self, fun, key):
        _bind_key('release', fun, key)

    onkeyrelease = onkey

    def onkeypress(self, fun, key=None):
        _bind_key('press', fun, key)

    def ontimer(self, fun, t=0):
        heapq.heappush(_timers, (time.monotonic() + t / 1000, id(fun), time.monotonic_ns(), fun))

    # Waits for taps, keys and timers; returns at once if none are set
    def mainloop(self, *a):
        pending = b''
        while _alive[0] and (_timers or _keys or _clicks):
            _flush()
            wait = max(0, _timers[0][0] - time.monotonic()) if _timers else None
            if select.select([0], [], [], wait)[0]:
                data = os.read(0, 4096)
                if not data:
                    break
                *lines, pending = (pending + data).split(b'\n')
                for line in lines:
                    _dispatch(line)
            now, due = time.monotonic(), []
            while _timers and _timers[0][0] <= now:
                due.append(heapq.heappop(_timers)[-1])
            for fun in due:
                if _alive[0]:
                    fun()
        _flush()

    done = mainloop

    def bye(self):
        _alive[0] = False
        _flush()

    def exitonclick(self):
        _bind_click(None, lambda x, y: self.bye(), True)
        self.mainloop()

    def title(self, *a):
        pass

    setup = listen = title

_screen = _Screen()

def Screen():
    return _screen

Pen = RawTurtle = Turtle
_default = None

def _turtle():
    global _default
    if _default is None:
        _default = Turtle()
    return _default

def __getattr__(name):
    if not name.startswith('_'):
        if hasattr(_Screen, name):
            return getattr(_screen, name)
        if hasattr(Turtle, name):
            return lambda *a, **k: getattr(_turtle(), name)(*a, **k)
    raise AttributeError("MPyIDE's turtle does not support '%s' yet" % name)

# Real names, so "from turtle import *" works
def _export(name):
    screen = hasattr(_Screen, name) and not hasattr(Turtle, name)
    def call(*a, **k):
        return getattr(_screen if screen else _turtle(), name)(*a, **k)
    globals()[name] = call

__all__ = ['Turtle', 'Pen', 'Screen']
for _n in [n for c in (Turtle, _Screen) for n in vars(c) if not n.startswith('_')]:
    _export(_n)
    __all__.append(_n)
