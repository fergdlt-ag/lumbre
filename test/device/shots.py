#!/usr/bin/env python3
"""The screens that the phone tests have photographed, out of the log of a run: python3 test/device/shots.py LOG FOLDER"""
import base64, os, re, sys

shots = {}
for line in open(sys.argv[1], errors='ignore'):
    m = re.search(r'SHOT ([a-z-]+) (\d+) ([A-Za-z0-9+/=]+)\s*$', line)
    if m: shots.setdefault(m[1], {})[int(m[2])] = m[3]
os.makedirs(sys.argv[2], exist_ok=True)
for name, parts in shots.items():
    with open(os.path.join(sys.argv[2], name + '.jpg'), 'wb') as f: f.write(base64.b64decode(''.join(parts[k] for k in sorted(parts))))
    print(name)
