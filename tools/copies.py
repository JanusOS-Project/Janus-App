# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
#
# A directory that is a copy of files of another repository. Its SHA256SUMS has the checksum of each file
# and the commit they came from, so that an edit here, or half a copy, fails the build. spec.py and
# webota.py say what is copied.

import hashlib
import subprocess


class Copy:
    def __init__(self, place, ours, tool, origin):
        """`ours` are the names of the files in `place` that are written here and not copied."""
        self.place, self.tool, self.origin = place, tool, origin
        self.list = place / 'SHA256SUMS'
        self.ours = {self.list, *(place / name for name in ours)}

    def sums(self):
        files = sorted(p for p in self.place.rglob('*') if p.is_file() and p not in self.ours)
        return [f'{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.relative_to(self.place).as_posix()}'
                for p in files]

    def check(self):
        """0 if every file is as it was copied, and says which ones are not."""
        lines = self.list.read_text(encoding='utf-8').splitlines() if self.list.exists() else []
        want = [x for x in lines if not x.startswith('#')]
        have = self.sums()
        for name in sorted({line[66:] for line in set(want) ^ set(have)}):
            print(f'{self.place.name}/{name}: not as copied. Change it in {self.origin}, then {self.tool} pull')
        return 0 if want == have else 1

    def pull(self, tree, parts, copy):
        """`copy()` brings the files, which are under `parts` in the repository `tree`."""
        def git(*arguments):
            return subprocess.run(['git', '-C', tree, *arguments], check=True, capture_output=True,
                                  text=True).stdout.strip()
        if git('status', '--porcelain', '--', *parts):
            print('what is copied from that tree has changes that are not committed')
            return 1
        commit = git('rev-parse', 'HEAD')
        copy()
        self.list.write_text('\n'.join([f'# {self.origin} {commit}', *self.sums()]) + '\n', encoding='utf-8')
        return 0
