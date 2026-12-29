#!/usr/bin/env bash
# Push a timestamp to a side branch so the public repo stays active.
# GitHub disables scheduled workflows after 60 days without repository activity.
# This must not land on main, or the release workflow would publish every hour.
set -euo pipefail
BRANCH="ci-keepalive"
git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
git fetch origin "$BRANCH" || true
if git rev-parse --verify "origin/${BRANCH}" >/dev/null 2>&1; then
  git checkout -B "$BRANCH" "origin/${BRANCH}"
else
  git checkout --orphan "$BRANCH"
  git rm -rf . >/dev/null 2>&1 || true
fi
mkdir -p .github
date -u +"%Y-%m-%dT%H:%M:%SZ" > .github/keepalive
git add .github/keepalive
if git diff --cached --quiet; then
  echo "Keepalive already up to date."
  exit 0
fi
git commit -m "chore: keep scheduled workflows active"
git push origin "$BRANCH"
