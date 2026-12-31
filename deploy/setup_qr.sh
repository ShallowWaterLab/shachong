#!/usr/bin/env bash
# 生成随身沙虫 App 的「连接二维码」：SSH 地址、用户、端口、服务端口、配对令牌和显示名称都在里面。
# 任何装了本服务、能被手机 SSH 登录（直连或经中转服务器）的机器都能用。
#
# 用法：
#   直连（手机直接 SSH 到本机，需要手机能访问到本机，比如同一局域网、Tailscale 或有公网 IP）：
#     deploy/setup_qr.sh --direct [--host 地址] [--user 用户] [--port 22] [--name 名称]
#   经中转服务器（本机用反向隧道把服务挂到中转服务器上，见 install_services.sh --via）：
#     deploy/setup_qr.sh --via <ssh 别名> [--name 名称]
#   其他选项：
#     --out 文件       图片保存位置（默认 server/data/setup_qr.png，权限 600）
#     --terminal       不存图片，直接在终端里显示二维码（请你自己在终端运行，别把输出发到任何对话里）
#
# 令牌不会以文字形式打印出来。二维码里有令牌，用完就删掉图片。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MODE="" HOST="" USER_="" SSH_PORT="" NAME="" VIA="" OUT="$ROOT/server/data/setup_qr.png" TERM_OUT=0
REMOTE_PORT="${PHONE_CLAUDE_PORT:-8846}"
while [ $# -gt 0 ]; do
  case "$1" in
    --direct) MODE=direct ;;
    --via) MODE=via; VIA="${2:?--via 后面要跟 ssh 别名}"; shift ;;
    --host) HOST="$2"; shift ;;
    --user) USER_="$2"; shift ;;
    --port) SSH_PORT="$2"; shift ;;
    --name) NAME="$2"; shift ;;
    --out) OUT="$2"; shift ;;
    --terminal) TERM_OUT=1 ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "不认识的参数：$1（--help 看用法）"; exit 1 ;;
  esac
  shift
done
[ -n "$MODE" ] || { echo "请指定 --direct 或 --via <ssh 别名>（--help 看用法）"; exit 1; }

if [ "$MODE" = via ]; then
  CFG="$(ssh -G "$VIA")"
  HOST="${HOST:-$(awk '/^hostname /{print $2}' <<<"$CFG")}"
  USER_="${USER_:-$(awk '/^user /{print $2}' <<<"$CFG")}"
  SSH_PORT="${SSH_PORT:-$(awk '/^port /{print $2}' <<<"$CFG")}"
else
  # 直连：默认取本机第一个非回环地址
  HOST="${HOST:-$(hostname -I 2>/dev/null | awk '{print $1}')}"
  [ -n "$HOST" ] || HOST="$(ipconfig getifaddr en0 2>/dev/null || true)"   # macOS
  USER_="${USER_:-$(id -un)}"
fi
SSH_PORT="${SSH_PORT:-22}"
NAME="${NAME:-$(hostname -s 2>/dev/null || hostname)}"
[ -n "$HOST" ] || { echo "找不到本机地址，请用 --host 指定"; exit 1; }

TOKEN_FILE="$ROOT/server/data/token"
[ -f "$TOKEN_FILE" ] || { echo "还没有配对令牌：先启动一次服务（会自动生成 $TOKEN_FILE）"; exit 1; }
PY="$ROOT/server/.venv/bin/python"; [ -x "$PY" ] || PY=python3

umask 077
"$PY" -I - "$TOKEN_FILE" "$OUT" "$TERM_OUT" "$HOST" "$USER_" "$SSH_PORT" "$REMOTE_PORT" "$NAME" <<'PY'
import sys, urllib.parse, qrcode
tok_file, out, term, host, user, port, rport, name = sys.argv[1:]
token = open(tok_file).read().strip()
q = urllib.parse.urlencode({"h": host, "u": user, "p": port, "r": rport, "t": token, "n": name})
data = "shachong://setup?" + q
if term == "1":
    qr = qrcode.QRCode(border=2); qr.add_data(data); qr.make(); qr.print_ascii(invert=True)
else:
    qrcode.make(data, box_size=10, border=3).save(out)
PY
[ "$TERM_OUT" = 1 ] || echo "已生成：$OUT"
echo "（名称 $NAME，SSH $USER_@$HOST:$SSH_PORT，服务端口 $REMOTE_PORT，$([ "$MODE" = via ] && echo "经中转 $VIA" || echo 直连)，令牌已写入但不显示）"
