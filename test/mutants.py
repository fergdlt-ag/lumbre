#!/usr/bin/env python3
"""Do the tests notice when a protection is missing? Takes away one at a time, in a copy, and expects a test to fail.

It only counts if the code still compiles and a test says so. A build error or a run that never ends proves nothing."""
import concurrent.futures, glob, os, re, shutil, subprocess, sys, tempfile, time

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# what is taken away, where, the code as it is, and without it
M = [
('a cent gets lost','Costs.kt','out[order[n]] = out.getValue(order[n]) + 1','out[order[n]] = out.getValue(order[n])'),
('more than anybody can share','Costs.kt','cents in 1..MOST && ','cents >= 1 && '),
('words that run in a browser','Page.kt','.replace("<", "&lt;")',''),
('a name that leaves the folder','Page.kt','.replace(Regex("^[. ]+"), "")',''),
('seeing each other feeds nothing','Bond.kt','gave[who] += MOUTHFUL','gave[who] += 0'),
('switched off, and still remembered','Days.java','if (off || h.closed','if (h.closed'),
('back, and still on the map','Outings.java','if (i.kind == Item.OUTING && route(i).on(h.world.now())) out.add(i);','if (i.kind == Item.OUTING) out.add(i);'),
('every house is a hut','Spot.kt','if (!point && w in HUTS ||','if (!point ||'),
('one alone feeds it','Bond.kt','min(they + we, 4 * min(they, we))','they + we'),
('a hundred messages in a day','Bond.kt','min(MOUTHFUL, gave[who] + food)','gave[who] + food'),
('hungry at one pace','Bond.kt','quiet > 2 * usual','quiet > 2'),
('one key goes on talking','Chord.kt','if (talking) STOP else NOTHING','NOTHING'),
('somebody else speaks for a thing','Things.java','was != null && was.host != from.id && here(was) ||',''),
('things of yesterday','Things.java','t.time <= was.time','false'),
('a list that never guesses','Shop.kt','since >= max(1, every - every / 5)','since >= every * 9'),
('milk twice','Tasks.java','!Shop.key(t.text()).equals(Shop.key(name))','!t.text().equals(name)'),
('tasks in the name of others','Tasks.java','(lent ? by == from.id || by == h.me || !t.isFor(by) : by != from.id && !back) || ',''),
('nobody asks what is missing','Tasks.java','if (h.world.now() - compared.getOrDefault(p.device, 0L) >= Keys.DAY) compare(p, false);',''),
('lent to whom it was not for','Tasks.java','if (!t.isFor(p.id)) continue;',''),
('lent as if it were certain','Tasks.java','if (lent) f.lent = from.id;','if (lent) f.lent = 0;'),
('never confirmed','Tasks.java','if (f == null || f.lent != 0 && f.by == person) continue;','if (f == null) continue;'),
('two in one place are one','Agenda.kt','return all.indices.none { tribes[it] == tribe && all[it].circle() == t.circle() }','return true'),
('another hour is the same','Agenda.kt','t.hour() != f.hour() || ',''),
('anybody opens what another wrote','Tasks.java','f == null || f.by != h.me || ','f == null || '),
('tasks from tomorrow','Tasks.java','time > h.world.now() + Keys.SKEW || ',''),
('thrown away comes back','Task.kt','if (dropped() || !f.beats(fields[field])) return false','if (!f.beats(fields[field])) return false'),
('any order wins','Task.kt','if (time != o.time) return time > o.time','if (time != o.time) return true'),
('tasks for a new phone unasked','Tasks.java','&& !h.unproven.contains(p.device) &&','&&'),
('a family opened later','Hearth.java','!passing && world.now() - welcomed < TICKET','!passing'),
('a place taken from afar','Hearth.java','passing && newcomers.contains(device)','passing'),
('no rotation','Hearth.java','        if (over) rotate();','        if (false) rotate();'),
('any receipt','Note.kt','fun fits(key: ByteArray) = MessageDigest.isEqual(lock(key), lock)','fun fits(key: ByteArray) = true'),
('no size check','Packet.kt','p.big() != (p.type == PIECE)','false'),
('pair never replaced','Peers.kt','if (made.contentEquals(p.theirHalf)) return emptyList()','if (p.theirHalf.isNotEmpty()) return emptyList()'),
('random half','Peers.kt','Kem.wrap(p.pub, Keys.hmac(seed, p.pub))','Kem.wrap(p.pub, Keys.random(32))'),
('offer always','Hearth.java','if (!first.returning()) return true; // we have','// we have'),
('time unchecked','Item.kt',' || i.time < EPOCH',''),
('places unchecked','Hearth.java','return s.matches("[0-9a-f]{32}") ? s : null;','return s;'),
('no strange cap','Hearth.java','if (i == null) keepStrange(','if (false) keepStrange('),
('no envelope limit','Hearth.java',' || mail.pending(p.device) >= Mail.EACH',''),
('qr day','Keys.kt',' || abs(day.toLong() - today()) > 4000',''),
('no maker rule','Hearth.java','if (!newer && !better) {','if (!newer) {'),
('anybody moves the family','Hearth.java','else if (kind == SERVER && boss) {','else if (kind == SERVER) {'),
('door leaks family','Hearth.java','        Keys door = first.door(today(), peers.me, ticket(person), server.now);','        Keys door = Keys.fromBytes(current().toBytes());'),
('qr lets in alone','Hearth.java','        world.news(KNOCK, p);','        letIn(device, true);'),
('no is a yes','Hearth.java','        if (!yes || k == null || !admin() || world.now() - k.seen > Keys.DAY) return;','        if (k == null || !admin() || world.now() - k.seen > Keys.DAY) return;'),
('recordings up for grabs','Hearth.java','        if (owner != null && owner.kind != Item.DELETED && (owner.id != i.id || owner.author != i.author)) return;',''),
('deletion keeps a recording','Hearth.java','owner != null && owner.kind != Item.DELETED && (','owner != null && ('),
('false pieces stay','Hearth.java','if (sound(i, n) == null) voices.drop(i.voice, n);','if (sound(i, n) == null) continue;'),
('question lost','Hearth.java','        waiting(disk.load("knocking"));',''),
('far is near','Hearth.java','        if (yes && !sure(device)) return; // not even in a hurry',''),
('passed on is near','Roads.kt','t.here > 0 && now - t.here < 2 * 60_000','now - t.last < 2 * 60_000'),
('looks all day','Reach.kt','if (now - peeked < (if (screen) 5 else 60) * 60_000) return false',''),
('anybody says where you are','Outings.java','from == null || i.author != from.id || h.unproven','from == null || h.unproven'),
('the way piles up','Outings.java','if (old != null && h.mail.all().contains(old)) h.mail.done(old, new byte[16]);',''),
('followed for ever','Route.kt','fun on(now: Long) = !over && now < due + LONG','fun on(now: Long) = !over'),
('a trace stays','Outings.java','        h.disk.file(file(i)).delete();\n',''),
('half a country','Globe.kt','if (all.size + (xs.last - xs.first + 1).toLong() * (ys.last - ys.first + 1) > most) break',''),
('a file asks for files','Plan.kt','override fun resolveEntity(a: String?, b: String?): InputSource {\n            return InputSource(StringReader(""))','override fun resolveEntity(a: String?, b: String?): InputSource? {\n            return null'),
('up is down','Plan.kt','for (n in max(0, i - 3) until min(COUNT, i + 25))','for (n in 0 until COUNT)'),
('a warning unseen','Outings.java','if (!shown) continue;',''),
('yes from far away','Hearth.java','if (p == null || yes && !world.near(p.device)) return false;','if (p == null) return false;'),
('a past from far away','Hearth.java','            if (!world.near(n.from)) return false; // it comes back when we meet\n',''),
('secrets for a guest','Hearth.java','!i.family && unproven.contains(p.device) || ',''),
('guests unmarked','Hearth.java','i.guest = !history && unproven.contains(from.device);',''),
('the back door','Hearth.java',' || what == Tribe.JOINED && before != 0 && before != p.device)',')'),
('twins','Hearth.java','if (!mine && p.when * 1000L > welcomed && namesake(p)) question(p);',''),
('any seal','Hearth.java','if (i.author != from.id || i.kind == Item.DELETED || count < 1','if (i.kind == Item.DELETED || count < 1'),
('spoilt voices stay','Hearth.java','if (!i.whole && voices.spoilt(voice)) {','if (false) {'),
('spoilt seals ignored','Hearth.java','if (store(i).spoilt(voice)) again(i);','if (false) again(i);'),
('spoilt photos stay','Hearth.java','if (media.spoilt(i.voice)) {','if (false) {'),
('never unsure','Hearth.java','i.unsure = history && i.author != me;',''),
('anybody confirms','Hearth.java','previous.unsure && !history && previous','previous.unsure && previous'),
('approval untold','Hearth.java','        tellApproval(device);\n        tellVersion(p);','        tellVersion(p);'),
('history from outsiders','Hearth.java','if (history && (!i.isFor(from.id) || i.time > welcomed + Keys.SKEW)) return;','if (history && i.time > welcomed + Keys.SKEW) return;'),
('history from later','Hearth.java','if (history && (!i.isFor(from.id) || i.time > welcomed + Keys.SKEW)) return;','if (history && !i.isFor(from.id)) return;'),
('approvals forever','Hearth.java','            if (a.by != 0 && (p == null || !p.admin || p.gone)) continue;',''),
('former admins approve','Hearth.java','kind == UPDATE && from != null && from.admin','kind == UPDATE && from != null'),
('no change of mind','Hearth.java','if (theirs == null || a.at > theirs.at)','if (theirs == null || a.version > theirs.version)'),
]

