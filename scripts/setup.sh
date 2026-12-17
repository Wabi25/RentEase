#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
env_file="$repo_root/.env.local"
dry_run=false
verify=false

for arg in "$@"; do
  case "$arg" in
    --dry-run) dry_run=true ;;
    --verify) verify=true ;;
    *) printf 'Unknown option: %s\n' "$arg" >&2; exit 2 ;;
  esac
done

read_local_env() {
  local key="$1"
  [[ -f "$env_file" ]] || return 0
  awk -F= -v key="$key" '
    /^[[:space:]]*#/ { next }
    $1 ~ "^[[:space:]]*" key "[[:space:]]*$" {
      sub(/^[^=]*=/, "")
      sub(/^[[:space:]]*/, "")
      sub(/[[:space:]]*$/, "")
      if ((substr($0, 1, 1) == "\"" && substr($0, length($0), 1) == "\"") ||
          (substr($0, 1, 1) == "\047" && substr($0, length($0), 1) == "\047")) {
        $0 = substr($0, 2, length($0) - 2)
      }
      print
      exit
    }
  ' "$env_file"
}

check_tool() {
  local name="$1" install_hint="$2"
  if command -v "$name" >/dev/null 2>&1; then
    printf '[ok] %s\n' "$name"
    return 0
  fi
  printf '[missing] %s — %s\n' "$name" "$install_hint"
  return 1
}

check_supabase_cli() {
  if command -v supabase >/dev/null 2>&1 || [[ -x "$repo_root/node_modules/.bin/supabase" ]]; then
    printf '[ok] supabase CLI available\n'
    return 0
  fi
  printf '[missing] supabase CLI — npm install --save-dev supabase, then run npx supabase\n'
  return 1
}

show_sha1() {
  local label="$1" keystore="$2" alias="$3" store_password="${4:-}"
  if [[ ! -f "$keystore" ]]; then
    printf '%s SHA-1: unavailable (keystore not found)\n' "$label"
    return
  fi
  if ! command -v keytool >/dev/null 2>&1; then
    printf '%s SHA-1: unavailable (install a JDK with keytool)\n' "$label"
    return
  fi
  local output
  local -a args=(-list -v -keystore "$keystore")
  [[ -n "$alias" ]] && args+=(-alias "$alias")
  [[ -n "$store_password" ]] && args+=(-storepass "$store_password")
  if ! output="$(keytool "${args[@]}" 2>/dev/null)"; then
    printf '%s SHA-1: could not read keystore; check its password and alias\n' "$label"
    return
  fi
  local line
  line="$(printf '%s\n' "$output" | grep -m1 -E '^[[:space:]]*SHA1:[[:space:]]*' || true)"
  if [[ -n "$line" ]]; then
    printf '%s %s\n' "$label" "${line#${line%%[![:space:]]*}}"
  else
    printf '%s SHA-1: not reported by keytool\n' "$label"
  fi
}

verify_setup() {
  local ok=true
  check_tool git 'Install Git from your distribution package manager' || ok=false
  check_tool node 'Install Node.js LTS from https://nodejs.org/' || ok=false
  check_tool npm 'Install Node.js LTS, which includes npm' || ok=false
  check_tool java 'Install a supported JDK (17 or the version required by Android Gradle Plugin)' || ok=false
  check_tool keytool 'Install a JDK that includes keytool' || ok=false
  check_supabase_cli || ok=false
  check_tool firebase 'npm install -g firebase-tools' || ok=false
  check_tool gh 'Install GitHub CLI from https://cli.github.com/' || ok=false
  check_tool gradle 'Install Gradle from https://gradle.org/install/' || ok=false

  local sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
  if [[ -z "$sdk" && -d "$HOME/Android/Sdk" ]]; then sdk="$HOME/Android/Sdk"; fi
  if [[ -n "$sdk" && -d "$sdk" ]]; then
    printf '[ok] Android SDK configured\n'
  else
    printf '[missing] Android SDK — install Android Studio and set ANDROID_HOME or ANDROID_SDK_ROOT\n'
    ok=false
  fi

  local key value
  for key in SUPABASE_PROJECT_REF SUPABASE_URL SUPABASE_ANON_KEY FIREBASE_PROJECT_ID FIREBASE_APPLICATION_ID; do
    value="$(read_local_env "$key")"
    if [[ -n "$value" ]]; then
      printf '[ok] %s configured\n' "$key"
    else
      printf '[missing] %s in .env.local\n' "$key"
      ok=false
    fi
  done
  if git -C "$repo_root" check-ignore -q .env.local; then
    printf '[ok] .env.local is ignored by Git\n'
  else
    printf '[error] .env.local is not ignored by Git; review .gitignore before adding local values\n'
    ok=false
  fi
  if [[ -f "$repo_root/app/google-services.json" ]]; then
    printf '[ok] app/google-services.json exists locally (ignored file)\n'
  else
    printf '[missing] app/google-services.json — add Firebase Android config locally\n'
    ok=false
  fi
  bash "$repo_root/scripts/secret_scan.sh" || ok=false
  printf 'Billing reminder: verify manually that no paid plan/card was enabled.\n'
  [[ "$ok" == true ]]
}

