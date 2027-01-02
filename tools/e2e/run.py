#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
#
# The app on an Android emulator against a watch, over the emulator's virtual radio: docs/testing.md,
# "End to end". It drives the app through the debug build's DebugProvider, the system's dialogs through
# uiautomator, and the watch through the class Watch: a made-up one, or JanusOS itself in QEMU.
#
#   tools/e2e/run.py --serial emulator-5554 --apk app/build/outputs/apk/debug/app-debug.apk
#   tools/e2e/run.py ... --player app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
#   tools/e2e/run.py ... --janusos ../JanusOS/build/phone
#   tools/e2e/run.py ... --janusos ../JanusOS/build/phone --jbm ../JanusOS/build/jbm \
#       --program ../JanusOS/build/ram program.zip
#
# Needs adb, and Bumble with grpcio-tools in the Python that runs it (requirements.txt).
import argparse
import json
import pathlib
import queue
import random
import re
import subprocess
import sys
import tempfile
import threading
import time
import xml.etree.ElementTree as ElementTree

from watch import Failed, Watch, check

HERE = pathlib.Path(__file__).resolve().parent
# The id of the debug build, which is also the authority of its DebugProvider. The release has another one, but
# the classes of both have the same names
APP = 'io.github.troymitchell.janus.debug'
CODE = 'io.github.troymitchell.janus'
# Another app that plays music: TestPlayer in app/src/androidTest
PLAYER = f'{APP}.test/{CODE}.player.TestPlayer'
# Its songs, in their order. After the last one comes the first
SONGS = ('Harbour lights', 'Paper boats', 'Kite over the hill')
# The component that the user allows on Android's page for access to notifications
LISTENER = f'{APP}/{CODE}.media.MediaAccessService'
# What the phone speaks. The texts that a step looks for are in English
ENGLISH = 'en-US'


class Phone:
    """The emulator, over adb, and one app on it by its id."""

    def __init__(self, serial, app=APP):
        self.app = app
        self.adb = ['adb', '-s', serial]
        self.release = int(self.shell('getprop ro.build.version.sdk') or 0)

    def run(self, *command, timeout=60):
        done = subprocess.run([*self.adb, *command], capture_output=True, text=True, timeout=timeout, check=False,
                              stdin=subprocess.DEVNULL)
        return done.stdout + done.stderr

    def shell(self, command, timeout=60):
        return self.run('shell', command, timeout=timeout)

    def call(self, method, argument=None):
        """Ask the app: see DebugProvider."""
        extra = f" --arg '{argument}'" if argument is not None else ''
        said = self.shell(f'content call --uri content://{self.app} --method {method}{extra}')
        found = re.search(r'Bundle\[\{json=(.*)\}\]', said)
        check(found, f'the app does not answer to {method}: {said.strip()[:300]}')
        return json.loads(found.group(1))

    def until(self, what, condition, seconds=30):
        """Wait for a state of the app, and return it."""
        end = time.monotonic() + seconds
        while True:
            state = self.call('state')
            if condition(state):
                return state
            if time.monotonic() > end:
                raise Failed(f'not in {seconds} s: {what}. The app says {json.dumps(state)}')
            time.sleep(0.4)

    def link(self, name, seconds=30, problem=None):
        def there(state):
            watch = state.get('watch')
            return watch and watch['link'] == name and watch.get('problem') == problem
        return self.until(f'link {name}', there, seconds)['watch']

    def told(self, method, argument=None, outcome='DONE', seconds=15):
        """Ask the app for something that the watch has to answer."""
        self.call(method, argument)
        self.until(f'{method} is {outcome}', lambda state: state.get('outcome') == outcome, seconds)

    def days(self):
        """All that the phone has of the history."""
        self.call('history')
        self.until('the history', lambda state: 'days' in state)
        time.sleep(0.5)
        return self.call('state')['days']

    def steps(self):
        return sum(day['steps'] for day in self.days())

    def hearts(self):
        """As heart_days of Watch.facts()."""
        found = {day['day']: [day.get(name) for name in ('low', 'high', 'resting')] for day in self.days()}
        return {day: heart for day, heart in found.items() if any(heart)}

    def nodes(self):
        said = self.run('exec-out', 'uiautomator', 'dump', '/dev/tty')
        end = said.rfind('</hierarchy>')
        if end < 0:
            return []
        return list(ElementTree.fromstring(said[said.index('<'):end + len('</hierarchy>')]).iter('node'))

    def find(self, what, matches, seconds=15):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            for node in self.nodes():
                if matches(node):
                    return node
            time.sleep(0.5)
        raise Failed(f'not on the screen in {seconds} s: {what}')

    def tap(self, node):
        left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
        self.shell(f'input tap {(left + right) // 2} {(top + bottom) // 2}')

    def pairing_dialog(self):
        """The number in the system's dialog."""
        node = self.find('the pairing dialog', lambda node: node.get('resource-id', '').endswith(':id/pairing_subhead'))
        return node.get('text')

    def answer_dialog(self, yes):
        button = 'android:id/button1' if yes else 'android:id/button2'
        self.tap(self.find(button, lambda node: node.get('resource-id') == button))

    def association_dialog(self, name):
        """Android 16 and newer: let the app manage this watch, so that it may drop the old key."""
        self.tap(self.find('the watch in the list', lambda node: node.get('text') == name))

    def bonded(self, name):
        said = self.shell('dumpsys bluetooth_manager')
        bonds = said[said.index('Bonded devices:'):].split('\n\n')[0]
        return name in bonds

    def lose_keys(self):
        """All of them, and which services Android remembers of each watch, as when it is unpaired. The app may only drop
        a key after asking the user, so this goes behind its back."""
        self.shell('cmd bluetooth_manager disable; cmd bluetooth_manager wait-for-state:STATE_OFF')
        said = self.shell('su 0 sh -c "rm -f /data/misc/bluedroid/bt_config.* /data/misc/bluetooth/gatt_*" && echo gone')
        self.shell('cmd bluetooth_manager enable; cmd bluetooth_manager wait-for-state:STATE_ON')
        check('gone' in said, f'the old keys: {said}')

    def speak(self, tag):
        """Give the whole phone another language, such as en-US, at once and without a restart. No command of
        Android does that, so the debug build has a program for the shell: SystemLanguage."""
        said = self.shell(f'CLASSPATH=$(pm path {self.app} | cut -d: -f2) app_process / {CODE}.SystemLanguage {tag}')
        # config: mcc310-mnc260-en-rUS-ldltr-..., and without the first two until the phone has its network
        now = self.shell('cmd activity get-config').split('\n')[0]
        check(re.search(f'[ -]{tag.replace("-", "-r")}-', now), f'the phone speaks {tag}: {now} {said[-1000:]}')

    def dialog_is_open(self):
        return any(node.get('resource-id', '').endswith(':id/pairing_subhead') for node in self.nodes())

    def halve(self, on):
        """The same screen in a quarter of the pixels. An emulator that draws by software takes about
        a second for a whole one, and then uiautomator often finds nothing on it."""
        if not on:
            self.shell('wm size reset; wm density reset')
            return
        width, height = map(int, re.search(r'Physical size: (\d+)x(\d+)', self.shell('wm size')).groups())
        density = int(re.search(r'Physical density: (\d+)', self.shell('wm density'))[1])
        self.shell(f'wm size {width // 2}x{height // 2}; wm density {density // 2}')

    def allow_music(self, on):
        """As the switch on Android's page for access to notifications does."""
        self.shell(f'cmd notification {"allow" if on else "disallow"}_listener {LISTENER}')
        self.until(f'access to music: {on}', lambda state: state['musicAllowed'] is on)

    def play(self, about=''):
        """Start the other app, or have it do something: see TestPlayer."""
        said = self.shell(f'am start-foreground-service -n {PLAYER} {about}')
        check('Error' not in said, f'the player: {said}')

    def player(self):
        """What the other app itself has told Android, with its position in seconds by now, and how loud the phone
        is, in percent. The watch hears of all that from Janus alone."""
        said = self.shell('dumpsys media_session; cat /proc/uptime')
        found = re.search(r'TestPlayer .*?state=PlaybackState \{state=(?:\w+\()?(\d).*? position=(\d+).*? '
                          r'updated=(\d+).*?description=(.*?), .*\n([\d.]+) [\d.]+\s*$', said, re.DOTALL)
        check(found, f'no player: {said[-2000:]}')
        playing, position = found[1] == '3', int(found[2]) / 1000
        if playing:
            position += float(found[5]) - int(found[3]) / 1000
        loud = re.search(r'volume is (\d+) in range \[\d+\.\.(\d+)\]',
                         self.shell('cmd media_session volume --stream 3 --get'))
        return {'playing': playing, 'title': found[4], 'position': round(position),
                'volume': round(100 * int(loud[1]) / int(loud[2]))}

    def give(self, file, name):
        """A file into the app's own directory, which only the debug build lets a shell do."""
        there = f'/data/local/tmp/{name}'
        self.run('push', str(file), there, timeout=120)
        said = self.shell(f'chmod 644 {there}; run-as {self.app} sh -c "mkdir -p files; cp {there} files/ && echo done"; '
                          f'rm {there}')
        check('done' in said, f'the file: {said}')

    def open_app(self):
        self.shell(f'am start -W -n {self.app}/{CODE}.MainActivity')

    def service(self):
        """How the service runs, or an empty text."""
        said = self.shell(f'dumpsys activity services {self.app}/{CODE}.WatchService')
        found = re.search(r'isForeground=(\w+).*?types=(\w+)', said, re.DOTALL)
        return ' '.join(found.groups()) if found else ''


