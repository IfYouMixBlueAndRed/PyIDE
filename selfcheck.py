# Checks that the screen and the Java code still match each other
import pathlib, re, sys
root = pathlib.Path(__file__).resolve().parent
h = (root / 'web/index.html').read_text(encoding='utf-8')
j = (root / 'src/com/pyide/app/MainActivity.java').read_text(encoding='utf-8')
bad = []
api = set(re.findall(r'@JavascriptInterface\s+public\s+[\w.<>\[\]]+\s+(\w+)\(', j))
bad += ['missing in Java: Py.' + n for n in set(re.findall(r'\bPy\.(\w+)', h)) - api]
ids = set(re.findall(r'\bid="([\w-]+)"', h)) | set(re.findall(r"\.id = '([\w-]+)'", h))
bad += ['missing element: ' + n for n in set(re.findall(r"\$\('([\w-]+)'\)", h)) - ids]
pages = set(re.findall(r'<section id="p-(\w+)"', h))
found = re.search(r"for\(const k of \[([^\]]*)\]\) \$\('p-' \+ k\)", h)
listed = set(re.findall(r'\w+', found.group(1))) if found else set()
bad += ['screen never opens: ' + n for n in pages - listed - {'editor'}]
bad += ['no such screen: ' + n for n in set(re.findall(r"go\('(\w+)'\)", h)) - pages]
funcs = set(re.findall(r'function (\w+)\(', h))
bad += ['button calls missing function: ' + n for n in set(re.findall(r'onclick="(\w+)\(', h)) - funcs - {'if'}]
print('\n'.join(bad) or 'selfcheck passed')
sys.exit(1 if bad else 0)
