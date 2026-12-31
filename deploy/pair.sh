#!/usr/bin/env bash
# 在服务器终端里显示配对令牌（请你自己运行，令牌不要发到任何对话里）。一般用 setup_qr.sh 扫码更方便。
T="$(dirname "$0")/../server/data/token"
if [ ! -f "$T" ]; then echo "还没有令牌：先启动一次服务（systemctl --user start phone-claude）"; exit 1; fi
echo "把下面的令牌填进 App 的「配对令牌」："
cat "$T"; echo
command -v qrencode >/dev/null && qrencode -t ANSIUTF8 < "$T"
