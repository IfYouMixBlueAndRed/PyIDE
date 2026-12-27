import bdb, json, os, sys, traceback, types

def short(value):
    try:
        text = repr(value)
    except Exception:
        text = '<unprintable>'
    return text[:120]

def node(name, value, depth=0):
    children = []
    try:
        if depth < 2:
            if isinstance(value, dict):
                pairs = [(short(k), v) for k, v in list(value.items())[:30]]
            elif isinstance(value, (list, tuple, set)):
                pairs = [(str(i), v) for i, v in enumerate(list(value)[:30])]
            elif hasattr(value, '__dict__') and not isinstance(value, (type, types.FunctionType, types.ModuleType)):
                pairs = list(vars(value).items())[:30]
            else:
                pairs = []
            children = [node(k, v, depth + 1) for k, v in pairs]
    except Exception:
        pass
    return [name, short(value), children]

def send(info):
    print('\x1e' + json.dumps(info) + '\x1f', end='', flush=True)

class Debugger(bdb.Bdb):
    def __init__(self, path, lines):
        super().__init__()
        self.folder = os.environ['PYIDE_ROOT'] + os.sep
        self.lines = lines
        self.first = True

    def stop_here(self, frame):
        # Never pause inside library code
        return frame.f_code.co_filename.startswith(self.folder) and super().stop_here(frame)

    def user_line(self, frame):
        if self.first:
            self.first = False
            if self.lines and (frame.f_code.co_filename, frame.f_lineno) not in self.lines:
                self.set_continue()
                return
        items = [node(k, v) for k, v in list(frame.f_locals.items())
                 if not k.startswith('__') and not isinstance(v, types.ModuleType)]
        info = {'line': frame.f_lineno, 'file': os.path.relpath(frame.f_code.co_filename, os.environ['PYIDE_ROOT']),
                'func': frame.f_code.co_name, 'vars': items[:40]}
        send(info)
        while True:
            command = sys.stdin.readline().rstrip('\n')
            if command == 'step':
                return self.set_step()
            if command == 'next':
                return self.set_next(frame)
            if command == 'out':
                return self.set_return(frame)
            if command == 'go':
                return self.set_continue()
            if command.startswith('p '):
                try:
                    send({'result': node(command[2:], eval(command[2:], frame.f_globals, frame.f_locals))})
                except Exception as e:
                    print(type(e).__name__ + ': ' + str(e), flush=True)
            elif not command:
                return self.set_quit()

path = sys.argv[1]
root = os.environ['PYIDE_ROOT']
lines = {(os.path.join(root, f), n) for f, ns in json.loads(sys.argv[2]).items() for n in ns}
sys.argv = [path]
sys.path[0] = os.path.dirname(path)
with open(path, encoding='utf-8') as f:
    code = compile(f.read(), path, 'exec')
debugger = Debugger(path, lines)
for name, n in lines:
    debugger.set_break(name, n)
main = types.ModuleType('__main__')
main.__file__ = path
sys.modules['__main__'] = main
try:
    debugger.run(code, main.__dict__)
except SystemExit:
    raise
except BaseException as e:
    tb = e.__traceback__
    while tb and tb.tb_frame.f_code.co_filename != path:
        tb = tb.tb_next
    traceback.print_exception(type(e), e, tb)
    sys.exit(1)
