#!/usr/bin/env python3
"""假的 `hermes acp`，给 test_hermes_unit.py 用：不联网、不碰真实 Hermes，按提问内容做出各种情况。"""
import json, os, sys

if sys.argv[1:] != ["acp"]:
    sys.exit(2)
if os.path.exists(os.environ.get("FAKE_HERMES_BROKEN", "")):
    sys.exit(3)          # 启动就失败


def out(o): sys.stdout.write(json.dumps(o, ensure_ascii=False) + "\n"); sys.stdout.flush()
def upd(**u): out({"jsonrpc": "2.0", "method": "session/update", "params": {"update": u}})
def say(t, mid="m1"): upd(sessionUpdate="agent_message_chunk", messageId=mid, content={"type": "text", "text": t})


for line in sys.stdin:
    m = json.loads(line); rid, method, p = m.get("id"), m.get("method"), m.get("params") or {}
    def ok(r): out({"jsonrpc": "2.0", "id": rid, "result": r})
    if method == "initialize": ok({})
    elif method == "session/new": ok({"sessionId": "fake-1"})
    elif method == "session/resume":
        say("旧回答的回放"); ok({})          # 真的 Hermes 会先回放旧记录，回复里也没有 sessionId
    elif method == "session/prompt":
        t = p["prompt"][0]["text"]
        if t == "碎": [say(x) for x in ("第一", "段", " ", "\n", "还是第一段")]; ok({"stopReason": "end_turn"})
        elif t == "工具":
            say("先看看"); upd(sessionUpdate="tool_call", toolCallId="t1", title="terminal: ls", rawInput={"tool": "terminal"})
            upd(sessionUpdate="tool_call_update", toolCallId="t1", status="completed", content=[])
            say("看完", "m2"); say("了", "m2"); ok({"stopReason": "end_turn"})
        elif t == "报错": say("说到一半"); out({"jsonrpc": "2.0", "id": rid, "error": {"message": "坏了"}})
        elif t == "崩溃": say("崩之前"); sys.exit(1)
        elif t == "大行": say("x" * 300_000); ok({"stopReason": "end_turn"})
        elif t == "过期确认":
            out({"jsonrpc": "2.0", "id": 7, "method": "session/request_permission", "params": {"toolCall": {"kind": "execute", "title": "x"}, "options": []}})
            ok({"stopReason": "end_turn"})
        else: say("答：" + t); ok({"stopReason": "end_turn"})
