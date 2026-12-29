import re, glob, os
F = chr(96) * 3                       # the three marks round a code block
for md in sorted(glob.glob('*.md')):
    s = open(md, encoding='utf-8').read()
    for path, code in re.findall(r'^#### file: (\S+)\n' + F + r'\w*\n(.*?)\n' + F + '$', s, re.M | re.S):
        path = os.path.normpath(path); assert not path.startswith(('/', '..'))
        os.makedirs(os.path.dirname(path) or '.', exist_ok=True); open(path, 'w', encoding='utf-8').write(code + '\n')
        if path.endswith('.sh'): os.chmod(path, 0o755)
        print(path)
