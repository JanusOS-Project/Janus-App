#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
#
# Usage: tools/webota.py check         webota/ is as it was copied
#        tools/webota.py pull WEBOTA   copy the library from a janus-webota tree
#
# webota/ is a copy: the library that sends a program to a watch belongs to the web page for updates. So do the
# page's own texts and its kinds of trouble, which no app contains: the tests hold the app's words against them. Only
# webota/AGENTS.md is ours. copies.py has how a copy is held to be one.

import pathlib
import shutil
import sys

from copies import Copy

WEBOTA = pathlib.Path(__file__).resolve().parent.parent / 'webota'
# A browser's own radio. The phone has another
NOT_OURS = {'ble.js', 'connect.js'}
# What goes over the radio, recorded, and what plays it
PLAYERS = ['clock.mjs', 'host-scenarios.mjs', 'model.mjs', 'scenarios.mjs', 'zip.mjs']
# What the page says, in each of its languages, and of which reason it says what
WORDS = ['page/texts/en.js', 'page/texts/zh.js', 'page/troubles.js']
PARTS = ['lib', *WORDS, *(f'test/{name}' for name in PLAYERS), 'test/rec']


def bring(tree):
    tree = pathlib.Path(tree)
    for name in ('lib', 'page', 'test'):
        shutil.rmtree(WEBOTA / name, ignore_errors=True)
    (WEBOTA / 'test/rec').mkdir(parents=True)
    (WEBOTA / 'lib').mkdir()
    (WEBOTA / 'page/texts').mkdir(parents=True)
    files = [p for p in sorted((tree / 'lib').glob('*.js')) if p.name not in NOT_OURS]
    files += [tree / name for name in WORDS] + [tree / 'test' / name for name in PLAYERS]
    files += sorted((tree / 'test/rec').glob('*.rec'))
    for file in files:
        shutil.copyfile(file, WEBOTA / file.relative_to(tree))


if __name__ == '__main__':
    webota = Copy(WEBOTA, ['AGENTS.md'], 'tools/webota.py', 'janus-webota')
    if sys.argv[1:] == ['check']:
        sys.exit(webota.check())
    if len(sys.argv) == 3 and sys.argv[1] == 'pull':
        sys.exit(webota.pull(sys.argv[2], PARTS, lambda: bring(sys.argv[2])))
    sys.exit('usage: tools/webota.py check | pull WEBOTA')
