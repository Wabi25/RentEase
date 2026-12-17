#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
failed=false

while IFS= read -r file; do
  case "$file" in
    scripts/secret_scan.ps1|scripts/secret_scan.sh) continue ;;
    *.ps1|*.sh|*.kt|*.kts|*.sql|*.toml|*.json|*.xml|*.md|*.properties|*.yml|*.yaml|*.ts) ;;
    *) continue ;;
  esac
  [[ -f "$repo_root/$file" ]] || continue
  if grep -Eq 'sb_secret_[A-Za-z0-9_-]{20,}|SUPABASE_SERVICE_ROLE_KEY[[:space:]]*=[[:space:]]*[^[:space:]]+|-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----' "$repo_root/$file"; then
    printf '[secret-scan] Potential credential pattern in %s\n' "$file"
    failed=true
  fi
done < <(git -C "$repo_root" ls-files --cached --others --exclude-standard)

if [[ "$failed" == true ]]; then
  exit 1
fi
printf '[secret-scan] No credential patterns found in non-ignored text files.\n'