cd "$repo_root"
printf 'RentEase local setup preflight\n'
check_tool git 'Install Git from your distribution package manager' || true
check_tool node 'Install Node.js LTS from https://nodejs.org/' || true
check_tool npm 'Install Node.js LTS, which includes npm' || true
check_tool java 'Install a supported JDK (17 or the version required by Android Gradle Plugin)' || true
check_supabase_cli || true
check_tool firebase 'npm install -g firebase-tools' || true
check_tool gh 'Install GitHub CLI from https://cli.github.com/' || true
check_tool keytool 'Install a JDK that includes keytool' || true
check_tool gradle 'Install Gradle from https://gradle.org/install/' || true
bash "$repo_root/scripts/secret_scan.sh"
show_sha1 'Debug' "$HOME/.android/debug.keystore" androiddebugkey android
if [[ -n "${RENTEASE_RELEASE_KEYSTORE:-}" ]]; then
  show_sha1 'Release' "$RENTEASE_RELEASE_KEYSTORE" '' ''
else
  printf 'Release SHA-1: unavailable (set RENTEASE_RELEASE_KEYSTORE locally; keytool may prompt for its password)\n'
fi

if [[ "$verify" == true ]]; then
  verify_setup || exit 1
  printf 'Local setup checks passed.\n'
  exit 0
fi

project_ref="$(read_local_env SUPABASE_PROJECT_REF)"
if [[ -z "$project_ref" ]]; then
  if [[ "$dry_run" == true ]]; then
    printf 'Dry run: would prompt for the Supabase project reference and save it to ignored .env.local.\n'
  else
    read -r -p 'Supabase project reference (not a password or key): ' project_ref
    if [[ ! "$project_ref" =~ ^[a-z0-9-]+$ ]]; then
      printf 'The project reference must contain only lowercase letters, digits, or hyphens.\n' >&2
      exit 1
    fi
    if ! git check-ignore -q .env.local; then
      printf '.env.local is not ignored by Git; refusing to write local configuration.\n' >&2
      exit 1
    fi
    if [[ ! -f "$env_file" ]]; then
      printf '%s\n' '# Local-only public config; never put service-role keys or secrets here.' > "$env_file"
    fi
    printf 'SUPABASE_PROJECT_REF=%s\n' "$project_ref" >> "$env_file"
  fi
fi
[[ -n "$project_ref" ]] || project_ref='<project-ref>'

printf '\nSuggested commands (printed only; review before running):\n'
printf '  npx supabase link --project-ref %s\n' "$project_ref"
printf '  npx supabase start\n'
printf '  npx supabase db reset\n'
printf '  npx supabase test db\n'
printf '  npx supabase db push\n'
printf '  npx supabase functions deploy <function-name>\n'
printf '  gradle :app:testDebugUnitTest\n'
printf '  firebase login\n'
if [[ "$dry_run" == true ]]; then
  printf 'Dry run complete; no files or cloud resources were changed.\n'
else
  printf 'Preflight complete; no deployment, login, or cloud mutation was run.\n'
fi
