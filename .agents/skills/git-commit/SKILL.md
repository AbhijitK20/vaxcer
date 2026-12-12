---
name: git-commit
description: Create Git commits split into the smallest functional, logical units.
allowed-tools: Bash
---

1. Inspect the changes with `git status` and `git diff`.
2. Split them into the smallest functional, logical units. Keep code and the tests or docs it needs in the same commit.
3. For each unit, stage only its files or hunks and commit with `git commit -s`. If sign-off is not possible, commit without `-s` and tell the user.
4. Verify with `git log` and `git status`.
