#!/usr/bin/env python3
"""Puts the published examples for ML-KEM-1024 into lines that Conform.java can read: vectors.py FOLDER_OF_NIST FOLDER_OF_WYCHEPROOF > vectors.txt

Each line: what is done, where it comes from, what goes in, and what has to come out. "no" means that it must be refused.
An altered ciphertext is not refused: the standard wants another secret, which tells nobody anything. So it has an expected result like any other."""
import json, os, sys

NIST = {'ML-KEM-keyGen-FIPS203': None, 'ML-KEM-encapDecap-FIPS203': None, 'ML-KEM-encapDecap-FIPS203-tr1': None}


def say(*x): print(';'.join(str(y).lower() for y in x))


def nist(root):
    for name in NIST:
        d = os.path.join(root, 'gen-val/json-files', name)
        asked, told = (json.load(open(os.path.join(d, f))) for f in ('prompt.json', 'expectedResults.json')) # what a laboratory gets, and what it has to answer
        right = {t['tcId']: t for g in told['testGroups'] for t in g['tests']}
        for g in asked['testGroups']:
            if g['parameterSet'] != 'ML-KEM-1024': continue
            for t in g['tests']:
                r, at, what = right[t['tcId']], f"{name}/{t['tcId']}", g.get('function', 'keyGen')
                if what == 'keyGen': say('keygen', at, t['d'] + t['z'], r['ek'], r['dk'])
                elif what == 'encapsulation': say('wrap', at, t['ek'], t['m'], r['c'], r['k'])
                elif what == 'decapsulation' and 'dk' not in t: say('unwrap', at, t['d'] + t['z'], t['c'], r['k'])
                elif what == 'decapsulation': say('unwrap-expanded', at, t['dk'], t['c'], r['k'])
                elif what == 'encapsulationKeyCheck': say('public', at, t['ek'], r['testPassed'])
                elif what == 'decapsulationKeyCheck': say('private-expanded', at, t['dk'], r['testPassed'])
                else: sys.exit('unknown: ' + what)


def wycheproof(root):
    for f in ('keygen_seed', 'encaps', 'semi_expanded_decaps', ''):
        name = 'mlkem_1024_' + (f + '_' if f else '') + 'test.json'
        j = json.load(open(os.path.join(root, 'testvectors_v1', name)))
        n = 0
        for g in j['testGroups']:
            for t in g['tests']:
                n += 1
                at, well = f"{name}/{t['tcId']}", t['result'] == 'valid'
                if t['result'] not in ('valid', 'invalid'): sys.exit('unknown: ' + t['result'])
                if f == 'keygen_seed': say('keygen', at, t['seed'], t['ek'], t['dk']) if well else sys.exit('unknown')
                elif f == 'encaps': say('wrap', at, t['ek'], t['m'], t['c'] if well else 'no', t['K'] if well else 'no')
                elif f: say('unwrap-expanded', at, t['dk'], t['c'], t['K'] if well else 'no')
                else: say('unwrap', at, t['seed'], t['c'], t['K'] if well else 'no')
        if n != j['numberOfTests']: sys.exit(f'{name}: {n} of {j["numberOfTests"]}')


nist(sys.argv[1])
wycheproof(sys.argv[2])
