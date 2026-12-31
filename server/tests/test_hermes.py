"""Hermes 入口的回归测试，用真的 Hermes（会花一点模型费用，约 2～4 分钟）。由 run_sandbox.sh 调用。
用法：python test_hermes.py <端口> <令牌文件> <项目目录> <server.log>
要求服务端用 PHONE_CLAUDE_IDLE=8 启动，项目 H 是 hermes 入口。会话都建在临时项目目录下，跑完按 ID 删掉。"""
import asyncio, json, os, sqlite3, sys, time
from pathlib import Path
import aiohttp

PORT, TOKEN, PROJ, LOG = sys.argv[1], open(sys.argv[2]).read().strip(), Path(sys.argv[3]), Path(sys.argv[4])
U = f"http://127.0.0.1:{PORT}"
HOME = Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes")))
DB = os.environ.get("PHONE_CLAUDE_HERMES_DB", str(HOME / "state.db"))
bad = 0; watch = []


def check(name, ok, info=""):
    global bad
    bad += not ok
    print(("通过  " if ok else "失败  ") + name + ("" if ok else f"  {info}"), flush=True)


def db(q, *a):
    con = sqlite3.connect(f"file:{DB}?mode=ro", uri=True, timeout=5)
    try: return con.execute(q, a).fetchall()
    finally: con.close()


def all_ids(): return {r[0] for r in db("SELECT id FROM sessions")}
def mine(): return {r[0] for r in db("SELECT id FROM sessions WHERE cwd=?", str(PROJ))}


class Chat:
    """一条手机连接。allow 决定弹出确认时点什么。"""
    def __init__(self, s): self.s, self.ev, self.idle, self.allow, self.sid = s, [], asyncio.Event(), True, None

    async def open(self, sid=None):
        self.ws = await self.s.ws_connect(f"{U}/api/chat?token={TOKEN}", max_msg_size=0)
        await self.ws.send_json({"type": "open", "project": "H", "session_id": sid, "since": -1 if sid else 0})
        self.sid = None; self.task = asyncio.create_task(self.read())
        for _ in range(600):
            if self.sid: return self
            await asyncio.sleep(0.1)
        raise SystemExit(f"失败  会话打不开 {self.ev}")

    async def read(self):
        async for m in self.ws:
            e = json.loads(m.data); t = e["type"]
            if t == "session": self.sid, self.name = e["session_id"], e.get("agent_name"); continue
            self.ev.append(e)
            if t == "permission_request": await self.ws.send_json({"type": "permission", "id": e["id"], "allow": self.allow})
            if t == "busy": (self.idle.clear if e["value"] else self.idle.set)()

    async def ask(self, *texts, wait=240):
        n = len(self.ev); self.idle.clear()
        for i, x in enumerate(texts):
            if i: await asyncio.sleep(1)
            await self.ws.send_json({"type": "prompt", "text": x})
        end = time.time() + wait
        while time.time() < end:   # 有排队的话，等到每条都有结果
            done = [e for e in self.ev[n:] if e["type"] == "result"]
            if len(done) >= len(texts) and self.idle.is_set(): break
            await asyncio.sleep(0.2)
        await asyncio.sleep(0.5)
        return self.ev[n:]

    async def close(self): await self.ws.close(); await self.task


def kinds(ev, t): return [e.get("text", "") for e in ev if e["type"] == t]


