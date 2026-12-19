#!/usr/bin/env bash
# Stop hook: 응답이 끝날 때 Java 변경이 있으면 한 번 컴파일해 에러를 알려 준다.
# - Java 변경(HEAD 대비 diff + 추적 안 하는 .java)이 없으면 아무것도 하지 않는다.
# - 마지막으로 컴파일에 성공한 상태와 같으면(해시 동일) 다시 컴파일하지 않는다.
# - 실패하면 decision=block으로 Claude에게 에러를 돌려줘 이어서 고치게 한다.
#   이미 Stop hook 때문에 이어 가는 중(stop_hook_active=true)이면 막지 않고 경고만 한다.
# 외부 의존: git, sha1sum, awk (Git Bash 기본). jq 없이 동작한다.

set -u

input="$(cat)"
project_dir="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project_dir" || exit 0

state_dir="build/claude-hooks"
hash_file="$state_dir/java-compile-ok.sha1"

changed_diff="$(git diff HEAD -- '*.java' 2>/dev/null)"
untracked="$(git ls-files --others --exclude-standard -- '*.java' 2>/dev/null)"

if [ -z "$changed_diff" ] && [ -z "$untracked" ]; then
  exit 0
fi

current_hash="$(
  {
    printf '%s\n' "$changed_diff"
    if [ -n "$untracked" ]; then
      printf '%s\n' "$untracked" | while IFS= read -r f; do
        printf '%s\n' "$f"
        git hash-object -- "$f" 2>/dev/null
      done
    fi
  } | sha1sum | awk '{print $1}'
)"

if [ -f "$hash_file" ] && [ "$(cat "$hash_file")" = "$current_hash" ]; then
  exit 0
fi

output="$(./gradlew compileJava compileTestJava -q --console=plain 2>&1)"
status=$?

if [ "$status" -eq 0 ]; then
  mkdir -p "$state_dir"
  printf '%s' "$current_hash" > "$hash_file"
  exit 0
fi

# 에러 줄(파일:줄: error:)과 바로 뒤 2줄만 추려 40줄로 자른다. 못 찾으면 원문 끝부분.
# Gradle이 실패 요약에 같은 에러를 들여써서 한 번 더 찍으므로 들여쓴 줄은 건너뛴다.
summary="$(printf '%s\n' "$output" | awk '/^[^ \t].*\.java:[0-9]+: error:/{n=3} n>0{print; n--}' | head -n 40)"
if [ -z "$summary" ]; then
  summary="$(printf '%s\n' "$output" | tail -n 30)"
fi

# JSON 문자열 이스케이프. awk gsub의 치환 문자열 속 \\ 해석은 구현마다 달라서
# (gawk 기본 모드는 \\, POSIX 모드는 \ 하나) 백슬래시 처리는 sed로 한다.
# 1) 탭·줄바꿈을 뺀 제어문자 제거(CR, ESC 색상 코드 등) 2) 백슬래시 3) 따옴표 4) 탭 5) 줄바꿈을 \n으로 연결
json_escape() {
  local tab
  tab="$(printf '\t')"
  tr -d '\000-\010\013-\037' \
    | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' -e "s/${tab}/\\\\t/g" \
    | awk 'BEGIN{ORS=""} { if (NR>1) print "\\n"; print }'
}

if printf '%s' "$input" | grep -Eq '"stop_hook_active"[[:space:]]*:[[:space:]]*true'; then
  msg="$(printf 'Java 컴파일 에러가 아직 남아 있습니다 (./gradlew compileJava compileTestJava):\n%s' "$summary" | json_escape)"
  printf '{"systemMessage":"%s"}\n' "$msg"
  exit 0
fi

reason="$(printf 'Java 컴파일 실패 (./gradlew compileJava compileTestJava). 응답을 끝내기 전에 아래 에러를 고치거나, 의도한 중간 상태라면 그 이유를 사용자에게 알려 주세요.\n%s' "$summary" | json_escape)"
printf '{"decision":"block","reason":"%s"}\n' "$reason"
exit 0
