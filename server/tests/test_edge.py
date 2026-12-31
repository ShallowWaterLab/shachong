"""边界情况：忙时发消息、中断、忙时发消息再中断、历史记录顺序、总览通道。"""
import asyncio, json, sys, time
import aiohttp
PORT, TOKEN = sys.argv[1], open(sys.argv[2]).read().strip()
U = f"http://127.0.0.1:{PORT}"
t0 = time.time(); log = []; watch = []

async def main():
    async with aiohttp.ClientSession() as s:
        wws = await s.ws_connect(f"{U}/api/watch?token={TOKEN}")
        async def wreader():
            async for m in wws:
                ev = json.loads(m.data)
                if ev["type"] in ("done", "state"):
                    watch.append((ev["type"], ev.get("busy"), ev.get("done"), ev.get("preview", "")[:30]))
        asyncio.create_task(wreader())
        ws = await s.ws_connect(f"{U}/api/chat?token={TOKEN}")
        await ws.send_json({"type": "open", "project": "T"})
        idle = asyncio.Event(); idle.set(); sid = None
        async def reader():
            nonlocal sid
            async for m in ws:
                ev = json.loads(m.data); t = ev["type"]
                if t == "session": sid = ev["session_id"]; continue
                if t == "permission_request":
                    await ws.send_json({"type": "permission", "id": ev["id"], "allow": True}); continue
                if t in ("permission_done", "mode"): continue
                if t == "busy": (idle.clear() if ev["value"] else idle.set())
                short = (ev.get("text") or ev.get("name") or str(ev.get("value", "")))[:60].replace("\n", " ")
                log.append((t, short)); print(f"{round(time.time()-t0):4d}s {t:12s} {short}", flush=True)
        asyncio.create_task(reader())
        async def send(text): await ws.send_json({"type": "prompt", "text": text})
        async def wait_idle(extra=3):
            await asyncio.sleep(1); await asyncio.wait_for(idle.wait(), 300); await asyncio.sleep(extra)

        print("== A 忙时发消息"); idle.clear()
        await send("用 Bash 工具前台运行 sleep 8，结束后只回复 A。"); await asyncio.sleep(3)
        await send("只回复 B。"); await wait_idle(5)
        print("== B 中断"); idle.clear()
        await send("用 Bash 工具前台运行 sleep 40，结束后只回复 X。"); await asyncio.sleep(6)
        await ws.send_json({"type": "interrupt"}); await wait_idle()
        await send("只回复 Y。"); idle.clear(); await wait_idle()
        print("== C 忙时发消息再中断"); idle.clear()
        await send("用 Bash 工具前台运行 sleep 40，结束后只回复 P。"); await asyncio.sleep(5)
        await send("只回复 Q。"); await asyncio.sleep(2)
        await ws.send_json({"type": "interrupt"})
        try: await wait_idle(15)
        except asyncio.TimeoutError: print("!!! 中断后一直忙")
        print("busy 最终：", not idle.is_set())
        await send("只回复 Z。"); idle.clear(); await wait_idle()

        print("== D 历史记录")
        async with s.get(f"{U}/api/sessions/{sid}/history?project=T&token={TOKEN}") as r:
            hist = await r.json()
        h = [(e["type"], (e.get("text") or "")[:60].replace("\n", " ")) for e in (hist.get("events") if isinstance(hist, dict) else hist) if e["type"] in ("user_text", "text", "error")]
        live = [e for e in log if e[0] in ("user_text", "text", "error")]
        for x in h: print("   历史", x)
        for x in live: print("   实时", x)
        print("实时和历史的 用户/回复 顺序一致：", [x[1][:20] for x in live] == [x[1][:20] for x in h])
        print("== F 总览通道")
        for w in watch: print("   ", w)

asyncio.run(main())