async def main():
    q = {"project": "H", "token": TOKEN}
    async with aiohttp.ClientSession() as s:
        async def watcher():
            async with s.ws_connect(f"{U}/api/watch?token={TOKEN}") as w:
                async for m in w: watch.append(json.loads(m.data))
        wt = asyncio.create_task(watcher())
        c = await Chat(s).open(); sid = c.sid
        check("手机能拿到智能体名字", c.name == "Hermes", c.name)

        ev = await c.ask("不要用任何工具。用中文写一段大约 120 字、分成两个自然段的话，介绍沙漠。")
        t = kinds(ev, "text")
        check("一段回答 = 一个气泡", len(t) == 1 and len(t[0]) > 60, [len(x) for x in t])
        await asyncio.sleep(0.5)
        pv = next((w["preview"] for w in reversed(watch) if w["type"] == "done" and w["sid"] == sid), "")
        check("完成预览是回答的开头，不重复", bool(t) and pv.rstrip("…")[:40] == " ".join(t[0].split())[:40] and pv.count(pv[:12]) == 1, pv)
        async with s.get(f"{U}/api/sessions/{sid}/history", params=q) as r: h = await r.json()
        check("历史和实时一致", [x.strip() for x in kinds(h, "text")] == [x.strip() for x in t], kinds(h, "text"))

        ev = await c.ask(f"用写文件工具（不要用终端）新建 {PROJ}/a.txt，内容是 hello。做完只回复 OK。")
        check("写文件：弹确认，允许后写入", "permission_request" in [e["type"] for e in ev] and (PROJ / "a.txt").exists(), [e["type"] for e in ev])
        c.allow = False
        ev = await c.ask(f"用写文件工具（不要用终端）新建 {PROJ}/b.txt，内容是 hello。被拒绝就停下，不要换别的办法，只回复 NO。")
        check("写文件：拒绝后没有写", "permission_request" in [e["type"] for e in ev] and not (PROJ / "b.txt").exists(), [e["type"] for e in ev])
        c.allow = True

        big = PROJ / "big.txt"
        big.write_text("".join(f"line {i:05d} " + "x" * 48 + "\n" for i in range(5000)))
        ev = await c.ask(f"文件 {big} 里有一行以 line 02500 开头。用改文件的补丁工具（不要用终端）把这一行里的 line 02500 换成 LINE-CHANGED，别的不动。做完只回复 OK。")
        b = big.read_text()
        check("改 300KB 文件里的一行，不断线", "LINE-CHANGED" in b and len(b.splitlines()) == 5000 and not kinds(ev, "error"), (kinds(ev, "error"), kinds(ev, "text")))

        ev = await c.ask("用终端工具运行 sleep 6，然后只回复 A。", "只回复 B。")
        check("忙时发的消息会接着处理", len(kinds(ev, "user_text")) == 2 and len(kinds(ev, "text")) >= 2, kinds(ev, "text"))

        before = all_ids()
        async with s.post(f"{U}/api/sessions/{sid}/fork", params=q, json={}) as r: code, f = r.status, await r.text()
        await asyncio.sleep(2)
        new = all_ids() - before
        fid = json.loads(f)["id"] if code == 200 else None
        # 只看测试目录和 /tmp：同一时间别的地方也可能在用 Hermes
        extra = {r[0] for i in new for r in db("SELECT id FROM sessions WHERE id=? AND cwd IN (?, '/tmp')", i, str(PROJ))} - {fid}
        check("分叉成功，没有多留空会话", code == 200 and fid in new and not extra, (code, f, extra))
        if fid:
            async with s.get(f"{U}/api/sessions/{fid}/history", params=q) as r: h2 = await r.json()
            check("分叉出来的会话带着历史", len(kinds(h2, "user_text")) >= 4, len(h2))

        # 空闲回收 → 重新打开接着聊
        await c.close(); d = await Chat(s).open(); did = d.sid; await d.ask("只回复 D。"); await d.close()
        n = 0
        for _ in range(40):
            await asyncio.sleep(1); n = LOG.read_text().count("回收空闲会话")
            if n >= 2: break
        check("空闲会话都被回收", n >= 2, n)
        c = await Chat(s).open(sid)
        ev = await c.ask("不要用工具。我最早让你介绍的是什么地方？只回答两个字。")
        check("回收后重新打开：记得前文，不把旧记录重发一遍", len(kinds(ev, "text")) == 1 and "沙漠" in kinds(ev, "text")[0], kinds(ev, "text"))
        await c.close()
        await asyncio.sleep(16)
        check("回收过一次之后，回收还在工作", LOG.read_text().count("回收空闲会话") >= 3)

        # 删除：打开着的会话一次成功；不存在的报 404
        c = await Chat(s).open(sid); await c.ask("只回复 E。")
        try:
            async with s.delete(f"{U}/api/sessions/{sid}", params=q) as r: code = r.status
        except aiohttp.ClientError as e: code = repr(e)
        check("删除打开着的会话，一次成功", code == 200 and sid not in all_ids(), code)
        got = {}
        async with s.delete(f"{U}/api/sessions/{sid}", params=q) as r: got["删除"] = r.status
        for name, path, body in (("改名", "rename", {"title": "x"}), ("归档", "archive", {}), ("分叉", "fork", {})):
            async with s.post(f"{U}/api/sessions/{sid}/{path}", params=q, json=body) as r: got[name] = r.status
        check("不存在的会话都报 404", set(got.values()) == {404}, got)

        for x in mine():   # 只删建在测试目录下的
            async with s.delete(f"{U}/api/sessions/{x}", params=q) as r: await r.read()
        check("测试会话已清理", not mine(), mine())
        wt.cancel()
    print("test_hermes", "通过" if not bad else f"有 {bad} 项失败")
    sys.exit(1 if bad else 0)

asyncio.run(main())
