# Git and secret protection

Private remote: `git@github.com:prdpx7/finesse.git`. A private repository still must not contain secrets. Use `git` for version control operations and `gh` for GitHub operations.

After cloning:

```sh
git config user.name "prdpx7"
git config user.email "10064324+prdpx7@users.noreply.github.com"
git config core.hooksPath .githooks
```

Install Gitleaks on PATH (or `~/.local/bin/gitleaks`). The tracked pre-commit hook scans staged changes with default detection rules and redacted output. It supports modern `gitleaks git` and older `gitleaks protect` commands. The hook fails if the scanner is missing or findings exist. Do not bypass it or add broad exclusions to make a failure disappear. Hooks are local configuration: cloning alone does not enable them.

Use that identity for both author and committer; do not substitute Codex. Gitleaks runs as the local pre-commit hook only, not a GitHub Action or CI scan step.

Stage explicit files and inspect the staged diff/file list. Keep upstream checkouts, build outputs, caches, logs, local endpoint credentials, environment files and signing keys out of commits. If a credential is discovered, remove it from the staged changes and rotate it if it was exposed; deleting it in a later commit does not remove it from history. Gitleaks is a useful check, not a guarantee that every secret pattern is detectable.

Do not put GitHub tokens into the repository or chat. Use the existing SSH setup for pushes to origin. GitHub API/PR operations through `gh` require its separate login; do not start an OAuth flow merely to perform an already configured SSH push.
