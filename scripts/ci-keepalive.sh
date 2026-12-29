#!/usr/bin/env bash
# Push a timestamp to a side branch so the public repo stays active.
# GitHub disables scheduled workflows after 60 days without repository activity.
# This must not land on main, or the release workflow would publish on each push.
# Commits at most once every MIN_INTERVAL_DAYS (paired with a biweekly schedule).
set -euo pipefail

BRANCH="ci-keepalive"
MIN_INTERVAL_DAYS=14

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
git fetch origin "$BRANCH" || true

if git rev-parse --verify "origin/${BRANCH}" >/dev/null 2>&1; then
  git checkout -B "$BRANCH" "origin/${BRANCH}"
  if [[ -f .github/keepalive ]]; then
    last_epoch="$(date -u -d "$(tr -d '\n' < .github/keepalive)" +%s 2>/dev/null || echo 0)"
    now_epoch="$(date -u +%s)"
    age_days=$(( (now_epoch - last_epoch) / 86400 ))
    if (( age_days < MIN_INTERVAL_DAYS )); then
      echo "Keepalive is only ${age_days} day(s) old; skipping (min ${MIN_INTERVAL_DAYS})."
      exit 0
    fi
  fi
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
