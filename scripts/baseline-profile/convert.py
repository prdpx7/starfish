"""Turns an ART profile dump (cmd package dump-profiles, API 31 text form) into baseline profile rules."""
import sys, re, collections
prim = {'void':'V','boolean':'Z','byte':'B','char':'C','short':'S','int':'I','long':'J','float':'F','double':'D'}
def desc(t):
    t = t.strip(); dims = 0
    while t.endswith('[]'): dims += 1; t = t[:-2]
    return '[' * dims + (prim[t] if t in prim else 'L' + t.replace('.', '/') + ';')
flags = collections.defaultdict(set); classes = set(); section = None
sig = re.compile(r'^(\S+) (.+)\.([^.(]+)\((.*)\)(\[.*\])?,?\s*$')
for line in open(sys.argv[1]):
    s = line.strip()
    if s.endswith('methods:') or s == 'classes:': section = s; continue
    if not line.startswith('\t\t') or section is None: continue
    if section == 'classes:':
        classes.add('L' + s.replace('.', '/') + ';'); continue
    m = sig.match(s.rstrip(', '))
    if not m: continue
    ret, cls, name, args, _ = m.groups()
    params = ''.join(desc(a) for a in args.split(', ') if a.strip())
    key = f"L{cls.replace('.', '/')};->{name}({params}){desc(ret)}"
    flags[key].add({'hot methods:':'H','startup methods:':'S','post startup methods:':'P'}[section])
skip = ('Ldev/starfish/',)  # our code is covered by the wildcard rule
out = []
for k in sorted(flags):
    if k.startswith(skip): continue
    out.append(''.join(f for f in 'HSP' if f in flags[k]) + k)
for c in sorted(classes):
    if not c.startswith(skip): out.append(c)
by = collections.Counter('/'.join(l.lstrip('HSP')[1:].split('/')[:2]) for l in out)
print(len(out), 'rules;', by.most_common(14), file=sys.stderr)
(sys.stdout if sys.argv[2] == '-' else open(sys.argv[2], 'w')).write('\n'.join(out) + '\n')
