#!/usr/bin/env python3
"""Do the tests notice when a protection is missing? Takes away one at a time, in a copy, and expects them to fail."""
import os, shutil, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# what is taken away, where, the code as it is, and without it
M = [
('no rotation','Hearth.java','        if (over) rotate();','        if (false) rotate();'),
('any receipt','Note.java','return java.security.MessageDigest.isEqual(lock(key), lock);','return true;'),
('no size check','Packet.java','p.big() != (p.type == PIECE)','false'),
('pair never replaced','Peers.java','if (Arrays.equals(object, p.theirHalf)) return nothing;','if (p.theirHalf.length > 0) return nothing;'),
('random half','Peers.java','Kem.wrap(p.pub, Keys.hmac(seed, p.pub))','Kem.wrap(p.pub, Keys.random(32))'),
('offer always','Hearth.java','if (!first.returning() || world.now() - welcomed > Mail.KEEP) return true;',''),
('time unchecked','Item.java',' || i.time < EPOCH',''),
('places unchecked','Hearth.java','return s.matches("[0-9a-f]{32}") ? s : null;','return s;'),
('no strange cap','Hearth.java','if (i == null) keepStrange(','if (false) keepStrange('),
('no envelope limit','Hearth.java',' || mail.pending(p.device) >= Mail.EACH',''),
('qr day','Keys.java',' || Math.abs((long) day - today()) > 4000',''),
('no maker rule','Hearth.java','if (!newer && !better) return true;','if (!newer) return true;'),
('door leaks family','Hearth.java','        Keys door = first.door(today(), peers.me, ticket(person));','        Keys door = Keys.fromBytes(current().toBytes());'),
]

missed = 0
for name, file, now, without in M:
    with tempfile.TemporaryDirectory() as d:
        for x in ('src', 'test'): shutil.copytree(os.path.join(HERE, x), os.path.join(d, x))
        shutil.copy(os.path.join(HERE, 'test.sh'), d)
        path = os.path.join(d, 'src/app/lumbre', file)
        code = open(path, encoding='utf-8').read()
        if code.count(now) != 1: sys.exit(f'{name}: the code has changed, bring this list up to date')
        open(path, 'w', encoding='utf-8').write(code.replace(now, without))
        try: noticed = subprocess.run(['sh', 'test.sh', 'attacks'], cwd=d, capture_output=True, timeout=120).returncode != 0
        except subprocess.TimeoutExpired: noticed = True
        print('  ok ' if noticed else 'MISSED', name)
        missed += not noticed
sys.exit(1 if missed else 0)
