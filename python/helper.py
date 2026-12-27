import ast, json, os, sys
out = os.fdopen(os.dup(1), 'w')
null = os.open(os.devnull, os.O_WRONLY)
os.dup2(null, 1)
os.dup2(null, 2)

try:
    import jedi
    from jedi.api.environment import InterpreterEnvironment
    from pyflakes.checker import Checker
    env = InterpreterEnvironment()
except Exception as e:
    print(json.dumps({'type': 'error', 'text': repr(e)}), file=out, flush=True)
    raise SystemExit

def check(code, path):
    try:
        tree = compile(code, path, 'exec', ast.PyCF_ONLY_AST)
        compile(code, path, 'exec')
    except SyntaxError as e:
        return [{'line': e.lineno or 1, 'text': e.msg}]
    found = sorted(Checker(tree, path).messages, key=lambda m: m.lineno)
    return [{'line': m.lineno, 'text': m.message % m.message_args} for m in found[:50]]

for row in sys.stdin:
    try:
        q = json.loads(row)
        r = {k: q[k] for k in ('type', 'id', 'path', 'line', 'col')}
        if q['type'] == 'check':
            r['problems'] = check(q['code'], q['path'])
        else:
            script = jedi.Script(q['code'], path=q['path'], environment=env)
            found = script.complete(q['line'], q['col'])[:40]
            r['items'] = [c.name for c in found]
            r['prefix'] = found[0].get_completion_prefix_length() if found else 0
        print(json.dumps(r), file=out, flush=True)
    except Exception:
        pass
