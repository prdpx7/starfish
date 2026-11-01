# Git and secret protection

Private remote: `git@github.com:prdpx7/finesse.git`. A private repository still must not contain secrets. Use `git` for version control operations and `gh` for GitHub operations.

After cloning:

```sh
git config core.hooksPath .githooks
```

Install Gitleaks on PATH (or `~/.local/bin/gitleaks`). The tracked pre-commit hook scans staged changes with default detection rules and redacted output. It supports modern `gitleaks git` and older `gitleaks protect` commands. The hook fails if the scanner is missing or findings exist. Do not bypass it or add broad exclusions to make a failure disappear. Hooks are local configuration: cloning alone does not enable them.

Stage explicit files and inspect the staged diff/file list. Keep upstream checkouts, build outputs, caches, logs, local endpoint credentials, environment files and signing keys out of commits. Run a history scan before publication. If a credential is discovered, remove it from the staged changes and rotate it if it was exposed; deleting it in a later commit does not remove it from history. Gitleaks is a useful check, not a guarantee that every secret pattern is detectable.

Do not put GitHub tokens into the repository or chat. Authenticate using `gh auth login` on the machine when GitHub access is needed. This workspace initially had no authenticated GitHub CLI or working Git SSH access; local commits can proceed, but remote verification/push requires that setup.
