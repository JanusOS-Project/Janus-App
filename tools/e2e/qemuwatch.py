# SPDX-License-Identifier: GPL-3.0-only
#
# JanusOS itself as the watch of the end-to-end test: the firmware in QEMU, started by the bridge of
# its simulator, with a virtual controller on the emulator's radio. How to build the two is in the
# firmware's docs/development/testing.md, "A phone for QEMU"; docs/testing.md here says what to add.
#
# The controllers of the emulator's radio cannot be moved away or switched off from outside. So the
# line between the firmware and its controller goes through a Relay, which can end a connection and
# keep an advertisement off the air.
import pathlib
import re
import socket
import subprocess
import tempfile
import threading
import time

from watch import Failed, Watch, check

DISCONNECT, ADVERTISE = 0x0406, 0x200A
COMMAND, DATA, EVENT, ISO = 1, 2, 4, 5
# Where the length of a packet is, and in how many bytes
LENGTH = {COMMAND: (2, 1), DATA: (2, 2), EVENT: (1, 1), ISO: (2, 2)}


def packets(connection):
    """HCI packets with their H4 type, from a socket."""
    stream = connection.makefile('rb')
    while kind := stream.read(1):
        at, size = LENGTH[kind[0]]
        head = stream.read(at + size)
        yield kind + head + stream.read(int.from_bytes(head[at:], 'little') & 0x3FFF)


class Relay:
    """Between a firmware and its controller, both by H4 over TCP. Says no word of its own unless told."""

    def __init__(self, controller):
        host, port = controller.rsplit(':', 1)
        self.controller = (host, int(port))
        self.server = socket.create_server(('127.0.0.1', 0))
        self.where = f'127.0.0.1:{self.server.getsockname()[1]}'
        self.handle, self.wanted, self.hidden = None, None, False
        self.mine = []
        self.lock = threading.Lock()
        self.up = self.down = None
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        """One firmware after the other: each start of it is a new controller."""
        while True:
            try:
                self.down, _ = self.server.accept()
            except OSError:
                return
            self.up = socket.create_connection(self.controller)
            for end in (self.down, self.up):
                end.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            self.handle, self.wanted, self.mine = None, None, []
            threading.Thread(target=self.carry, args=(self.down, self.up, self.command), daemon=True).start()
            threading.Thread(target=self.carry, args=(self.up, self.down, self.event), daemon=True).start()

    def carry(self, source, sink, look):
        try:
            for packet in packets(source):
                if packet := look(packet):
                    with self.lock:
                        sink.sendall(packet)
        except OSError:
            pass
        for end in (source, sink):
            end.close()

    def command(self, packet):
        if packet[0] == COMMAND and int.from_bytes(packet[1:3], 'little') == ADVERTISE:
            self.wanted = packet
            if self.hidden:
                # The controller answers as if it did
                return packet[:-1] + b'\0'
        return packet

    def event(self, packet):
        if packet[0] != EVENT:
            return packet
        code, about = packet[1], packet[3:]
        if code == 0x3E and about[0] in (0x01, 0x0A) and about[1] == 0:
            self.handle = about[2:4]
        elif code == 0x05:
            self.handle = None
        elif code in (0x0E, 0x0F):
            # Command Complete, Command Status: not for the firmware if the command was not its own
            opcode = int.from_bytes(about[1:3] if code == 0x0E else about[2:4], 'little')
            if opcode in self.mine:
                self.mine.remove(opcode)
                return None
        return packet

    def say(self, opcode, about):
        self.mine.append(opcode)
        with self.lock:
            self.up.sendall(bytes([COMMAND]) + opcode.to_bytes(2, 'little') + bytes([len(about)]) + about)

    def drop(self):
        if self.handle:
            # Remote user terminated connection: one of the few reasons that may be given
            self.say(DISCONNECT, self.handle + b'\x13')

    def hide(self):
        self.hidden = True
        if self.handle:
            self.drop()
        else:
            self.say(ADVERTISE, b'\0')

    def show(self):
        self.hidden = False
        if not self.handle and self.wanted:
            self.say(ADVERTISE, self.wanted[-1:])

    def close(self):
        self.server.close()


