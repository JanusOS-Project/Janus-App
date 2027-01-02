#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
#
# Usage: tools/e2e/newest_test.py    sees newest.py choose in repositories of its own

import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))

from newest import newest  # noqa: E402

WHO = {f'GIT_{role}_{what}': value for role in ('AUTHOR', 'COMMITTER')
       for what, value in (('NAME', 'Nobody'), ('EMAIL', 'nobody@example.org'))}


class NewestTest(unittest.TestCase):
    def setUp(self):
        home = tempfile.TemporaryDirectory()
        self.addCleanup(home.cleanup)
        self.home, self.origin = home.name, f'file://{home.name}'
        self.git('init', '--quiet', '--initial-branch=main')
        self.commit('main')

    def git(self, *arguments):
        return subprocess.run(['git', '-C', self.home, '-c', 'commit.gpgsign=false', *arguments], check=True,
                              capture_output=True, text=True, env=os.environ | WHO).stdout.strip()

    def commit(self, branch):
        """One more on this branch, which begins where main is."""
        if branch != 'main' and not self.git('branch', '--list', branch):
            self.git('branch', branch, 'main')
        # The first of all is made where no branch has a commit yet
        if self.git('branch', '--list'):
            self.git('checkout', '--quiet', branch)
        self.git('commit', '--quiet', '--allow-empty', '-m', branch)
        return self.git('rev-parse', 'HEAD')

    def test_the_highest_version_and_not_the_last_by_name(self):
        for name in ('dev/v0.0.9', 'dev/v0.1', 'dev/other', 'dev/v9-try'):
            self.commit(name)
        wanted = self.commit('dev/v0.0.10')
        self.assertEqual('dev/v0.1', newest(self.origin)[0])
        self.git('branch', '-D', 'dev/v0.1')
        self.assertEqual(('dev/v0.0.10', wanted), newest(self.origin))

    def test_main_once_it_has_all_of_the_branch(self):
        self.commit('dev/v0.0.3')
        self.git('checkout', '--quiet', 'main')
        self.git('merge', '--quiet', '--no-ff', '-m', 'merged', 'dev/v0.0.3')
        self.assertEqual(('main', self.git('rev-parse', 'main')), newest(self.origin))
        wanted = self.commit('dev/v0.0.3')
        self.assertEqual(('dev/v0.0.3', wanted), newest(self.origin))

    def test_main_where_nothing_is_in_development(self):
        self.assertEqual(('main', self.git('rev-parse', 'main')), newest(self.origin))


if __name__ == '__main__':
    unittest.main()
