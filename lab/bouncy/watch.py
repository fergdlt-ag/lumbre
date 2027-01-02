#!/usr/bin/env python3
"""Is there a known hole in the part of Bouncy Castle that we use? watch.py FILES VERSION COMMIT [SOURCE]

FILES: the classes that are left after R8, one in each line. Asks OSV, which collects the bulletins of everybody, about this version, by its name and by its commit: some bulletins know only the one, some only the other.
Each bulletin often names the files that its repair changed. If none of ours is among them, it is listed and nobody is called.
If one is, or if it names none, somebody has to look: silence must never mean "I could not tell".
With SOURCE, a clone of theirs: also says which of our files have changed in their latest version, in case a repair came without a bulletin."""
import json, re, subprocess, sys, urllib.request

ours = {l.strip().replace('.', '/') + '.java' for l in open(sys.argv[1]) if l.strip()}
version, commit = sys.argv[2:4]
HOME = 'https://github.com/bcgit/bc-java'


def ask(body):
    r = urllib.request.Request('https://api.osv.dev/v1/query', json.dumps(body).encode(), {'Content-Type': 'application/json'})
    return json.load(urllib.request.urlopen(r, timeout=60))


found, by = {}, {}
for what in [{'commit': commit}] + [{'package': {'ecosystem': 'Maven', 'name': 'org.bouncycastle:' + n}, 'version': version} for n in ('bctls-jdk18on', 'bcprov-jdk18on', 'bcutil-jdk18on')]:
    page = None
    while True:
        a = ask({**what, **({'page_token': page} if page else {})})
        for v in a.get('vulns', []):
            found[v['id']] = v
            by[v['id']] = by.get(v['id'], '') + ('commit ' if 'commit' in what else 'name ')
        page = a.get('next_page_token')
        if not page:
            break

look = []
for v in found.values():
    every = [v]
    for other in v.get('aliases', []): # the same hole under another name, which may say more
        try:
            every.append(json.load(urllib.request.urlopen('https://api.osv.dev/v1/vulns/' + other, timeout=60)))
        except OSError:
            pass
    files = set(re.findall(r'org/bouncycastle/[\w/]+\.java', json.dumps(every)))
    mine = sorted(f.split('/')[-1] for f in files if f in ours)
    say = 'LOOK: ' + ', '.join(mine) if mine else 'LOOK: it does not say where' if not files else 'not ours'
    print(f"{say:<60} {v['id']} ({by[v['id']].split()[0]}) {v.get('summary') or v.get('details', '')[:90]}")
    if not say.startswith('not'):
        look.append(v['id'])
print(f'{version}: {len(found)} bulletins, {len(look)} to look at')

if len(sys.argv) > 4:
    git = lambda *a: subprocess.run(['git', '-C', sys.argv[4], *a], capture_output=True, text=True, check=True).stdout
    tags = re.findall(r'refs/tags/(r1rv(\d+)(?:v(\d+))?)$', git('ls-remote', '--tags', HOME), re.M)
    last = max(tags, key=lambda t: (int(t[1]), int(t[2] or 0)))[0]
    git('fetch', '-q', '--depth', '1', HOME, 'refs/tags/' + last)
    changed = [f for f in git('diff', '--name-only', 'HEAD', 'FETCH_HEAD').splitlines() if '/main/java/' in f and f.split('/main/java/')[1] in ours]
    print(f'their latest is {last}: {len(changed)} of our {len(ours)} files have changed', *changed[:20])
sys.exit(1 if look else 0)