class FakeWatch(Watch):
    """fakewatch.py, on a virtual controller of its own."""

    def __init__(self, hci):
        # A new address for each run: the phone still has the keys of the last one
        tail = [random.randrange(256) for _ in range(5)]
        self.address = ':'.join(f'{byte:02X}' for byte in [0xC4, *tail])
        self.name = f'Janus {tail[3]:02X}{tail[4]:02X}'
        self.hci = hci
        self.events, self.log = queue.Queue(), []

    def start(self):
        self.home = tempfile.TemporaryDirectory(prefix='janus-e2e-')
        self.process = subprocess.Popen(
            [sys.executable, '-B', HERE / 'fakewatch.py', '--hci', self.hci, '--name', self.name,
             '--address', self.address, '--keys', f'{self.home.name}/keys.json'],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        threading.Thread(target=self.read, daemon=True).start()
        self.expect('ready')

    def read(self):
        for line in self.process.stdout:
            self.log.append(f'{time.strftime("%H:%M:%S")} {line.rstrip()}')
            if line.startswith('{'):
                self.events.put(json.loads(line))

    def stop(self):
        self.process.stdin.close()
        try:
            self.process.wait(5)
        except subprocess.TimeoutExpired:
            self.process.kill()
        self.home.cleanup()

    def do(self, command, **about):
        self.process.stdin.write(json.dumps({'do': command, **about}) + '\n')
        self.process.stdin.flush()

    def expect(self, event, seconds=15, **about):
        end = time.monotonic() + seconds
        while (left := end - time.monotonic()) > 0:
            try:
                found = self.events.get(timeout=left)
            except queue.Empty:
                break
            if found['event'] == event and all(found.get(key) == value for key, value in about.items()):
                return found
        raise Failed(f'the watch did not say in {seconds} s: {event} {about or ""}')

    def facts(self):
        self.do('facts')
        return self.expect('facts')

    def quiet(self):
        while not self.events.empty():
            self.events.get_nowait()


class Test:
    """The steps, in the order they are written in. Each begins where the one before has ended."""

    def __init__(self, phone, watch, apk, player=None, package=None, live=False):
        self.phone, self.watch, self.apk, self.player, self.package = phone, watch, apk, player, package
        # Whether the real list of versions may be asked
        self.live = live
        # Where a program out of the RAM has been
        self.places = set()

    def pair(self):
        self.watch.quiet()
        self.phone.call('look')
        self.phone.until('the watch is nearby', lambda state: any(
            found['id'] == self.watch.address for found in state['nearby']))
        self.phone.call('pair', self.watch.address)

    def compare_and_confirm(self):
        shown = self.watch.expect('number', 30)['number']
        check(self.phone.pairing_dialog() == shown, 'both show the same number')
        self.watch.do('answer', yes=True)
        self.phone.answer_dialog(yes=True)

    def paired(self):
        self.phone.until('paired', lambda state: state.get('pairing') == 'Paired', 40)
        self.phone.call('look', 'off')
        self.phone.link('Connected')

    def same_history(self):
        total = self.watch.facts()['steps']
        end = time.monotonic() + 20
        while (has := self.phone.steps()) != total:
            check(time.monotonic() < end, f'the phone has {has} steps, the watch {total}')
        self.same_heart()

    def same_heart(self):
        """Of the days that the watch tells here. The phone may have more."""
        end = time.monotonic() + 20
        while True:
            has, wanted = self.phone.hearts(), self.watch.facts()['heart_days'] or {}
            if has.items() >= wanted.items():
                return
            check(time.monotonic() < end, f'the phone has the heart rates {has}, the watch {wanted}')

    def step_install(self):
        said = self.phone.run('install', '-r', '-t', str(self.apk), timeout=180)
        check('Success' in said, said)
        if self.player:
            said = self.phone.run('install', '-r', '-t', str(self.player), timeout=180)
            check('Success' in said, said)
        # A run that was killed may have left another language
        self.phone.speak(ENGLISH)
        self.phone.shell(f'pm clear {self.phone.app}')
        if self.watch.known:
            self.phone.lose_keys()
        for permission in ('BLUETOOTH_SCAN', 'BLUETOOTH_CONNECT', 'POST_NOTIFICATIONS'):
            self.phone.shell(f'pm grant {self.phone.app} android.permission.{permission}')
        self.phone.open_app()
        state = self.phone.until('Bluetooth', lambda state: state['radio'] == 'READY')
        check('watch' not in state, 'no watch is known')
        check(self.phone.service() == '', 'without a watch there is no service')

    def step_find_the_watch(self):
        self.phone.call('look')
        state = self.phone.until('the watch is nearby', lambda state: any(
            found['id'] == self.watch.address for found in state['nearby']))
        found = next(found for found in state['nearby'] if found['id'] == self.watch.address)
        check(found['name'] == self.watch.name, 'its name')

    def step_refuse_on_the_phone(self):
        self.pair()
        self.watch.expect('number', 30)
        self.phone.pairing_dialog()
        self.phone.answer_dialog(yes=False)
        self.watch.do('answer', yes=False)
        self.phone.until('refused', lambda state: state.get('pairing') == 'PAIRING_REFUSED')

    def step_try_again_at_once(self):
        # The watch rests for 3 s after a pairing. The app knows and waits, the user need not
        self.phone.call('pair', self.watch.address)
        self.compare_and_confirm()
        self.paired()
        self.watch.expect('hello', 1)
        # core.proto, Platform
        check(self.watch.facts()['platform'] == 1, 'an Android phone is there')

    def step_the_first_exchange(self):
        # Its clock was wrong. JanusOS says the time by the minute, and an emulator's clock is not this machine's
        facts = self.watch.facts()
        behind = facts['behind'] - (time.time() - int(self.phone.shell('date +%s')))
        check(-5 < behind < 65, f'the time, {behind:.0f} s behind the phone')
        watch = self.phone.until('settings', lambda state: 'brightness' in state['watch'])['watch']
        for name in ('battery', 'brightness'):
            check(watch[name] == facts[name], f'{name}: {watch[name]} on the phone, {facts[name]} on the watch')
        beside = (watch.get('bootManager'), facts['boot_manager'])
        check(beside[0] == beside[1], f'the boot manager, on the phone and on the watch: {beside}')
        self.same_history()

    def step_the_phone_travels(self):
        before = self.phone.shell('getprop persist.sys.timezone').strip()
        self.watch.quiet()
        try:
            self.phone.shell('cmd alarm set-timezone Asia/Tokyo')
            self.watch.expect('time')
            check(self.watch.facts()['offset'] == 540, 'the zone on the watch')
        finally:
            self.watch.quiet()
            self.phone.shell(f'cmd alarm set-timezone {before}')
        self.watch.expect('time')

    def step_the_user_sets_the_clock(self):
        """While the switch is off, turned on either side, the phone travels and does not even ask. The time
        comes at once when it is on again."""
        first = self.watch.facts()
        if first['automatic'] is None:
            return
        home = self.phone.shell('getprop persist.sys.timezone').strip()
        travels = (
            ('Asia/Tokyo', 540, lambda on: self.phone.told('automatic-time', 'on' if on else 'off')),
            (home, first['offset'], lambda on: self.watch.do('automatic', on=on)),
        )
        try:
            for zone, offset, turn in travels:
                turn(False)
                self.phone.until('the switch is off', lambda state: state['watch']['automaticTime'] is False, 5)
                before = self.watch.facts()
                check(before['automatic'] is False, 'both say so')
                self.phone.shell(f'cmd alarm set-timezone {zone}')
                time.sleep(4)
                after = self.watch.facts()
                check(after['offset'] == before['offset'], f'the zone is {after["offset"]}, and was {before["offset"]}')
                check(after['refused'] == before['refused'], 'the phone asks all the same')
                self.watch.quiet()
                turn(True)
                self.watch.expect('time', 5)
                self.phone.until('the switch is on', lambda state: state['watch']['automaticTime'], 5)
                check(self.watch.facts()['offset'] == offset, 'the zone on the watch')
        finally:
            self.phone.shell(f'cmd alarm set-timezone {home}')

    def speaks(self, language, automatic=True):
        """Wait until the watch does, and says to the phone whose language that is."""
        wanted = (language, automatic)
        self.phone.until(f'the watch speaks {language}, automatic {automatic}',
                         lambda state: (state['watch']['language'], state['watch']['automaticLanguage']) == wanted)
        facts = self.watch.facts()
        check((facts['language'], facts['automatic_language']) == wanted, f'both say so: {facts}')

    def step_the_watch_speaks_the_phones_language(self):
        """And English where it does not have that. One that its user has chosen stays, and the phone does not
        even ask, until the user goes back to the phone's."""
        if self.watch.facts()['automatic_language'] is None:
            return
        self.speaks('en')
        try:
            self.phone.speak('zh-CN')
            self.speaks('zh')
            self.phone.speak('fr-FR')
            self.speaks('en')
            self.watch.do('language', code='zh')
            self.speaks('zh', automatic=False)
            before = self.watch.facts()
            self.phone.speak(ENGLISH)
            time.sleep(4)
            self.speaks('zh', automatic=False)
            check(self.watch.facts()['refused'] == before['refused'], 'the phone asks all the same')
            self.phone.told('language', 'phone')
            self.speaks('en')
        finally:
            self.phone.speak(ENGLISH)

    def step_the_service_runs(self):
        # 0x10 is FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        service = self.phone.service()
        check(service in ('true 00000010', 'true 0x00000010', 'true 10'), f'service: {service}')

    def step_steps_arrive_by_themselves(self):
        before = self.phone.call('state')['watch']['steps']
        self.watch.do('walk', steps=250)
        self.phone.until('250 steps more', lambda state: state['watch']['steps'] == before + 250)

    def step_the_heart_rate(self):
        """The latest one comes by itself, and the day with the next sync. To measure it all day is set on either side.
        A watch without the sensor has none of this, and the app knows it."""
        first = self.watch.facts()
        watch = self.phone.call('state')['watch']
        check(watch['hasHeart'] is (first['heart_daily'] is not None), f'has a heart rate: {watch["hasHeart"]}')
        if not watch['hasHeart']:
            check('heart' not in watch and 'heartDaily' not in watch, f'nothing of it: {watch}')
            return
        self.watch.do('beat', bpm=64)
        self.phone.until('the heart rate', lambda state: state['watch'].get('heart') == self.watch.facts()['heart'])
        check(abs(self.watch.facts()['heart'] - 64) <= 3, 'it is the one measured')
        self.phone.told('sync')
        check(self.watch.facts()['heart_days'], 'the watch has a day')
        self.same_heart()
        self.has(heart_daily=first['heart_daily'])
        self.phone.told('heart-daily', 'off')
        self.has(heart_daily=False)
        self.watch.do('heart', on=True)
        self.has(heart_daily=True)
        self.phone.told('heart-daily', 'on' if first['heart_daily'] else 'off')

    def step_change_a_setting(self):
        self.phone.told('brightness', 35)
        self.phone.until('brightness', lambda state: state['watch']['brightness'] == 35)
        check(self.watch.facts()['brightness'] == 35, 'the watch has it')
        self.phone.told('brightness', 60)

    def has(self, seconds=5, **wanted):
        """Wait until both the watch and the app say so. The names are those of Watch.facts()."""
        def on_the_phone(name):
            first, *rest = name.split('_')
            return first + ''.join(word.capitalize() for word in rest)
        self.phone.until(f'{wanted}', lambda state: all(
            state['watch'].get(on_the_phone(name)) == value for name, value in wanted.items()), seconds)
        facts = self.watch.facts()
        check({name: facts[name] for name in wanted} == wanted, f'both say {wanted}: {facts}')

    def step_when_the_watch_is_quiet(self):
        """Vibration, Do Not Disturb by itself and the reminder to get up, set on either side."""
        names = ('vibration', 'quiet', 'quiet_hours', 'sit', 'sit_interval', 'sit_hours')
        first = self.watch.facts()
        if first['quiet'] is None:
            return
        self.has(**{name: first[name] for name in names})
        self.phone.told('vibration', 'off')
        self.has(vibration=False)
        self.phone.told('vibration', 'on')
        self.phone.told('quiet', 'on')
        self.phone.told('quiet-hours', '23:15-06:45')
        self.has(vibration=True, quiet=True, quiet_hours='23:15-06:45')
        self.phone.told('sit', 'off')
        self.phone.told('sit-interval', 45)
        self.phone.told('sit-hours', '08:30-18:00')
        self.has(sit=False, sit_interval=45, sit_hours='08:30-18:00')
        # Neither side takes a period without a length, and it goes no further than the app
        self.phone.told('quiet-hours', '08:00-08:00', outcome='REFUSED_BY_WATCH')
        self.watch.do('vibration', on=False)
        self.has(vibration=False, quiet_hours='23:15-06:45', sit_interval=45)
        self.watch.do('vibration', on=True)
        self.watch.do('quiet', on=False, period='22:30-07:15')
        # Not one of those that the app offers
        self.watch.do('sit', on=True, interval=50, period='10:15-19:45')
        self.has(vibration=True, quiet=False, quiet_hours='22:30-07:15', sit=True, sit_interval=50,
                 sit_hours='10:15-19:45')
        for method, name in (('quiet-hours', 'quiet_hours'), ('sit-interval', 'sit_interval'),
                             ('sit-hours', 'sit_hours')):
            self.phone.told(method, first[name])
        self.phone.told('sit', 'on' if first['sit'] else 'off')

    def plays(self, what, seconds=10, **wanted):
        """Wait until the watch says that this plays, and return all of it."""
        end = time.monotonic() + seconds
        while True:
            music = self.watch.facts()['music']
            if all(music.get(name) == value for name, value in wanted.items()):
                return music
            check(time.monotonic() < end, f'not in {seconds} s: {what}. The watch has {music}')
            time.sleep(0.4)

    def heard(self, what, seconds=10, **wanted):
        """Wait until the other app itself says so."""
        end = time.monotonic() + seconds
        while any((says := self.phone.player())[name] != value for name, value in wanted.items()):
            check(time.monotonic() < end, f'not in {seconds} s: {what}. The player says {says}')

    def shows(self, *texts, seconds=10):
        """Wait until all of them are on the screen of the watch."""
        end = time.monotonic() + seconds
        while not set(texts) <= set(says := self.watch.texts()):
            check(time.monotonic() < end, f'not on the watch in {seconds} s: {texts}. It shows {says}')

    def steer(self, action, value=0, done=True):
        self.watch.do('music', action=action, value=value)
        said = self.watch.expect('steered')
        check(said['done'] is done, f'{action}: {said}')

    def step_music_without_access(self):
        self.has_music = self.player is not None and self.watch.facts()['music'] is not None
        if not self.has_music:
            return
        self.phone.allow_music(False)
        self.plays('the user has not allowed it', state='NOT_ALLOWED')
        self.steer('pause', done=False)
        self.phone.play()
        self.phone.allow_music(True)
        self.plays('the first song, at once', state='TRACK', title='Harbour lights', artist='The Night Ferries',
                   player='Test Player', playing=True, length=200_000)

    def step_the_watch_steers_the_music(self):
        """With the app closed, as it mostly is."""
        if not self.has_music:
            return
        self.phone.shell('input keyevent KEYCODE_HOME')
        self.watch.do('follow', on=True)
        self.plays('it has a volume and a cover', state='TRACK')
        self.steer('pause')
        self.heard('it pauses', playing=False)
        paused = self.plays('it pauses', playing=False)['position']
        time.sleep(2)
        check(self.plays('it stands', playing=False)['position'] == paused, 'the position stands')
        self.steer('play')
        self.plays('it goes on', playing=True)
        self.steer('volume', 100)
        self.plays('as loud as it goes', volume=100)
        self.steer('volume', 40)
        self.plays('less loud', volume=40)
        self.heard('less loud', volume=40)
        self.steer('next')
        self.heard('the next song', title='Paper boats', playing=True)
        song = self.plays('the next song', title='Paper boats', length=210_000, playing=True)
        check(song['position'] < 5, f'it begins at {song["position"]} s')
        self.steer('previous')
        self.plays('the one before', title='Harbour lights')
        self.watch.do('follow', on=False)
        self.phone.open_app()

    def step_the_cover(self):
        """Only while somebody looks, and another one for another song."""
        if not self.has_music:
            return
        self.watch.do('follow', on=True)
        covers = set()
        for action in ('next', 'next'):
            self.steer(action)
            end = time.monotonic() + 20
            while not (music := self.watch.facts()['music']).get('cover_bytes') or music['cover'] in covers:
                check(time.monotonic() < end, f'no cover: {music}')
                time.sleep(0.4)
            check(music['cover_bytes'] <= 32768, f'{music["cover_bytes"]} bytes')
            covers.add(music['cover'])
        self.steer('next')
        self.plays('the first again', title='Harbour lights')

    def step_a_title_that_turns_into_lines(self):
        """The other app writes what is sung where the title was. The watch gets both, and lines only while
        somebody looks."""
        if not self.has_music:
            return
        song = {'title': 'Harbour lights', 'artist': 'The Night Ferries'}
        for line in ('the water is dark', 'the boats are in', '潮水知道回家的路'):
            self.phone.play(f"--es line '{line}'")
            self.plays(f'the line {line}', line=line, **song)
            time.sleep(1)
        self.watch.do('follow', on=False)
        told = self.watch.facts()['told']
        self.phone.play("--es line 'nobody looks'")
        time.sleep(3)
        music = self.watch.facts()['music']
        check(music['title'] == song['title'] and music['line'] != 'nobody looks', f'it has {music}')
        check(self.watch.facts()['told'] == told, 'a line that nobody sees is not sent')
        self.steer('next')
        self.plays('the next song has no line', title='Paper boats', line='')

    def step_music_is_silent_on_the_air(self):
        """A song that goes on is no news, also for one who looks."""
        if not self.has_music:
            return
        self.watch.do('follow', on=True)
        time.sleep(3)
        before = self.watch.facts()
        time.sleep(8)
        after = self.watch.facts()
        went = after['music']['position'] - before['music']['position']
        check(7 <= went <= 10, f'the watch counts on by itself: {went} s')
        check(after['told'] == before['told'], f'the phone has said it {after["told"]} times, not {before["told"]}')
        # While it is away the song changes. The first word after the next Hello has that
        self.watch.quiet()
        self.watch.do('hide')
        self.phone.link('Searching')
        self.phone.play('--ez next true')
        self.watch.do('show')
        self.watch.expect('hello', 60)
        self.plays('the song of now', title='Kite over the hill', artist='Ada and the Looms')
        self.watch.do('follow', on=False)

    def covered(self, title):
        """Wait until the watch has all of this song: also the cover, which comes last. By then it is where the
        player is."""
        end = time.monotonic() + 20
        while (music := self.plays(title, title=title, seconds=20))['cover_bytes'] == 0:
            check(time.monotonic() < end, f'no cover: {music}')
            time.sleep(0.4)
        player = self.phone.player()
        check(abs(player['position'] - music['position']) <= 3, f'the watch is at {music}, the player at {player}')
        return music

    def step_a_finger_on_the_player_of_the_watch(self):
        """Its own page, which asks for lines and covers by itself, also through a connection that breaks."""
        if not self.has_music or not self.watch.screen:
            return
        self.phone.shell('input keyevent KEYCODE_HOME')
        self.watch.look_at_player()
        self.shows('Kite over the hill', 'Ada and the Looms')
        self.covered('Kite over the hill')
        for playing in (False, True):
            self.watch.press('toggle')
            self.heard(f'playing: {playing}', playing=playing)
            self.plays(f'playing: {playing}', playing=playing)
        for button, title in (('next', 'Harbour lights'), ('previous', 'Kite over the hill'),
                              ('next', 'Harbour lights')):
            self.watch.press(button)
            self.heard(button, title=title)
            self.shows(title)
        # Each detent is 5 percent. The phone has 15 steps
        for detents, volume in ((-4, 20), (8, 60), (-4, 40)):
            self.watch.turn(detents)
            self.heard(f'{detents} detents', volume=volume)
            self.plays(f'{detents} detents', volume=volume)
        self.phone.play("--es line 'the water is dark'")
        self.shows('Harbour lights', 'the water is dark')
        self.phone.allow_music(False)
        self.shows('Allow access to music in the Janus app')
        self.phone.allow_music(True)
        self.shows('Harbour lights')

        # The watch has the title already, and the cover is on its way: it takes a second or two
        self.watch.quiet()
        self.watch.press('next')
        self.plays('next', title='Paper boats')
        self.watch.do('drop')
        self.watch.expect('disconnected')
        self.watch.expect('hello', 60)
        song = self.covered('Paper boats')
        check(song['playing'] and song['volume'] == 40 and not song['line'], f'as before: {song}')

        # The song is sung on while it is away, and still has its title
        self.watch.quiet()
        self.watch.do('hide')
        self.shows('Your phone is not nearby')
        self.phone.play("--es line 'the boats are in'")
        self.watch.do('show')
        self.watch.expect('hello', 60)
        self.shows('Paper boats', 'The Night Ferries', 'the boats are in')
        self.covered('Paper boats')

        # Nobody looks any more, and so no line comes
        self.watch.leave()
        self.phone.play("--es line 'nobody looks'")
        time.sleep(3)
        music = self.watch.facts()['music']
        check(music['title'] == 'Paper boats' and not music['line'], f'it has {music}')
        self.phone.open_app()

    def step_a_cover_while_the_connection_settles(self):
        """Five seconds after it was connected a watch of Zephyr's asks for the pace that it wants. The answer has
        to come through also when a cover fills the line right then."""
        if not self.has_music:
            return
        self.watch.do('follow', on=True)
        title = self.watch.facts()['music']['title']
        # A cover comes from half a second after the press on, for a second or more
        for wait in (3.5, 3.8, 4.1):
            title = SONGS[(SONGS.index(title) + 1) % len(SONGS)]
            self.watch.quiet()
            self.watch.do('drop')
            self.watch.expect('disconnected')
            # The user asks for it. By itself the app waits twice as long after each break within a minute, and the
            # next step would have to wait as well
            self.phone.call('keep')
            self.watch.expect('hello', 60)
            time.sleep(wait)
            self.steer('next')
            self.covered(title)
        # So long a host waits for its controller before it gives up
        time.sleep(10)
        self.plays('the watch is well', title=title)
        self.watch.do('follow', on=False)

    def step_the_user_takes_the_access_back(self):
        if not self.has_music:
            return
        self.phone.play('--ez end true')
        self.plays('nothing plays', state='NOTHING')
        self.steer('pause', done=False)
        self.phone.allow_music(False)
        self.plays('it is not allowed any more', state='NOT_ALLOWED')

    def step_find_the_watch_by_its_buzz(self):
        self.phone.told('locate')
        check(self.watch.expect('located')['seconds'] > 0, 'it buzzes')
        self.phone.until('the app says so', lambda state: state['watch']['locating'], 5)
        self.phone.told('locate', 'off')
        check(self.watch.expect('located')['seconds'] == 0, 'it stops')
        self.phone.until('the app says so', lambda state: not state['watch']['locating'], 5)

    def step_the_watch_is_found(self):
        """Who finds the watch touches it. The app hears of it long before the time is up, in the
        background too, where it asks for rare events."""
        for place in ('open', 'closed'):
            if place == 'closed':
                self.phone.shell('input keyevent KEYCODE_HOME')
                time.sleep(2)
            self.watch.quiet()
            self.phone.told('locate')
            check(self.watch.expect('located')['seconds'] > 0, f'it buzzes, the app {place}')
            self.phone.until('the app says so', lambda state: state['watch']['locating'], 5)
            self.watch.do('find')
            check(self.watch.expect('located')['seconds'] == 0, 'found')
            self.phone.until('the app knows', lambda state: not state['watch']['locating'], 5)
        self.phone.open_app()

    def step_find_the_phone(self):
        """With the app closed the notification has the button."""
        self.phone.shell('input keyevent KEYCODE_HOME')
        self.watch.quiet()
        self.watch.do('ring', seconds=30)
        self.watch.expect('answered', status='OK')
        self.phone.until('ringing', lambda state: state['ringing'])
        self.phone.shell('cmd statusbar expand-notifications')
        self.phone.tap(self.phone.find('the button in the notification', lambda node: node.get('text') == 'Found it'))
        self.phone.until('quiet', lambda state: not state['ringing'], 5)
        self.phone.shell('cmd statusbar collapse')

    def step_find_the_phone_with_the_app_open(self):
        """The app's own screen has it, and no notification covers that."""
        self.phone.open_app()
        self.watch.quiet()
        self.watch.do('ring', seconds=30)
        self.watch.expect('answered', status='OK')
        self.phone.until('ringing', lambda state: state['ringing'])
        found = self.phone.find('the button in the app', lambda node: node.get('text') == 'Found it')
        check(found.get('package') == self.phone.app, f'the button is of {found.get("package")}')
        self.phone.tap(found)
        self.phone.until('quiet', lambda state: not state['ringing'], 5)

    def step_no_sound_when_the_phone_shall_be_quiet(self):
        self.phone.shell('cmd notification set_dnd none')
        try:
            self.watch.do('ring', seconds=20)
            self.watch.expect('answered', status='DENIED')
            check(not self.phone.call('state')['ringing'], 'it is quiet')
        finally:
            self.phone.shell('cmd notification set_dnd off')

    def step_the_connection_breaks(self):
        self.watch.quiet()
        self.watch.do('drop')
        self.watch.expect('disconnected')
        self.watch.expect('hello', 40)
        self.phone.link('Connected')
        check(not self.phone.dialog_is_open(), 'the key is still good')

    def step_away_for_a_while(self):
        self.watch.do('hide')
        self.phone.link('Searching')
        self.phone.shell('input keyevent KEYCODE_HOME')
        self.watch.do('walk', steps=333)
        first = self.watch.facts()
        if first['quiet'] is not None:
            self.watch.do('quiet', on=not first['quiet'], period='21:45-05:30')
        time.sleep(8)
        self.watch.do('show')
        self.phone.link('Connected', 60)
        self.same_history()
        if first['quiet'] is not None:
            self.has(quiet=not first['quiet'], quiet_hours='21:45-05:30')
            self.watch.do('quiet', on=first['quiet'], period=first['quiet_hours'])
            self.has(quiet=first['quiet'], quiet_hours=first['quiet_hours'])
        self.phone.open_app()

    def step_bluetooth_off_and_on(self):
        self.phone.shell('cmd bluetooth_manager disable')
        try:
            self.phone.until('off', lambda state: state['radio'] == 'OFF')
            self.phone.link('Searching')
            check(self.phone.service().startswith('true'), 'the service waits')
        finally:
            self.phone.shell('cmd bluetooth_manager enable')
        self.phone.link('Connected', 60)

    def step_the_app_is_ended(self):
        before = self.phone.steps()
        self.phone.shell(f'am force-stop {self.phone.app}')
        self.watch.expect('disconnected')
        self.phone.open_app()
        self.phone.link('Connected', 40)
        check(self.phone.steps() == before, 'the history is still there')
        check(not self.phone.dialog_is_open(), 'the key is still good')

    def step_the_app_is_updated(self):
        self.phone.shell('input keyevent KEYCODE_HOME')
        self.watch.quiet()
        said = self.phone.run('install', '-r', '-t', str(self.apk), timeout=180)
        check('Success' in said, said)
        # Nobody opens it
        self.watch.expect('hello', 60)
        check(self.phone.service().startswith('true'), 'the service runs again')
        self.phone.open_app()

    def step_the_user_disconnects(self):
        self.watch.quiet()
        self.phone.call('keep', 'off')
        self.watch.expect('closed', by='phone', reason='DONE')
        self.watch.expect('disconnected')
        self.phone.link('Off')
        self.phone.until('the service has ended', lambda _: self.phone.service() == '', 10)
        time.sleep(5)
        self.phone.link('Off', 1)
        self.phone.call('keep')
        self.phone.link('Connected', 40)

    def step_a_browser_has_the_watch(self):
        """The app lets go of the watch for the page that installs a new version, and neither calls it back nor forgets
        it. The page itself is not opened here: its library for Bluetooth has tests of its own."""
        self.watch.quiet()
        self.phone.call('lend')
        self.watch.expect('disconnected')
        self.phone.link('WithBrowser')
        # A watch that is just away is found within a few seconds
        try:
            self.watch.expect('hello', 15)
        except Failed:
            pass
        else:
            raise Failed('the app has connected, and the browser would not find the watch')
        self.phone.link('WithBrowser', 1)
        check(self.phone.service().startswith('true'), 'the service waits for the end of it')
        self.phone.call('take-back')
        self.watch.expect('hello', 40)
        self.phone.link('Connected')

    def step_the_app_is_ended_while_a_browser_has_the_watch(self):
        """Nothing of it is kept, so the watch is not left away."""
        self.watch.quiet()
        self.phone.call('lend')
        self.watch.expect('disconnected')
        self.phone.shell(f'am force-stop {self.phone.app}')
        self.phone.open_app()
        self.watch.expect('hello', 40)
        self.phone.link('Connected', 40)

    def step_nothing_to_lend(self):
        """The user has switched the connection off, and that is how it stays."""
        self.phone.call('keep', 'off')
        self.phone.link('Off')
        self.phone.call('lend')
        time.sleep(3)
        self.phone.link('Off', 1)
        self.phone.call('take-back')
        time.sleep(3)
        self.phone.link('Off', 1)
        self.phone.call('keep')
        self.phone.link('Connected', 40)

    def step_nobody_has_looked_for_newer_versions(self):
        """The switch is off, and nobody has asked. Until now the app was opened and connected many times."""
        updates = self.phone.call('state')['updates']
        check(updates['look'] == 'Idle' and 'read' not in updates, f'the app has used the network: {updates}')
        check({one['standing'] for one in updates['programs'].values()} == {'NOT_LOOKED'}, f'it says so: {updates}')

    def step_a_look_without_a_network(self):
        self.phone.shell('svc wifi disable; svc data disable')
        try:
            time.sleep(3)
            self.phone.call('updates')
            updates = self.phone.until('it did not work', lambda state: state['updates']['look'] == 'Failed',
                                       60)['updates']
            check(updates['problem'] == 'NO_NETWORK', f'it says why: {updates}')
            check({one['standing'] for one in updates['programs'].values()} == {'LOOK_FAILED'}, f'not known: {updates}')
        finally:
            self.phone.shell('svc wifi enable; svc data enable')

    def step_the_real_list_of_versions(self):
        """The one request that the app has for the network, as every phone sends it."""
        if not self.live:
            return
        end = time.monotonic() + 90
        while 'read' not in (updates := self.phone.call('state')['updates']):
            # It takes a while until the phone is online again
            check(time.monotonic() < end, f'not read: {updates}')
            if updates['look'] != 'Running':
                self.phone.call('updates')
            time.sleep(2)
        standing = {name: one['standing'] for name, one in updates['programs'].items()}
        check(standing['APP'] in ('Behind', 'Newest', 'NO_RELEASE'), f'this app was compared: {standing}')

    def step_the_watch_restarts(self):
        if not self.watch.restarts:
            return
        self.watch.quiet()
        self.watch.do('restart')
        self.watch.expect('hello', 60)
        self.phone.link('Connected')
        self.same_history()

    def step_the_watch_has_lost_its_keys(self):
        before = self.phone.steps()
        self.watch.do('lose_keys')
        self.phone.link('Blocked', 60, problem='KEY_REFUSED')
        check(self.phone.steps() == before, 'the history stays')

    def step_the_user_does_not_let_the_app_replace_the_key(self):
        if self.phone.release < 36:
            return
        self.pair()
        self.phone.find('the list of watches', lambda node: node.get('text') == self.watch.name)
        self.phone.shell('input keyevent KEYCODE_BACK')
        self.phone.until('refused', lambda state: state.get('pairing') == 'KEY_REFUSED')

    def step_pair_again(self):
        self.pair()
        if self.phone.release >= 36:
            self.phone.association_dialog(self.watch.name)
        self.compare_and_confirm()
        self.paired()
        self.same_history()

    def step_the_watch_forgets_the_phone(self):
        self.watch.do('forget')
        self.phone.link('Blocked', 30, problem='KEY_REFUSED')
        # The app may drop the key now, and nobody is asked a second time
        self.pair()
        self.compare_and_confirm()
        self.paired()

    def step_unpair(self):
        before = self.phone.steps()
        self.watch.quiet()
        self.phone.told('forget', seconds=20)
        self.watch.expect('closed', by='watch', reason='FORGOTTEN')
        check('watch' not in self.phone.call('state'), 'no watch is known')
        check(self.phone.steps() == before, 'the history stays')
        check(not self.phone.bonded(self.watch.name), 'the phone has no key any more')

    def step_pair_by_hand(self):
        """Once through the app's own screens, as a user does."""
        self.watch.quiet()
        self.phone.open_app()
        for text in ('Find my watch', self.watch.name):
            self.phone.tap(self.phone.find(text, lambda node, text=text: node.get('text') == text))
        self.compare_and_confirm()
        self.phone.link('Connected', 40)
        self.same_history()
        steps = f'{self.phone.call("state")["watch"]["steps"]:,} steps'
        self.phone.find(steps, lambda node: node.get('content-desc', '').startswith(steps))

    def send_program(self, target):
        """To the one near by that runs `target`, or to the paired one."""
        def there(state):
            return next((one for one in state['programs'] if (one.get('program') == target if target else one['known'])),
                        None)
        self.phone.give(self.package, 'program.zip')
        self.phone.call('programs')
        found = there(self.phone.until('a watch for the program', there, 40))
        self.watch.quiet()
        self.phone.call('firmware', f'{found["id"]} program.zip')
        self.phone.call('programs', 'off')
        return found

    def run_ends(self, seconds=240):
        state = self.phone.until('the end', lambda state: state['run']['step'] == 'Ended', seconds)
        return state['run']

    def under_way(self, percent, seconds=120):
        return self.phone.until(f'{percent} % are sent', lambda state: state['run'].get('percent', 0) >= percent, seconds)

    def runs_from_ram(self):
        """The program that was sent, at an address that nobody has seen before."""
        end = self.run_ends()
        check(end.get('sent') and re.fullmatch(r'JANUS_OS \S+\+ram(trace)?', end['runs']), f'it runs: {end}')
        check(self.watch.runs == 'PROGRAM', 'on the watch too')
        place = self.watch.at['PROGRAM']
        others = {self.watch.address, self.watch.at['BOOT_MANAGER'], *self.places}
        check(place not in others, f'it is at {place}, and those are taken: {others}')
        self.places.add(place)

    def not_ours(self):
        """Neither the boot manager nor the program out of the RAM knows a phone. Both keep off the address that this one
        has a key for, and the app does not take them for its watch."""
        check(self.watch.at['BOOT_MANAGER'] != self.watch.address, 'the boot manager is at an address of its own')
        self.phone.link('Searching')
        check(self.phone.bonded(self.watch.name), 'the key of the installed one is still there')

    def installed_again(self, seconds=40):
        """The app has found it by itself, with the key that both had, and has asked nobody."""
        self.phone.link('Connected', seconds)
        check((self.watch.runs, self.watch.at['JANUS_OS']) == ('JANUS_OS', self.watch.address), 'at its own address')
        check(self.phone.bonded(self.watch.name) and not self.phone.dialog_is_open(), 'nobody pairs again')
        self.same_history()

    def the_same_number(self, asked):
        """On the phone as on the watch."""
        run = self.phone.until('a number', lambda state: 'number' in state['run'])['run']
        check(run['number'] == asked, f'both show the same number: {run}, {asked}')

    def step_a_program_from_the_menu_of_the_boot_manager(self):
        """The app knows that watch as JanusOS alone, so its user compares a number. This is the first load of all: the
        watch keeps the key of one for ten minutes, and after a restart it waits two for who has it, and asks nobody."""
        if not self.watch.memory:
            return
        self.watch.do('menu')
        self.send_program('BOOT_MANAGER')
        self.the_same_number(self.watch.expect('asked', 40)['number'])
        self.watch.do('allow')
        self.runs_from_ram()
        self.not_ours()

    def over_a_program(self):
        """Send another one while one runs, which gives way to the boot manager like an installed one."""
        found = self.send_program('JANUS_OS')
        check(found['id'] == self.watch.at['PROGRAM'] and not found['known'], f'it is another watch to the app: {found}')
        self.the_same_number(self.watch.expect('number', 40)['number'])
        self.watch.do('answer', yes=True)
        self.watch.expect('starts', 40, program='BOOT_MANAGER')

    def step_another_program_while_one_runs(self):
        if not self.watch.memory:
            return
        self.over_a_program()
        self.runs_from_ram()
        self.not_ours()

    def step_the_user_stops_another_program_while_one_runs(self):
        """What was in the RAM is gone with the restart, so it is the installed one that comes back."""
        if not self.watch.memory:
            return
        self.over_a_program()
        self.under_way(20)
        self.phone.call('firmware-stop')
        end = self.run_ends(60)
        check((end['problem'], end['watch']) == ('STOPPED', 'JANUS_OS_AGAIN'), f'JanusOS runs again: {end}')
        self.installed_again()

    def step_a_program_runs_from_ram(self):
        """The phone is paired: JanusOS gives it the key of the serial service, and nobody is asked."""
        if not self.watch.memory:
            return
        self.send_program(None)
        self.watch.expect('starts', 40, program='BOOT_MANAGER')
        self.under_way(5)
        self.phone.link('Lent')
        self.runs_from_ram()
        self.not_ours()

    def step_a_restart_brings_the_installed_one_back(self):
        if not self.watch.memory:
            return
        self.watch.do('restart')
        self.installed_again(60)

    def step_the_user_stops_a_program(self):
        if not self.watch.memory:
            return
        self.send_program(None)
        self.under_way(20)
        self.phone.call('firmware-stop')
        end = self.run_ends(60)
        check((end['problem'], end['watch']) == ('STOPPED', 'JANUS_OS_AGAIN'), f'JanusOS runs again: {end}')
        self.installed_again()

    def step_the_connection_goes_while_a_program_is_sent(self):
        if not self.watch.memory:
            return
        self.send_program(None)
        self.under_way(20)
        self.watch.do('hide')
        time.sleep(3)
        self.watch.do('show')
        end = self.run_ends(90)
        check(end['problem'] == 'LOST' and end['watch'] == 'JANUS_OS_AGAIN', f'the app says what became of it: {end}')
        self.installed_again()

    def step_a_watch_with_the_boot_manager_alone(self):
        """A new model, say. The phone does not know it, so its user compares a number."""
        if not self.watch.memory:
            return
        self.phone.told('forget', seconds=20)
        self.watch.do('remove')
        self.send_program('BOOT_MANAGER')
        self.the_same_number(self.watch.expect('asked', 40)['number'])
        self.watch.do('allow')
        self.runs_from_ram()


def steps_of(test):
    """The methods step_* with their names, in the order they are written in."""
    return [(name[5:].replace('_', ' '), getattr(test, name)) for name in vars(type(test)) if name.startswith('step_')]


def walk(steps, phone, watch):
    """Take the steps one after the other and say how each went, and whether all went well."""
    try:
        phone.halve(True)
        watch.start()
        for name, step in steps:
            begun = time.monotonic()
            print(f'{name} ...', end=' ', flush=True)
            step()
            print(f'ok, {time.monotonic() - begun:.0f} s', flush=True)
    except (Failed, subprocess.TimeoutExpired) as failure:
        print(f'FAILED: {failure}\n\nThe watch:', *watch.log[-40:], '\nThe phone:', sep='\n')
        print(phone.run('logcat', '-d', '-s', 'Janus', 'AndroidRuntime:E')[-3000:])
        return False
    finally:
        watch.stop()
        phone.halve(False)
    print(f'{len(steps)} steps, all good')
    return True


def reboot(test):
    """The phone starts, and nobody opens the app."""
    test.phone.run('reboot')
    test.watch.expect('disconnected', 60)
    test.phone.run('wait-for-device', timeout=180)
    test.watch.expect('hello', 240)


def main():
    parser = argparse.ArgumentParser(description='The app against a watch, end to end')
    parser.add_argument('--serial', default='emulator-5554', help='of the emulator, for adb')
    parser.add_argument('--apk', type=pathlib.Path, required=True, help='the debug build')
    parser.add_argument('--player', type=pathlib.Path, metavar='APK',
                        help='the package with the tests, which has a player of music. Without it no step has music')
    parser.add_argument('--hci', default='tcp-client:127.0.0.1:6402', help="netsim's port for a controller")
    parser.add_argument('--janusos', type=pathlib.Path, metavar='BUILD',
                        help='a build of JanusOS for QEMU with a radio, in place of the made-up watch')
    parser.add_argument('--jbm', type=pathlib.Path, metavar='BUILD',
                        help='a build of Janus Boot Manager for QEMU with a radio, for a watch with both')
    parser.add_argument('--program', type=pathlib.Path, nargs=2, metavar=('BUILD', 'ZIP'),
                        help='with --jbm: a build of JanusOS that runs from RAM, and the package of it')
    parser.add_argument('--live', action='store_true',
                        help='also read the real list of versions, for which the emulator needs the network')
    parser.add_argument('--reboot', action='store_true', help='restart the phone at the end, which takes minutes')
    options = parser.parse_args()
    if (options.jbm is None) != (options.program is None) or (options.jbm and not options.janusos):
        parser.error('--jbm and --program go together, and with --janusos')
    if options.janusos:
        # Only these need QEMU
        from qemuwatch import QemuChain, QemuWatch
        hci = options.hci.removeprefix('tcp-client:')
        if options.jbm:
            watch = QemuChain(options.janusos, options.jbm, options.program[0], hci)
        else:
            watch = QemuWatch(options.janusos, hci)
    else:
        watch = FakeWatch(options.hci)
    phone = Phone(options.serial)
    test = Test(phone, watch, options.apk, options.player, options.program and options.program[1],
                options.live)
    steps = steps_of(test)
    if options.reboot:
        steps.append(('the phone restarts', lambda: reboot(test)))
    return 0 if walk(steps, phone, watch) else 1


if __name__ == '__main__':
    sys.exit(main())
