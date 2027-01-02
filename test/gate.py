#!/usr/bin/env python3
"""Can anything be signed or published that has not passed everything? Reads the workflows and looks for a way around."""
import copy, glob, os, re, subprocess, sys, yaml

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HERE = os.path.join(ROOT, '.github', 'workflows')
FAMILY = ['calls', 'audio', 'trails', 'day', 'roads', 'life'] # what run.sh knows
PHONES = {'check.yml': {36: FAMILY + ['scan', 'play']}, 'older.yml': {26: FAMILY + ['scan'], 30: FAMILY + ['scan', 'upgrade']}}
ALL = {'checks': 'check.yml', 'older': 'older.yml', 'vendor': 'vendored.yml'}


def wrong(name, flow):
    """What is wrong with this workflow. Whoever has a key, or may write into the repository, has to wait for all."""
    bad = []
    jobs = flow['jobs']
    for job, what in jobs.items():
        rights = what.get('permissions', flow.get('permissions'))
        if rights is None or rights == 'write-all':
            bad.append(f'{name}: {job} does not say what it may do')
            continue
        if 'environment' not in what and 'secrets.' not in str(what) and (rights == 'read-all' or rights.get('contents') != 'write'):
            continue
        if 'if' in what:
            bad.append(f'{name}: {job} has a condition, which may let it run after a failure')
        needs = what.get('needs', [])
        for one, file in ALL.items():
            if one not in needs or jobs.get(one, {}).get('uses') != './.github/workflows/' + file:
                bad.append(f'{name}: {job} does not wait for {file}')
            elif 'if' in jobs[one] or 'continue-on-error' in jobs[one]:
                bad.append(f'{name}: {one} may be left out')
            elif jobs[one].get('with', {}).get('commit', '') != ('${{ needs.build.outputs.commit }}' if 'commit' in jobs['build'].get('outputs', {}) else ''):
                bad.append(f'{name}: {one} looks at another commit than the one that is built')
    return bad


def phones(name, flow):
    """Is a phone, or a part, missing?"""
    job = flow['jobs']['features']
    have = {}
    for m in job['strategy']['matrix']['include']: have.setdefault(m['android'], []).append(m['part'])
    bad = [f'{name}: Android {a} lacks {p}' for a, parts in PHONES[name].items() for p in parts if p not in have.get(a, [])]
    if 'continue-on-error' in job: bad.append(f'{name}: a phone that fails does not count')
    return bad


def ready(flow):
    """The last word of check.yml. In a pull request something may be left out on purpose. Before a version, nothing."""
    said = flow['jobs']['ready']['steps'][0]['run']
    def says(pull, what, core, phone):
        return subprocess.run(['bash', '-e', '-c', said], env={**os.environ, 'PULL': pull, 'WHAT': what, 'CORE': core, 'PHONE': phone}, capture_output=True).returncode == 0
    well, out = ('success', 'true success success', 'true success'), ('false skipped skipped', 'false skipped')
    bad = []
    for pull in ('true', 'false'):
        if not says(pull, *well): bad.append('ready: all is well, and it says no')
        for w in (('failure', *well[1:]), (well[0], 'true success failure', well[2]), (well[0], 'true skipped success', well[2]), (well[0], well[1], 'true failure'), (well[0], well[1], 'true skipped'), (well[0], well[1], 'true cancelled'), (well[0], ' ', ' ')):
            if says(pull, *w): bad.append(f'ready: says yes to {w}, pull request: {pull}')
    for w in ((well[0], out[0], well[2]), (well[0], well[1], out[1]), (well[0], *out)):
        if not says('true', *w): bad.append(f'ready: a pull request may leave out {w}')
        if says('false', *w): bad.append(f'ready: a version may not leave out {w}')
    return bad


def trials(flow):
    """Each way around that we can think of has to be seen."""
    key = next(j for j, w in flow['jobs'].items() if 'environment' in w)
    for what in ('needs', 'if', 'skip', 'carry on', 'other', 'key'):
        f = copy.deepcopy(flow)
        if what == 'needs': f['jobs'][key]['needs'].remove('older')
        if what == 'if': f['jobs'][key]['if'] = 'always()'
        if what == 'skip': f['jobs']['checks']['if'] = 'false'
        if what == 'carry on': f['jobs']['checks']['continue-on-error'] = True
        if what == 'other': f['jobs']['checks']['uses'] = './.github/workflows/nothing.yml'
        if what == 'key': f['jobs']['more'] = {'permissions': {'contents': 'write'}, 'steps': []}
        if not wrong('trial', f): yield what


flows = {os.path.basename(p): yaml.safe_load(open(p)) for p in glob.glob(HERE + '/*.yml')}
bad = [b for n, f in flows.items() for b in wrong(n, f)]
for n in PHONES:
    bad += phones(n, flows[n])
    for i in range(len(flows[n]['jobs']['features']['strategy']['matrix']['include'])): # each of them, taken away, has to be missed
        f = copy.deepcopy(flows[n])
        gone = f['jobs']['features']['strategy']['matrix']['include'].pop(i)
        if not phones(n, f): bad.append(f'{n}: nobody would miss {gone}')
known = re.search(r'^    ([a-z|]+)\) phase \$PART;;', open(os.path.join(ROOT, 'test/device/run.sh')).read(), re.M)[1].split('|') + ['life']
if sorted(known) != sorted(FAMILY): bad.append(f'run.sh knows {known}, and we {FAMILY}')
bad += ready(flows['check.yml'])
bad += [f'{n}: this would not be noticed: {w}' for n in ('build.yml', 'play.yml') for w in trials(flows[n])]
if sum('environment' in j for f in flows.values() for j in f['jobs'].values()) != 2: bad.append('two jobs have a key, and no more')
print('\n'.join(bad) or 'nothing is signed before everything has passed')
sys.exit(1 if bad else 0)
