# SPDX-License-Identifier: GPL-3.0-only
#
# What the end-to-end test needs of a watch, whichever it is.
import abc


class Failed(Exception):
    pass


def check(condition, what):
    if not condition:
        raise Failed(what)


class Watch(abc.ABC):
    address = name = None

    # The phone may know it already, from an earlier run
    known = False
    # Whether it can be told to restart
    restarts = False
    # Whether it has a screen to look at and touch: look_at_player, texts, press, turn and
    # leave in qemuwatch.py
    screen = False
    # Whether it takes a program into its RAM. It can then also be told `allow`, `menu` and `remove`, says `asked` and
    # `starts`, and `runs` is what runs on it: JANUS_OS, which is installed, BOOT_MANAGER, or PROGRAM, out of the RAM.
    # `at` has the address of each, as it was when it last ran
    memory = False
    runs = None
    at = {}
    # What it has said, for whoever looks for a mistake
    log = ()

    @abc.abstractmethod
    def start(self):
        """Begin to advertise, not paired with anybody."""

    @abc.abstractmethod
    def stop(self):
        pass

    @abc.abstractmethod
    def do(self, command, **about):
        """answer, drop, hide, show, walk, beat, ring, automatic, language, vibration, quiet, sit, heart, music, follow,
        forget or lose_keys, and restart if it can: Watch.do_* in fakewatch.py."""

    @abc.abstractmethod
    def facts(self):
        """What it knows: battery, brightness, steps, offset, how many seconds its clock is behind, platform,
        automatic (whether it takes the phone's time) and automatic_language (whether it speaks the phone's
        language), both None if it has no such setting, language (en or zh), refused (how often it was asked to
        take one of the two while that is off, None if it does not say).

        vibration, quiet (Do Not Disturb by itself), quiet_hours (as 22:00-07:00), sit (the reminder to get up),
        sit_interval and sit_hours: None if it has no such setting.

        heart_daily: whether it measures the heart rate by itself, None if it has no sensor for it. heart: the last one
        measured. heart_days: the lowest, the highest and the resting rate of the days it can say that of, by the day,
        as 2026-12-24. Each None if there is none.

        boot_manager: the version of the one beside it, None if it does not say.

        music: None if it does not take what the phone plays, else a dictionary. Its state is NO_PHONE,
        NOT_ALLOWED, NOTHING or TRACK, and with a track there are playing, title, artist, player, line, volume (None
        if it cannot be set), position (in seconds, by now), length (in ms), cover (its number, 0 for none) and
        cover_bytes (how much it has of this one, 0 until it is whole). told: how often the phone has said what
        plays, None if it does not say."""

    @abc.abstractmethod
    def expect(self, event, seconds=15, **about):
        """Wait for the next such event, and return it."""

    @abc.abstractmethod
    def quiet(self):
        """Do not look at what it has said until now."""
