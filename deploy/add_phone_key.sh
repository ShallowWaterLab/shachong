#!/usr/bin/env bash
# 把 App 显示的公钥加到 SSH 服务器的 authorized_keys，并限制这把钥匙：
# 不能登录 shell，只能转发到那台机器的 127.0.0.1:<服务端口>。
#
# 用法：
#   直连（加到本机）：      deploy/add_phone_key.sh "<App 里复制的公钥>"
#   经中转服务器：          deploy/add_phone_key.sh --via <ssh 别名> "<App 里复制的公钥>"
set -euo pipefail
VIA=""
if [ "${1:-}" = --via ]; then VIA="${2:?--via 后面要跟 ssh 别名}"; shift 2; fi
KEY="${1:?用法: $0 [--via ssh别名] \"<App 里复制的公钥>\"}"
[[ "$KEY" =~ ^ssh-(rsa|ed25519)\ [A-Za-z0-9+/=]+ ]] || { echo "这不像一把 SSH 公钥"; exit 1; }
PORT="${PHONE_CLAUDE_PORT:-8846}"
LINE="restrict,port-forwarding,permitopen=\"127.0.0.1:$PORT\",command=\"/bin/false\" $KEY"
echo "将在 ${VIA:-本机} 的 ~/.ssh/authorized_keys 末尾追加："
echo "  $LINE"
read -rp "确认？[y/N] " a; [ "$a" = y ] || exit 1
ADD='umask 077; mkdir -p ~/.ssh; cat >> ~/.ssh/authorized_keys'
if [ -n "$VIA" ]; then printf '%s\n' "$LINE" | ssh "$VIA" "$ADD"; else printf '%s\n' "$LINE" | sh -c "$ADD"; fi
echo "已添加。"
