#!/usr/bin/env python3
"""Is there a known hole in the Bouncy Castle that we keep?

  watch.py [CLONE [COMMIT VERSION]]   asks. CLONE is what vendor/check.sh has fetched. COMMIT and VERSION only to try it with an older one
  watch.py news SAID NOW              which findings of the file NOW are not yet in the file SAID

It asks OSV, which collects the bulletins of everybody, about our version, by its name and by its commit: some bulletins know only the one, some only the other.
Somebody has to look at every one. Those that name a file of ours come first, but one that names none is no proof: bulletins are often incomplete.
It also says which of our files have changed in their latest version, in case a repair came without a bulletin.
What somebody has looked at is in bouncycastle/SEEN. That counts only as long as the bulletin says the same and we keep the same files.
Ends with 1 if somebody has to look, and with 2 if it could not ask."""
import hashlib, json, os, re, subprocess, sys, urllib.error, urllib.request

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'bouncycastle')
HOME = 'https://github.com/bcgit/bc-java'


def get(url, what=None):
    r = urllib.request.Request(url, json.dumps(what).encode() if what else None, {'Content-Type': 'application/json'})
    return json.load(urllib.request.urlopen(r, timeout=60))


def bulletins(commit, version):
    found = {}
    for what in [{'commit': commit}] + [{'package': {'ecosystem': 'Maven', 'name': 'org.bouncycastle:' + n}, 'version': version} for n in ('bctls-jdk18on', 'bcprov-jdk18on', 'bcutil-jdk18on')]:
        page = None
        while page != '':
            a = get('https://api.osv.dev/v1/query', {**what, **({'page_token': page} if page else {})})
            found.update({v['id']: v for v in a.get('vulns', [])})
            page = a.get('next_page_token', '')
    return found.values()


def words(v):
    """All that it says, also under its other names: what, where, how bad, and in which versions."""
    every = [v]
    for other in v.get('aliases', []):
        try:
            every.append(get('https://api.osv.dev/v1/vulns/' + other))
        except urllib.error.HTTPError as e:
            if e.code != 404: # they do not know it under that name
                raise
    return json.dumps([{k: x.get(k) for k in ('id', 'summary', 'details', 'affected', 'severity', 'references', 'withdrawn')} for x in every], sort_keys=True) # not when it was last touched: that changes without saying anything


def report(ours, commit, clone, seen, found):
    """Found: the bulletins, each with all its words. Returns what somebody has to look at, and says the rest."""
    look = []
    def one(name, said, first):
        mark = hashlib.sha256(json.dumps([name, said, commit, sorted(ours)]).encode()).hexdigest()[:12]
        if mark in seen:
            print('seen', name, seen[mark])
        else:
            look.append(f'{"LOOK FIRST" if first else "LOOK"} {mark} {name} {first}'.rstrip())
    for v, said in found:
        mine = sorted({f.split('/')[-1] for f in set(re.findall(r'org/bouncycastle/[\w/]+\.java', said)) if f in ours})
        one(v['id'], said, 'names ' + ', '.join(mine) if mine else '')
    if clone:
        git = lambda *a: subprocess.run(['git', '-C', clone, *a], capture_output=True, text=True, check=True).stdout
        tags = re.findall(r'refs/tags/(r1rv(\d+)(?:v(\d+))?)$', git('ls-remote', '--tags', HOME), re.M)
        last = max(tags, key=lambda t: (int(t[1]), int(t[2] or 0)))[0]
        git('fetch', '-q', '--depth', '1', HOME, 'refs/tags/' + last)
        changed = [f for f in git('diff', '--name-only', 'HEAD', 'FETCH_HEAD').splitlines() if '/main/java/' in f and f.split('/main/java/')[1] in ours]
        print(f'their latest is {last}: {len(changed)} of our {len(ours)} files have changed', *changed)
        if changed:
            one(last, ' '.join(changed), '')
    return sorted(look, key=lambda l: 'FIRST' not in l)


def news(said, now):
    return [l for l in now.splitlines() if l.startswith(('LOOK', 'could not')) and l not in said]


def main(a):
    if a[:1] == ['news']:
        print('\n'.join(news(open(a[1]).read(), open(a[2]).read())), end='')
        return 0
    ours = {os.path.relpath(os.path.join(d, f), HERE).split('/main/java/')[1] for d, _, fs in os.walk(HERE) for f in fs if f.endswith('.java')}
    commit, version = a[1:3] if len(a) > 2 else open(os.path.join(HERE, 'COMMIT')).read().split()
    seen = dict(l.strip().split(None, 1) for l in open(os.path.join(HERE, 'SEEN')) if l.strip() and l[0] != '#')
    look = report(ours, commit, a[0] if a else '', seen, [(v, words(v)) for v in bulletins(commit, version)])
    print(*look, f'{version}: {len(look)} to look at', sep='\n')
    return 1 if look else 0


if __name__ == '__main__':
    try:
        sys.exit(main(sys.argv[1:]))
    except Exception as e:
        print('could not ask:', e)
        sys.exit(2)