# What the firmware says, and what happened then
EVENTS = [
    (r'phone/pairing: state=1 number=(\d+)', lambda m: ('number', {'number': f'{int(m[1]):06}'})),
    (r'phone/pairing: state=3', lambda m: ('paired', {})),
    (r'phone/pairing: state=4', lambda m: ('not-paired', {})),
    (r'a phone says hello, version (\S+)\.', lambda m: ('hello', {'version': m[1]})),
    (r'the phone has ended the session, reason (\d+)',
     lambda m: ('closed', {'by': 'phone', 'reason': 'DONE' if m[1] == '0' else m[1]})),
    (r'the phone wants to be forgotten', lambda m: ('closed', {'by': 'watch', 'reason': 'FORGOTTEN'})),
    (r'link\w*: disconnected', lambda m: ('disconnected', {})),
    (r'clock moved by (-?\d+) s', lambda m: ('time', {'moved': int(m[1])})),
    (r'phone/locate: on=(\d)', lambda m: ('located', {'seconds': 30 * int(m[1])})),
    (r'phone/find: status=(-?\d+)', lambda m: ('answered', {'status': FOUND.get(m[1], m[1])})),
    (r'phone/music_ctl: status=(-?\d+)', lambda m: ('steered', {'done': m[1] == '0', 'status': m[1]})),
]
# The outcomes of phone/find: datacenter/topics/phone.h
FOUND = {'0': 'OK', '-6': 'DENIED', '-2': 'NO_PHONE'}
# What the sensor counts from after a start: drivers/sensor/sim_health.c
SENSOR = 8432
ENDED = 'the simulator has ended'
# A setting that is on or off. An older firmware does not have it
SWITCH = {'0': False, '1': True}
# phone/music: enum dc_music_state and enum dc_music_action, in datacenter/topics/phone.h
MUSIC = ('NO_PHONE', 'NOT_ALLOWED', 'NOTHING', 'TRACK')
STEER = ('play', 'pause', 'next', 'previous', 'volume')
WATCHED = ('phone/pairing', 'phone/link', 'phone/locate')


