#!/usr/bin/env bash
# 启动 随身沙虫 服务端（只监听 127.0.0.1，端口默认 8846）
cd "$(dirname "$0")"
exec ./.venv/bin/python server.py
