#!/usr/bin/env python3
"""Do the tests notice when a protection is missing? Takes away one at a time, in a copy, and expects a test to fail.

It only counts if the code still compiles and a test says so. A build error or a run that never ends proves nothing.
"python3 test/mutants.py 2/3" takes the second, the fifth, the eighth and so on, so that three computers can share them."""
import concurrent.futures, glob, os, re, shutil, subprocess, sys, tempfile, time

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# what is taken away, where, the code as it is, and without it
M = [
('the relay without asking','Wire.kt','if (allowed && listens && now','if (now'),
('straight is not tried first','Wire.kt',' && now - began >= PROBE',''),
('what comes late opens the microphone','Wire.kt','hears || got >= fell','true'),
('a frame on its way when the call ends','Switchboard.kt','            if (goes()) world.straight(packet, to)','            world.straight(packet, to)'),
('an old packet draws the sound away','Wire.kt','if (number > newest[road]) {','if (true) {'),
('straight without knowing that it arrives','Wire.kt',' && world.now() - agreed < FRESH',''),
('one key for both roads','Wire.kt','arrayOf("relay", "straight")','arrayOf("relay", "relay")'),
('it never notices that they are gone','Wire.kt','if (now - maxOf(heard, began) > GONE) up(false)',''),
('sound that waits more and more','Heard.kt','            at++\n            least--\n',''),
('each call with the same key for both','CallKeys.kt','(if (fromCaller) "caller " else "called ")','"caller "'),
('keys after a broken message','CallKeys.kt','        key = null\n        null','        null'),
('every call with the same key','Peers.kt','Keys.hmac(Keys.hmac(key, about), "call".toByteArray())','Keys.hmac(key, "call".toByteArray())'),
('eager all night','Seeker.kt','            air.later(left) { again() }\n',''),
('a closed search opens again','Seeker.kt','if (closed || end','if (end'),
('a refused search is taken for one that runs','Seeker.kt','if (which == attempt) finish()',''),
('two searches at once','Seeker.kt','        if (rest.isNotEmpty()) return','        if (false) return'),
('everybody answers everybody','Hearth.kt','if (calm) p.voice[2] = 1','if (false) p.voice[2] = 1'),
('each phone at its own time','Hearth.kt',' || due(SOON)) reply()',') reply()'),
('a clock that runs late','Calls.kt','        expire()\n        return now?.takeIf','        return now?.takeIf'),
('a clock for each tunnel','Calls.kt','if (c.watched) return','if (false) return'),
('an old proof ends a new call','Calls.kt','if (c.asked < n.asked) return','if (false) return'),
('who answers does not wait','Calls.kt','c.tapped && c.accepted && c.ready','c.tapped && c.ready'),
('go before the answer','Calls.kt','if (c.tapped && !c.accepted)','if (!c.accepted)'),
('an old call rings again','Calls.kt','} else if (mark == c.mark) when (kind) {','} else when (kind) {'),
('a tap for another call','Calls.kt','if (c == null || c.number != number || c.mine ||','if (c == null || c.mine ||'),
('the microphone comes back by itself','Calls.kt','c.held = true','c.held = false'),
('two who call each other lose both calls','Calls.kt','|| first(c.peer)) return','|| false) return'),
('it rings on after they hung up','Calls.kt','if (!c.mine) world.send(c.peer, Kind.STILL','if (false) world.send(c.peer, Kind.STILL'),
('a cent gets lost','Costs.kt','out[order[n]] = out.getValue(order[n]) + 1','out[order[n]] = out.getValue(order[n])'),
('more than anybody can share','Costs.kt','cents in 1..MOST && ','cents >= 1 && '),
('words that run in a browser','Page.kt','.replace("<", "&lt;")',''),
('a name that leaves the folder','Page.kt','.replace(Regex("^[. ]+"), "")',''),
('seeing each other feeds nothing','Bond.kt','gave[who] += MOUTHFUL','gave[who] += 0'),
('switched off, and still remembered','Days.kt','if (off || h.closed','if (h.closed'),
('back, and still on the map','Outings.kt','i.kind == Item.OUTING && route(i).on(h.world.now())','i.kind == Item.OUTING'),
('every house is a hut','Spot.kt','if (!point && w in HUTS ||','if (!point ||'),
('one alone feeds it','Bond.kt','min(they + we, 4 * min(they, we))','they + we'),
('a hundred messages in a day','Bond.kt','min(MOUTHFUL, gave[who] + food)','gave[who] + food'),
('hungry at one pace','Bond.kt','quiet > 2 * usual','quiet > 2'),
('one key goes on talking','Chord.kt','if (talking) STOP else NOTHING','NOTHING'),
('somebody else speaks for a thing','Things.kt','was != null && was.host != from.id && here(was) ||',''),
('a straight line where nobody saw us','Effort.kt','                anchor = null // nobody knows',' // nobody knows'),
('the clock of the answer','Effort.kt','it[0] > at - began','false'),
('where we were after the end','Efforts.kt','for (n in blocks(size) until blocks(was))','for (n in 0 until 0)'),
('the last block as it was','Efforts.kt','minOf(was, size) / Effort.BLOCK until','was / Effort.BLOCK until'),
('the nearest part of the way','Race.kt','val high = min(course.length(), along + most * since + 15)','val high = course.length()'),
('still ahead after the dark','Race.kt','if (since > LOST) gaps.clear()','if (false) gaps.clear()'),
('a finish that nobody saw','Race.kt','passed, if (since > SPARSE) max(','passed, if (false) max('),
('a present at the finish','Race.kt','- zero - passed','- zero - t'),
('over the walkie','Cues.kt','if (talking && (sound.busy() ||','if (talking && (false ||'),
('a cable for ever','Cues.kt','return if (own) "','return if (true) "'),
('yes to another','Cues.kt','if (shown == now) now','if (true) now'),
('one point is a change','Cues.kt','++beyond >= 2','++beyond >= 1'),
('the door from far away','Race.kt','&& top >= course.length() - DOOR','&& top >= course.length() - 99'),
('the dark is standing','Race.kt','if (here > top + 3 || since > LOST ||','if (here > top + 3 ||'),
('walking about is standing','Race.kt','hypot(x - it[1], y - it[2]) <= 9 }','true }'),
('three metres too late at the door','Race.kt','|| here >= door && top < door)',')'),
('a button in the dark','Race.kt','!done && seconds - sure <= LOST','!done'),
('the clock says that it is the end','Effort.kt','if (asked) r.rest','if (true) r.rest'),
('a shortcut wins','Race.kt','unseen += step','unseen += 0.0'),
('the other way','Race.kt','< -.3 * long','< -3 * long'),
('another switching on','Effort.kt','!over && boot == this.boot','!over'),
('somebody else moves it','Pins.kt','i.author != from.id ||',''),
('away for a month, and never told','Pins.kt','if (pin.told[p.device] !in flying &&','if (false &&'),
('told for ever','Pins.kt','p.told[n.to] = 0','p.told[n.to] = 1'),
('silence is said','Pins.kt','i.kind == Item.VOICE && here(i)','i.kind == Item.VOICE'),
('the way tells that something waits','Route.kt','if (time < due - (if (often) 0 else EARLY)) 0 else','if (false) 0 else'),
('a late point, and another at once','Route.kt','max(due, time) + PACE','due + PACE'),
('said at every step','Pins.kt','h.world.now() - it.said >= Pin.AGAIN','true'),
('the voice of a place grows old','Voices.kt','&& n.substring(prefix.length) !in except',''),
('things of yesterday','Things.kt','t.time <= was.time','false'),
('a list that never guesses','Shop.kt','since >= max(1, every - every / 5)','since >= every * 9'),
('milk twice','Tasks.kt','Shop.key(t.text()) != Shop.key(name)','t.text() != name'),
('tasks in the name of others','Tasks.kt','if (if (lent) by == from.id || by == h.me || !t.isFor(by) else by != from.id && !back) continue',''),
('nobody asks what is missing','Tasks.kt','if (h.world.now() - (compared[p.device] ?: 0) >= Keys.DAY) compare(p, false)',''),
('lent to whom it was not for','Tasks.kt','if (!t.isFor(p.id)) continue',''),
('lent as if it were certain','Tasks.kt','if (lent) f.lent = from.id','if (lent) f.lent = 0'),
('never confirmed','Tasks.kt','if (f == null || f.lent != 0 && f.by == person) continue','if (f == null) continue'),
('two in one place are one','Agenda.kt','return all.indices.none { tribes[it] == tribe && all[it].circle() == t.circle() }','return true'),
('another hour is the same','Agenda.kt','t.hour() != f.hour() || ',''),
('anybody opens what another wrote','Tasks.kt','f == null || f.by != h.me || ','f == null || '),
('tasks from tomorrow','Tasks.kt',' || time > h.world.now() + Keys.SKEW',''),
('thrown away comes back','Task.kt','if (dropped() || !f.beats(fields[field])) return false','if (!f.beats(fields[field])) return false'),
('any order wins','Task.kt','if (time != o.time) return time > o.time','if (time != o.time) return true'),
('tasks for a new phone unasked','Part.kt','&& !h.unproven.contains(p.device) &&','&&'),
('a family opened later','Hearth.kt','!passing && world.now() - welcomed < TICKET','!passing'),
('a place taken from afar','Door.kt','h.passing && newcomers.contains(device)','h.passing'),
('no rotation','Hearth.kt','        if (over) rotate()','        if (false) rotate()'),
('any receipt','Note.kt','fun fits(key: ByteArray) = MessageDigest.isEqual(lock(key), lock)','fun fits(key: ByteArray) = true'),
('no size check','Packet.kt','p.big() != (p.type == PIECE)','false'),
('pair never replaced','Peers.kt','if (made.contentEquals(p.theirHalf)) return emptyList()','if (p.theirHalf.isNotEmpty()) return emptyList()'),
('random half','Peers.kt','Kem.wrap(p.pub, Keys.hmac(seed, p.pub))','Kem.wrap(p.pub, Keys.random(32))'),
('offer always','Past.kt','if (!h.first.returning()) return true // we have','// we have'),
('time unchecked','Item.kt',' || i.time < EPOCH',''),
('places unchecked','Past.kt','return if (s.matches(Regex("[0-9a-f]{32}"))) s else null','return s'),
('no strange cap','Tapes.kt','if (i == null) keepStrange(','if (false) keepStrange('),
('no envelope limit','Hearth.kt',' || mail.pending(p.device) >= Mail.EACH',''),
('qr day','Keys.kt',' || abs(day.toLong() - today()) > 4000',''),
('no maker rule','Hearth.kt','if (!newer && !better) {','if (!newer) {'),
('anybody moves the family','Hearth.kt','kind == SERVER && from.admin ->','kind == SERVER ->'),
('door leaks family','Hearth.kt','        val qr = first.door(today(), peers.me, door.ticket(person), server.now)','        val qr = Keys.fromBytes(current().toBytes())!!'),
('qr lets in alone','Door.kt','        h.world.news(Hearth.KNOCK, p)','        letIn(device, true)'),
('no is a yes','Door.kt','        if (!yes || k == null || !h.admin() || h.world.now() - k.seen > Keys.DAY) return','        if (k == null || !h.admin() || h.world.now() - k.seen > Keys.DAY) return'),
('recordings up for grabs','Hearth.kt','        if (taken(i)) return\n',''),
('deletion keeps a recording','Hearth.kt','owner != null && owner.kind != Item.DELETED && (','owner != null && ('),
('false pieces stay','Tapes.kt','if (sound(i, n) == null) h.voices.drop(voice, n)','if (sound(i, n) == null) Unit'),
('question lost','Hearth.kt','        door.load()\n',''),
('far is near','Door.kt','        if (yes && !sure(device)) return // not even in a hurry\n',''),
('passed on is near','Roads.kt','t.here > 0 && now - t.here < 2 * 60_000','now - t.last < 2 * 60_000'),
('two networks at once','Reach.kt','% all == place.toLong()) OPEN else SEEK','% all == 0L) OPEN else SEEK'),
('password in the air','Keys.kt','all.substring(32)) //','all.substring(0, 32)) //'),
('looks all day','Reach.kt','if (now - peeked < (if (screen) 5 else 60) * 60_000) return false',''),
('anybody says where you are','Outings.kt','from == null || i.author != from.id || h.unproven','from == null || h.unproven'),
('the way piles up','Outings.kt','if (old != null && h.mail.all().contains(old)) h.mail.done(old, ByteArray(16))',''),
('followed for ever','Route.kt','fun on(now: Long) = !over && now < due + LONG','fun on(now: Long) = !over'),
('a trace stays','Outings.kt','        h.disk.file(file(i)).delete()\n',''),
('half a country','Globe.kt','if (all.size + (xs.last - xs.first + 1).toLong() * (ys.last - ys.first + 1) > most) break',''),
('a file asks for files','Plan.kt','override fun resolveEntity(a: String?, b: String?): InputSource {\n            return InputSource(StringReader(""))','override fun resolveEntity(a: String?, b: String?): InputSource? {\n            return null'),
('up is down','Plan.kt','for (n in max(0, i - 3) until min(COUNT, i + 25))','for (n in 0 until COUNT)'),
('a warning unseen','Outings.kt','if (!shown) continue',''),
('yes from far away','Hearth.kt','if (p == null || yes && !world.near(p.device)) return false','if (p == null) return false'),
('a past from far away','Past.kt','        if (!h.world.near(device)) return false // it comes back when we meet\n',''),
('secrets for a guest','Hearth.kt','!i.family && unproven.contains(p.device) || ',''),
('guests unmarked','Hearth.kt','i.guest = !history && unproven.contains(from.device)',''),
('the back door','Hearth.kt',' || what == Tribe.JOINED && before != 0L && before != p.device)',')'),
('twins','Hearth.kt','if (!mine && p.`when` * 1000L > welcomed && namesake(p)) question(p)',''),
('any seal','Hearth.kt','if (i.author != from.id || i.kind == Item.DELETED || count < 1','if (i.kind == Item.DELETED || count < 1'),
('spoilt voices stay','Tapes.kt','if (!i.whole && h.voices.spoilt(voice)) {','if (false) {'),
('spoilt seals ignored','Hearth.kt','if (store(i).spoilt(voice)) again(i)','if (false) again(i)'),
('spoilt photos stay','Album.kt','if (h.media.spoilt(voice)) {','if (false) {'),
('never unsure','Hearth.kt','i.unsure = history && i.author != me',''),
('anybody confirms','Hearth.kt','previous.unsure && !history && previous','previous.unsure && previous'),
('approval untold','Hearth.kt','        tellApproval(device)\n        tellVersion(p)','        tellVersion(p)'),
('history from outsiders','Hearth.kt','if (history && (!i.isFor(from.id) || i.time > welcomed + Keys.SKEW)) return','if (history && i.time > welcomed + Keys.SKEW) return'),
('history from later','Hearth.kt','if (history && (!i.isFor(from.id) || i.time > welcomed + Keys.SKEW)) return','if (history && !i.isFor(from.id)) return'),
('approvals forever','Hearth.kt','            if (a.by != 0 && (p == null || !p.admin || p.gone)) continue\n',''),
('former admins approve','Hearth.kt','kind == UPDATE && from.admin ->','kind == UPDATE ->'),
('no change of mind','Hearth.kt','if (theirs == null || a.at > theirs.at)','if (theirs == null || a.version > theirs.version)'),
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
        kotlinc = [KOTLIN + '/bin/kotlinc', '-no-reflect', '-jvm-target', '1.8', '-d', d + '/out']
        if change and 'const val' not in change[1]: # only what a function does: the other files stay as they were compiled
            shutil.copytree(KEPT, d + '/out')
            build = subprocess.run([*kotlinc, '-cp', KEPT + os.pathsep + VENDOR, '-Xfriend-paths=' + KEPT, path], capture_output=True, text=True)
        else: build = subprocess.run([*kotlinc, '-cp', VENDOR, *sources], capture_output=True, text=True)
        if build.returncode: return 'BROKEN: does not compile', build.stderr
        if not change: shutil.copytree(d + '/out', KEPT)
        lib = d + '/out' + os.pathsep + VENDOR + os.pathsep + KOTLIN + '/lib/kotlin-stdlib.jar'
        build = subprocess.run(['javac', '-encoding', 'UTF-8', '-cp', lib, '-d', d + '/out', *[s for s in sources if s.endswith('.java')]], capture_output=True, text=True)
        if build.returncode: return 'BROKEN: does not compile', build.stderr
        try: run = subprocess.run(['java', '-ea', '-Dseed=' + SEED, '-cp', lib, 'app.lumbre.CoreTest', 'attacks'], capture_output=True, text=True, timeout=240)
        except subprocess.TimeoutExpired: return 'BROKEN: never ends', ''
        if run.returncode == 0: return 'passes', ''
        why = [l for l in run.stderr.splitlines() if l.startswith('Exception in thread')]
        return ('noticed: ' + why[0].split(': ', 1)[-1] if why else 'BROKEN: failed without saying why'), run.stdout + run.stderr

CORE = re.search(r'for f in (.*?); do', open(os.path.join(HERE, 'test.sh')).read())[1].split()
PART, PARTS = map(int, sys.argv[1].split('/')) if len(sys.argv) > 1 else (1, 1)
if not 1 <= PART <= PARTS: sys.exit('no such part')
MINE = M[PART - 1::PARTS]
print('SEED=' + SEED)
TEMP = tempfile.TemporaryDirectory()
KOTLIN = subprocess.run(['sh', os.path.join(HERE, 'kotlin.sh'), TEMP.name + '/compiler'], capture_output=True, text=True, check=True).stdout.strip()
KEPT = TEMP.name + '/kotlin'
VENDOR = TEMP.name + '/vendor'
os.mkdir(VENDOR)
subprocess.run(['sh', os.path.join(HERE, 'sums.sh'), 'vendor'], check=True)
subprocess.run(['javac', '--release', '8', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options', '-d', VENDOR, *glob.glob(os.path.join(HERE, 'vendor/bouncycastle/*/src/main/java/**/*.java'), recursive=True)], capture_output=True, check=True)
result, log = attempt('nothing')
print('nothing taken away:', result, flush=True)
if result != 'passes': sys.exit(log or 1)
bad = 0
workers = concurrent.futures.ThreadPoolExecutor(os.cpu_count()) # each one has a copy of its own
for (name, *_), (result, log) in zip(MINE, workers.map(lambda m: attempt(m[0], m[1:]), MINE)):
    good = result.startswith('noticed')
    print('  ok ' if good else 'FAILED', name, '->', result, flush=True)
    if not good: print(log[-3000:])
    bad += not good
print(len(MINE), 'of', len(M), 'taken away one at a time,', bad, 'not noticed')
sys.exit(1 if bad else 0)
