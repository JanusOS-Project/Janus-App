#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
#
# Usage: newest.py [--commit COMMIT] [--origin URL] [--github FILE]
#
# Which commit of JanusOS is the newest in development, for the workflow that tries the app against it each night:
# that of the branch dev/v* with the highest version, or of main once that has all of it. Everything after this goes
# by the commit, so that one run has one JanusOS. With --commit it is that one, which has to be a full one.
# --github FILE adds commit to a workflow's $GITHUB_OUTPUT.

import argparse
import re
import subprocess
import sys
import tempfile

ORIGIN = 'https://github.com/JanusOS-Project/JanusOS.git'


def newest(origin):
    """The branch and its full commit."""
    with tempfile.TemporaryDirectory(prefix='janus-newest-') as home:
        def git(*arguments, check=True):
            return subprocess.run(['git', '-C', home, *arguments], check=check, stdout=subprocess.PIPE, text=True)
        # Only the commits: no file of it is looked at
        git('clone', '--quiet', '--bare', '--filter=tree:0', origin, '.')
        heads = dict(line.split() for line in git(
            'for-each-ref', '--format=%(refname:strip=2) %(objectname)', 'refs/heads').stdout.splitlines())
        versions = {tuple(map(int, found[1].split('.'))): name for name in heads
                    if (found := re.fullmatch(r'dev/v(\d+(?:\.\d+)*)', name))}
        if versions:
            branch = versions[max(versions)]
            merged = git('merge-base', '--is-ancestor', heads[branch], heads['main'], check=False).returncode
            if merged not in (0, 1):
                sys.exit(f'git cannot tell whether {branch} is merged')
            if merged == 1:
                return branch, heads[branch]
        return 'main', heads['main']


def main():
    parser = argparse.ArgumentParser(description='The newest JanusOS in development')
    parser.add_argument('--commit')
    parser.add_argument('--origin', default=ORIGIN)
    parser.add_argument('--github')
    options = parser.parse_args()
    if options.commit:
        commit, of = options.commit, 'as asked for'
        if not re.fullmatch('[0-9a-f]{40}', commit):
            sys.exit(f'{commit!r} is no full commit of JanusOS')
    else:
        branch, commit = newest(options.origin)
        of = f'the newest, of {branch}'
    print(f'JanusOS {commit}, {of}')
    if options.github:
        with open(options.github, 'a', encoding='utf-8') as file:
            file.write(f'commit={commit}\n')


if __name__ == '__main__':
    main()
