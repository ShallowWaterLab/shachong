#!/usr/bin/env bash
# 在沙箱里另起测试服务（端口 8851，临时目录），跑回归测试。不碰正在用的服务。
# 用法：server/tests/run_sandbox.sh [claude|hermes|unit]   不写就全跑
#   unit    权限档位、Hermes 入口的规则（不联网，几秒）
#   claude  实时推送、中断、历史（需要电脑上的 claude 已登录）
#   hermes  Hermes 入口（需要能运行 hermes acp；没装就跳过）
# 测试会话跑完自动删掉。全部通过时退出码是 0。
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"; PY="$HERE/../.venv/bin/python"; WHAT="${1:-all}"; FAIL=0
unset XDG_CONFIG_HOME XDG_DATA_HOME XDG_STATE_HOME XDG_CACHE_HOME
PORT="${SANDBOX_PORT:-8851}"
T=$(mktemp -d /tmp/pc_sandbox.XXXX); mkdir -p "$T/proj" "$T/data"
echo "[{\"name\":\"T\",\"path\":\"$T/proj\"},{\"name\":\"H\",\"path\":\"$T/proj\",\"agent\":\"hermes\"}]" > "$T/projects.json"
echo '{"permission_mode":"default"}' > "$T/settings.json"
SRV=""
start() {   # start <空闲回收秒数>
  PHONE_CLAUDE_PORT=$PORT PHONE_CLAUDE_IDLE=$1 PHONE_CLAUDE_PROJECTS="$T/projects.json" PHONE_CLAUDE_SETTINGS="$T/settings.json" \
    PHONE_CLAUDE_DATA="$T/data" PHONE_CLAUDE_RELEASE="$T" "$PY" "$HERE/../server.py" > "$T/server.log" 2>&1 < /dev/null &
  SRV=$!; sleep 3
  if ! kill -0 "$SRV" 2>/dev/null; then echo "测试服务没起来："; tail -3 "$T/server.log"; exit 1; fi
}
stop() { [ -n "$SRV" ] && { kill "$SRV" 2>/dev/null; wait "$SRV" 2>/dev/null; SRV=""; }; }
cleanup() { stop; rm -rf "$HOME/.claude/projects/$(echo "$T/proj" | sed 's/[^a-zA-Z0-9]/-/g')" "$T"; }
trap cleanup EXIT
run() { echo "=== $1"; "$PY" "$HERE/$1.py" "${@:2}"; local rc=$?; [ $rc = 0 ] || FAIL=1; SUM="${SUM:-}$1=$rc "; }

if [ "$WHAT" = all ] || [ "$WHAT" = unit ]; then run test_modes; run test_hermes_unit; fi
if [ "$WHAT" = all ] || [ "$WHAT" = claude ]; then
  start 1800; run test_bg "$PORT" "$T/data/token"; run test_edge "$PORT" "$T/data/token"; stop
fi
if [ "$WHAT" = all ] || [ "$WHAT" = hermes ]; then
  H="${PHONE_CLAUDE_HERMES_BIN:-$HOME/.local/bin/hermes}"; [ -x "$H" ] || H="$(command -v hermes)"
  if [ -n "$H" ] && "$H" acp --check >/dev/null 2>&1; then
    start 8; run test_hermes "$PORT" "$T/data/token" "$T/proj" "$T/server.log"
    [ "${KEEP_LOG:-}" ] && cp "$T/server.log" "$KEEP_LOG"; stop
  else echo "没装 Hermes，跳过 test_hermes"; fi
fi
echo "${SUM:-}（0 = 通过）"
exit $FAIL
