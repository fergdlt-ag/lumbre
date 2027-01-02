#!/usr/bin/env python3
"""Is there a known hole in the part of Bouncy Castle that we keep? watch.py [CLONE] [COMMIT VERSION]

Asks OSV, which collects the bulletins of everybody, about our version, by its name and by its commit: some bulletins know only the one, some only the other.
Each bulletin often names the files that its repair changed. If none of ours is among them, it is listed and nobody is called.
If one is, or if it names none, somebody has to look: silence must never mean "I could not tell".
What somebody has looked at already is in bouncycastle/SEEN, with the reason: that one calls nobody again.
With CLONE, which vendor/check.sh has made: also says which of our files have changed in their latest version, in case a repair came without a bulletin.
COMMIT and VERSION are only to try it with an older one. Ends with 1 if somebody has to look, and with 2 if it could not ask."""
import json, os, re, subprocess, sys, urllib.error, urllib.request

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'bouncycastle')
HOME = 'https://github.com/bcgit/bc-java'
ours = {os.path.relpath(os.path.join(d, f), HERE).split('/main/java/')[1] for d, _, fs in os.walk(HERE) for f in fs if f.endswith('.java')}
commit, version = sys.argv[2:4] if len(sys.argv) > 3 else open(os.path.join(HERE, 'COMMIT')).read().split()
seen = {} if len(sys.argv) > 3 else dict(l.split(None, 1) for l in open(os.path.join(HERE, 'SEEN')) if l.strip() and l[0] != '#')
clone = sys.argv[1] if len(sys.argv) > 1 and sys.argv[1] else None


def ask(body):
    r = urllib.request.Request('https://api.osv.dev/v1/query', json.dumps(body).encode(), {'Content-Type': 'application/json'})
    return json.load(urllib.request.urlopen(r, timeout=60))


def main():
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

    look, changed = [], []
    for v in found.values():
        every = [v]
        for other in v.get('aliases', []): # the same hole under another name, which may say more
            try:
                every.append(json.load(urllib.request.urlopen('https://api.osv.dev/v1/vulns/' + other, timeout=60)))
            except urllib.error.HTTPError as e:
                if e.code != 404: # they do not know it under that name
                    raise
        files = set(re.findall(r'org/bouncycastle/[\w/]+\.java', json.dumps(every)))
        mine = sorted(f.split('/')[-1] for f in files if f in ours)
        say = 'seen: ' + seen[v['id']].strip() if v['id'] in seen else 'LOOK: ' + ', '.join(mine) if mine else 'LOOK: it does not say where' if not files else 'not ours'
        print(f"{say:<60} {v['id']} ({by[v['id']].split()[0]}) {v.get('summary') or v.get('details', '')[:90]}")
        if say.startswith('LOOK'):
            look.append(v['id'])
    print(f'{version}: {len(found)} bulletins, {len(look)} to look at')

    if clone:
        git = lambda *a: subprocess.run(['git', '-C', clone, *a], capture_output=True, text=True, check=True).stdout
        tags = re.findall(r'refs/tags/(r1rv(\d+)(?:v(\d+))?)$', git('ls-remote', '--tags', HOME), re.M)
        last = max(tags, key=lambda t: (int(t[1]), int(t[2] or 0)))[0]
        git('fetch', '-q', '--depth', '1', HOME, 'refs/tags/' + last)
        changed = [f for f in git('diff', '--name-only', 'HEAD', 'FETCH_HEAD').splitlines() if '/main/java/' in f and f.split('/main/java/')[1] in ours]
        if last in seen:
            changed = []
        print(f'their latest is {last}: ' + ('seen: ' + seen[last].strip() if last in seen else f'{len(changed)} of our {len(ours)} files have changed'), *changed[:20])
    return 1 if look or changed else 0


try:
    sys.exit(main())
except Exception as e:
    print('could not ask:', e)
    sys.exit(2)
