#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
#
# Usage: tools/spec.py check          spec/ is as it was copied
#        tools/spec.py pull JANUSOS   copy the protocol's specification from a JanusOS tree
#
# spec/ is a copy: the specification, the schemas and the conformance vectors of the Janus Companion
# Protocol belong to JanusOS. Only spec/AGENTS.md is ours. copies.py has how a copy is held to be one.

import pathlib
import shutil
import sys

from copies import Copy

SPEC = pathlib.Path(__file__).resolve().parent.parent / 'spec'
PARTS = {
    'docs/architecture/companion-protocol.md': 'protocol.md',
    'companion/proto': 'proto',
    'companion/vectors': 'vectors',
}
# What only the firmware builds its schemas with
NOT_OURS = shutil.ignore_patterns('*.options', 'CMakeLists.txt')


def bring(tree):
    for source, name in PARTS.items():
        source, target = pathlib.Path(tree) / source, SPEC / name
        if target.is_dir():
            shutil.rmtree(target)
        if source.is_dir():
            shutil.copytree(source, target, ignore=NOT_OURS)
        else:
            SPEC.mkdir(exist_ok=True)
            shutil.copyfile(source, target)


if __name__ == '__main__':
    spec = Copy(SPEC, ['AGENTS.md'], 'tools/spec.py', 'JanusOS')
    if sys.argv[1:] == ['check']:
        sys.exit(spec.check())
    if len(sys.argv) == 3 and sys.argv[1] == 'pull':
        sys.exit(spec.pull(sys.argv[2], PARTS, lambda: bring(sys.argv[2])))
    sys.exit('usage: tools/spec.py check | pull JANUSOS')
