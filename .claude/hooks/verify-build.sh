#!/usr/bin/env bash
# Stop フック: Claude が応答を終える前に、AGENTS.md の完了前チェックを実行する。
# - main からの差分にも未コミットの変更にもビルドに関わるファイルがなければ何もしない。
# - 前回成功したときから内容が変わっていなければ何もしない。
# - Android SDK が見つからない環境では、実行せずに知らせるだけにする。
# - 失敗したら出力の末尾を stderr に出して exit 2 で返し、Claude に直させる。
#   ただし、このフックで差し戻した後の再実行（stop_hook_active が true）でも失敗したときは、
#   無限に繰り返さないよう差し戻さず、ユーザーに知らせるだけにする。
set -uo pipefail

cd "${CLAUDE_PROJECT_DIR:-$(dirname "$0")/../..}" || exit 0
input=$(cat)
retry=false
echo "$input" | grep -Eq '"stop_hook_active"[[:space:]]*:[[:space:]]*true' && retry=true

relevant='\.(kt|kts|toml|xml|pro|properties)$|^gradlew|^gradle/'

base=$(git merge-base HEAD origin/main 2>/dev/null || git rev-parse HEAD)
changed=$(
    {
        git diff --name-only "$base" HEAD
        git status --porcelain --untracked-files=all | cut -c4-
    } | grep -E "$relevant" | sort -u
)
[ -z "$changed" ] && exit 0

stamp_file=.gradle/claude-verify-stamp
key=$(
    {
        git rev-parse HEAD^{tree}
        git diff HEAD
        git ls-files --others --exclude-standard | grep -E "$relevant" | xargs -r cat
    } | sha256sum | cut -d' ' -f1
)
[ -f "$stamp_file" ] && [ "$(cat "$stamp_file")" = "$key" ] && exit 0

has_sdk=false
for dir in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
    [ -n "$dir" ] && [ -d "$dir" ] && has_sdk=true
done
# local.properties は sdk.dir の行だけを見る
grep -q '^sdk\.dir=' local.properties 2>/dev/null && has_sdk=true
if [ "$has_sdk" = false ]; then
    echo '{"systemMessage": "Android SDK が見つからないため、Stop フックのビルド検証を省きました。CI の結果で確認してください。"}'
    exit 0
fi

log=$(mktemp)
started=$(mktemp) # この実行で書かれた ktlint のレポートを見分けるための目印
if ./gradlew --quiet assembleDebug testDebugUnitTest lintDebug ktlintCheck >"$log" 2>&1; then
    mkdir -p .gradle && echo "$key" >"$stamp_file"
    rm -f "$log" "$started"
    exit 0
fi

if [ "$retry" = true ]; then
    rm -f "$log" "$started"
    echo '{"systemMessage": "完了前チェックが、Claude が修正した後も失敗しています。ターミナルで ./gradlew assembleDebug testDebugUnitTest lintDebug ktlintCheck を実行して確認してください。"}'
    exit 0
fi

{
    echo "完了前チェック（./gradlew assembleDebug testDebugUnitTest lintDebug ktlintCheck）が失敗しました。原因を直してください。出力の末尾:"
    tail -n 80 "$log"
    # ktlint は違反の中身をレポートファイルにしか書かないので、ここで出す
    find app/build/reports/ktlint -name '*.txt' -newer "$started" -size +0 2>/dev/null |
        while read -r report; do
            echo "--- ktlint: $report"
            cat "$report"
        done
} >&2
rm -f "$log" "$started"
exit 2
