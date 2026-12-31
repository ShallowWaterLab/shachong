#!/usr/bin/env bash
# 把服务装成 systemd 用户服务（Linux），开机自启。
#
# 用法：
#   直连：          deploy/install_services.sh
#   经中转服务器：  deploy/install_services.sh --via <ssh 别名>
#                   额外装一个 autossh 反向隧道，把本机 127.0.0.1:<端口> 挂到中转服务器的 127.0.0.1:<端口>。
#                   需要：本机能免密 ssh 到这个别名，装了 autossh。
#
# 环境变量 PHONE_CLAUDE_PORT 可改端口（默认 8846），PHONE_CLAUDE_CWD 可改默认项目目录。
# 要在没登录时也运行，还需要：loginctl enable-linger "$USER"
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${PHONE_CLAUDE_PORT:-8846}"
VIA=""
if [ "${1:-}" = --via ]; then VIA="${2:?--via 后面要跟 ssh 别名}"; fi
U=~/.config/systemd/user; mkdir -p "$U"

cat > "$U/phone-claude.service" <<EOF
[Unit]
Description=随身沙虫 服务端（127.0.0.1:$PORT）

[Service]
Environment=PHONE_CLAUDE_PORT=$PORT
${PHONE_CLAUDE_CWD:+Environment=PHONE_CLAUDE_CWD=$PHONE_CLAUDE_CWD}
ExecStart=$ROOT/server/run.sh
Restart=on-failure
RestartSec=5

[Install]
WantedBy=default.target
EOF
UNITS=(phone-claude.service)

if [ -n "$VIA" ]; then
  command -v autossh >/dev/null || { echo "需要先装 autossh"; exit 1; }
  cat > "$U/phone-claude-tunnel.service" <<EOF
[Unit]
Description=随身沙虫 反向隧道（$VIA 127.0.0.1:$PORT → 本机 127.0.0.1:$PORT）
After=network-online.target

[Service]
Environment=AUTOSSH_GATETIME=0
ExecStart=$(command -v autossh) -M 0 -N -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -o BatchMode=yes -R 127.0.0.1:$PORT:127.0.0.1:$PORT $VIA
Restart=always
RestartSec=10

[Install]
WantedBy=default.target
EOF
  UNITS+=(phone-claude-tunnel.service)
fi

systemctl --user daemon-reload
systemctl --user enable --now "${UNITS[@]}"
systemctl --user --no-pager status "${UNITS[@]}" | grep -E "●|Active"
