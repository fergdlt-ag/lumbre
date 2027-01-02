#!/usr/bin/env python3
"""Does watch.py call when it has to, and only once? Needs no internet."""
import contextlib, io, watch

OURS = {'org/bouncycastle/tls/TlsProtocol.java', 'org/bouncycastle/util/Arrays.java'}


def look(*found, seen={}, ours=OURS):
    with contextlib.redirect_stdout(io.StringIO()):
        return watch.report(ours, 'c0', '', seen, [({'id': i}, said) for i, said in found])


def check(ok, what):
    print('  ok ' if ok else 'BAD ', what)
    assert ok


a, b = ('CVE-A', 'core/src/test/java/org/bouncycastle/asn1/test/OtherTest.java'), ('CVE-B', 'tls/src/main/java/org/bouncycastle/tls/TlsProtocol.java')
check(len(look(a)) == 1, 'one that names only a test still calls')
both = look(a, b)
check(both[0].startswith('LOOK FIRST') and 'TlsProtocol.java' in both[0], 'one that names a file of ours comes first')
mark = look(a)[0].split()[1]
check(look(a, seen={mark: 'no'}) == [], 'what somebody has looked at calls nobody')
check(len(look((a[0], a[1] + ' and ' + b[1]), seen={mark: 'no'})) == 1, 'unless it says more now')
check(len(look(a, seen={mark: 'no'}, ours=OURS | {'org/bouncycastle/new/File.java'})) == 1, 'or we keep more files')
world = {'CVE-C': {'id': 'CVE-C', 'details': 'x', 'severity': [{'score': '5'}], 'modified': '1'}}
watch.get = lambda url, what=None: world[url.split('/')[-1]]
v = {'id': 'GHSA-C', 'aliases': ['CVE-C'], 'affected': [{'versions': ['1.80']}]}
said = watch.words(v)
mark = look(('GHSA-C', said))[0].split()[1]
world['CVE-C']['modified'] = '2'
check(look(('GHSA-C', watch.words(v)), seen={mark: 'no'}) == [], 'a new date alone says nothing')
check(len(look(('GHSA-C', watch.words({**v, 'affected': [{'versions': ['1.80', '1.87']}]})), seen={mark: 'no'})) == 1, 'other versions do')
world['CVE-C']['severity'] = [{'score': '9'}]
check(len(look(('GHSA-C', watch.words(v)), seen={mark: 'no'})) == 1, 'and so does how bad it is, also if only its other name says so')
first = '\n'.join(look(a))
check(watch.news('', first) == look(a), 'the first time it is told')
check(watch.news('a ticket with ' + first, first) == [], 'not again the next day')
check(watch.news('a ticket with ' + first, '\n'.join(both)) == look(b), 'but a second one is')
check(watch.news(first, 'could not ask: no answer') == ['could not ask: no answer'], 'and that it could not ask')