SEED = str(time.time_ns())

def attempt(name, change=None):
    with tempfile.TemporaryDirectory() as d:
        for x in ('src', 'test'): shutil.copytree(os.path.join(HERE, x), os.path.join(d, x))
        if change:
            file, now, without = change
            path = os.path.join(d, 'src/app/lumbre', file)
            code = open(path, encoding='utf-8').read()
            if code.count(now) != 1: return 'BROKEN: the code has changed, bring this list up to date', ''
            open(path, 'w', encoding='utf-8').write(code.replace(now, without))
        sources = [glob.glob(os.path.join(d, 'src/app/lumbre', f + '.*'))[0] for f in CORE] + sorted(glob.glob(os.path.join(d, 'test/core/*.java')))
        if change and change[0].endswith('.java') and WHOLE: shutil.copytree(WHOLE, d + '/out') # its Kotlin is the same
        else:
            build = subprocess.run([KOTLIN + '/bin/kotlinc', '-no-reflect', '-jvm-target', '1.8', '-d', d + '/out', *sources], capture_output=True, text=True)
            if build.returncode: return 'BROKEN: does not compile', build.stderr
            if not change: shutil.copytree(d + '/out', KEPT)
        lib = d + '/out' + os.pathsep + KOTLIN + '/lib/kotlin-stdlib.jar'
        build = subprocess.run(['javac', '-encoding', 'UTF-8', '-cp', lib, '-d', d + '/out', *[s for s in sources if s.endswith('.java')]], capture_output=True, text=True)
        if build.returncode: return 'BROKEN: does not compile', build.stderr
        try: run = subprocess.run(['java', '-ea', '-Dseed=' + SEED, '-cp', lib, 'app.lumbre.CoreTest', 'attacks'], capture_output=True, text=True, timeout=240)
        except subprocess.TimeoutExpired: return 'BROKEN: never ends', ''
        if run.returncode == 0: return 'passes', ''
        why = [l for l in run.stderr.splitlines() if l.startswith('Exception in thread')]
        return ('noticed: ' + why[0].split(': ', 1)[-1] if why else 'BROKEN: failed without saying why'), run.stdout + run.stderr

CORE = re.search(r'for f in (.*?); do', open(os.path.join(HERE, 'test.sh')).read())[1].split()
print('SEED=' + SEED)
TEMP = tempfile.TemporaryDirectory()
KOTLIN = subprocess.run(['sh', os.path.join(HERE, 'kotlin.sh'), TEMP.name + '/compiler'], capture_output=True, text=True, check=True).stdout.strip()
KEPT, WHOLE = TEMP.name + '/kotlin', ''
result, log = attempt('nothing')
print('nothing taken away:', result)
if result != 'passes': sys.exit(log or 1)
WHOLE = KEPT
bad = 0
workers = concurrent.futures.ThreadPoolExecutor(os.cpu_count()) # each one has a copy of its own
for (name, *_), (result, log) in zip(M, workers.map(lambda m: attempt(m[0], m[1:]), M)):
    good = result.startswith('noticed')
    print('  ok ' if good else 'FAILED', name, '->', result)
    if not good: print(log[-3000:])
    bad += not good
sys.exit(1 if bad else 0)