class QemuWatch(Watch):
    """JanusOS in QEMU. Commands go to its simulator (main/sim/sim_cmd.c), as lines."""

    # Both come from the chip, and QEMU's chip is always the same
    address, name = 'F1:BE:D5:B2:2B:AF', 'JanusOS'
    known = restarts = screen = True

    def __init__(self, build, hci):
        self.bridge = pathlib.Path(build) / 'bridge' / 'janus_bridge'
        self.firmware = pathlib.Path(build) / 'zephyr' / 'zephyr.elf'
        self.relay = Relay(hci)
        self.home = tempfile.TemporaryDirectory(prefix='janus-e2e-')
        self.log, self.seen = [], 0
        self.more = threading.Condition()
        self.process, self.counter = None, SENSOR

    def start(self):
        self.process = subprocess.Popen(
            [self.bridge, '--hci', self.relay.where, '--flash', f'{self.home.name}/flash.bin', '--script', '-',
             self.firmware],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        threading.Thread(target=self.read, args=(self.process,), daemon=True).start()
        self.ready()

    def ready(self):
        self.line('advertising as', 60)
        self.counter = SENSOR
        for topic in WATCHED:
            self.send(f'dc watch {topic}')
            self.line(f'{topic}: ')

    def stop(self):
        if self.process:
            self.process.terminate()
            self.process.wait()
        self.relay.close()
        self.home.cleanup()

    def read(self, process):
        # A line of the log can come in the middle of an answer
        begun = ''
        for raw in process.stdout:
            line = raw.decode(errors='replace').rstrip()
            if whole := re.fullmatch(r'(.*?)(\[ *\d+\.\d+\] <\w{3}> .*)', line):
                begun, line = begun + whole[1], whole[2]
            else:
                begun, line = '', begun + line
            with self.more:
                self.log.append(f'{time.strftime("%H:%M:%S")} {line}')
                self.more.notify_all()
        with self.more:
            self.log.append(ENDED)
            self.more.notify_all()

    def send(self, line):
        self.tell(f'x {line}')

    def tell(self, *lines):
        """Lines of the bridge itself, such as those of a finger: ports/mps2/bridge/bridge.c."""
        self.process.stdin.write(''.join(f'{line}\n' for line in lines).encode())
        self.process.stdin.flush()

    def next(self, what, look, seconds):
        """The next line for which `look` returns something, and that."""
        end = time.monotonic() + seconds
        with self.more:
            while True:
                while self.seen < len(self.log):
                    line = self.log[self.seen]
                    self.seen += 1
                    check(line != ENDED and not re.search('FATAL ERROR|ASSERTION FAIL', line), f'the watch: {line}')
                    if found := look(line):
                        return found
                left = end - time.monotonic()
                if left <= 0 or not self.more.wait(left):
                    raise Failed(f'the watch did not say in {seconds} s: {what}')

    def line(self, pattern, seconds=15):
        return self.next(pattern, lambda line: re.search(pattern, line), seconds)

    def get(self, topic):
        """The fields of a state. None of them if the firmware does not have it."""
        self.send(f'dc get {topic}')
        said = self.line(rf"(?: {topic}: |no topic '{topic}')(.*)")[1]
        # A text has spaces, and no quotes
        return dict(re.findall(r'(\w+)=(.*?)(?= \w+=|$)', said))

    def hours(self, fields):
        """From and to, as 22:00-07:00."""
        if 'from_min' not in fields:
            return None
        return '-'.join(f'{int(fields[name]) // 60:02}:{int(fields[name]) % 60:02}' for name in ('from_min', 'to_min'))

    def music(self):
        fields = self.get('phone/music')
        if not fields:
            return None
        if (state := MUSIC[int(fields['state'])]) != 'TRACK':
            return {'state': state}
        playing, cover = fields['playing'] == '1', self.get('phone/cover')
        position = int(fields['position_ms'])
        if playing:
            self.send('uptime')
            since = int(self.line(r'uptime: (\d+) ms')[1]) - int(fields['at_ms'])
            position += since * int(fields['rate_percent']) / 100
        return {
            'state': state, 'playing': playing, 'title': fields['title'], 'artist': fields['artist'],
            'player': fields['player'], 'line': fields['line'],
            'volume': int(fields['volume']) if fields['can_volume'] == '1' else None,
            'position': round(position / 1000), 'length': int(fields['duration_ms']),
            'cover': int(fields['cover']),
            'cover_bytes': int(cover['size']) if cover.get('id') == fields['cover'] != '0' else 0,
        }

    def call(self, command):
        self.send(f'dc call {command}')
        status = self.line(rf'{command.split()[0]}: status=(-?\d+)')[1]
        check(status == '0', f'{command}: {status}')

    def press(self, name):
        """A finger on what has this name in the markup of the page."""
        self.send('targets')
        left, top, width, height = map(int, self.line(rf'target: {name} \[(\d+),(\d+) (\d+)x(\d+)\]').groups())
        self.tell(f'p {left + width // 2} {top + height // 2}', 'wait 60', 'r')

    def turn(self, detents):
        self.send(f'crown {detents}')
        self.line(r'crown turn .*: \w+ taken')

    def look_at_player(self):
        """Its page, by the note that the face shows while there is music."""
        self.press('music')

    def leave(self):
        """Back to the face."""
        self.send('crown press')
        self.line(r'crown press: \w+ taken')

    def texts(self):
        """What can be read on the screen now."""
        self.send('tree')
        self.send('echo that was the tree')
        found = []
        while label := self.line(r'lv_label \[[^]]*\] "(.*)"|lv_label|that was the tree$'):
            if 'lv_label' not in label[0]:
                return found
            # What is off the screen says so before its text
            found += [label[1]] if label[1] else []

    def expect(self, event, seconds=15, **about):
        def look(line):
            for pattern, meaning in EVENTS:
                if found := re.search(pattern, line):
                    what, rest = meaning(found)
                    if what == event and all(rest.get(key) == value for key, value in about.items()):
                        return {'event': what, **rest}
            return None
        return self.next(f'{event} {about or ""}', look, seconds)

    def quiet(self):
        with self.more:
            self.seen = len(self.log)

    def facts(self):
        clock, locale = self.get('time/clock'), self.get('settings/locale')
        quiet, sit = self.get('settings/quiet'), self.get('settings/sit')
        return {
            'battery': int(self.get('power/battery')['percent']),
            'brightness': int(self.get('settings/display')['brightness']),
            # It is published once a minute
            'behind': int(time.time()) - int(clock['epoch']),
            'offset': int(clock['utc_offset_min']),
            'steps': int(self.get('health/steps')['steps']),
            'platform': int(self.get('phone/link')['platform']),
            'automatic': SWITCH.get(self.get('settings/time').get('automatic')),
            'language': locale['language'],
            'automatic_language': SWITCH.get(locale.get('automatic')),
            'refused': None,
            'vibration': SWITCH.get(self.get('settings/haptics').get('on')),
            'quiet': SWITCH.get(quiet.get('automatic')),
            'quiet_hours': self.hours(quiet),
            'sit': SWITCH.get(sit.get('on')),
            'sit_interval': int(sit['interval_min']) if sit else None,
            'sit_hours': self.hours(sit),
            'music': self.music(),
            'told': None,
        }

    def do(self, command, **about):
        getattr(self, 'do_' + command)(**about)

    def do_answer(self, yes=True):
        self.send(f'dc call phone/pair_reply accept={int(yes)}')

    def do_drop(self):
        self.relay.drop()

    def do_hide(self):
        self.relay.hide()

    def do_show(self):
        self.relay.show()

    def do_walk(self, steps):
        self.counter += steps
        self.send(f'health 72 {self.counter}')

    def do_find(self):
        self.send('dc call phone/locate_stop')

    def do_automatic(self, on):
        self.call(f'settings/time_set automatic={int(on)}')

    def do_language(self, code):
        self.call(f'settings/locale_set language={code} automatic=0')

    def do_vibration(self, on):
        self.call(f'settings/haptics_set on={int(on)}')

    def do_quiet(self, on, period):
        self.call(f'settings/quiet_set automatic={int(on)} {self.minutes(period)}')

    def do_sit(self, on, interval, period):
        self.call(f'settings/sit_set on={int(on)} interval_min={interval} {self.minutes(period)}')

    def minutes(self, period):
        since, until = (int(clock[:2]) * 60 + int(clock[3:]) for clock in period.split('-'))
        return f'from_min={since} to_min={until}'

    def do_music(self, action, value=0):
        self.send(f'dc call phone/music_ctl action={STEER.index(action)} value={value}')

    def do_follow(self, on):
        self.call(f'phone/music_follow on={int(on)}')

    def do_ring(self, seconds):
        self.send(f'dc call phone/find seconds={seconds}')

    def do_forget(self):
        self.send('dc call phone/forget')

    def do_lose_keys(self):
        """While the phone is away, so that it is not told."""
        self.relay.hide()
        self.line('disconnected')
        self.call('phone/forget')
        self.relay.show()

    def do_restart(self):
        self.send('dc call system/reboot recovery=0')
        self.ready()
