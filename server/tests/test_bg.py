"""复现/验证：后台任务结束后 Claude 自动开的一轮，会不会挤到下一次提问下面。
用法：python test_bg.py <端口> <令牌文件>"""
import asyncio, json, sys, time
import aiohttp

PORT, TOKEN = sys.argv[1], open(sys.argv[2]).read().strip()
log = []
t0 = time.time()

async def main():
    async with aiohttp.ClientSession() as s:
        ws = await s.ws_connect(f"http://127.0.0.1:{PORT}/api/chat?token={TOKEN}")
        await ws.send_json({"type": "open", "project": "T"})
        busy = asyncio.Event(); idle = asyncio.Event(); idle.set()

        async def reader():
            async for m in ws:
                ev = json.loads(m.data)
                t = ev["type"]
                if t == "permission_request":
                    await ws.send_json({"type": "permission", "id": ev["id"], "allow": True})
                    continue
                if t in ("permission_done", "session", "mode"):
                    continue
                if t == "busy":
                    (idle.clear() if ev["value"] else idle.set())
                short = (ev.get("text") or ev.get("name") or str(ev.get("value", "")))[:70].replace("\n", " ")
                log.append((round(time.time() - t0), t, short))
                print(f"{round(time.time()-t0):4d}s {t:12s} {short}", flush=True)
        rt = asyncio.create_task(reader())

        async def ask(text):
            idle.clear()
            await ws.send_json({"type": "prompt", "text": text})
            await asyncio.sleep(1)
            await asyncio.wait_for(idle.wait(), 300)

        await ask("用 Bash 工具、run_in_background=true 运行这条命令：sleep 20 && echo done 。启动后不要等它，直接只回复 OK 两个字母。")
        print("---- 第一轮结束，等 40 秒（后台任务 20 秒后结束）----", flush=True)
        await asyncio.sleep(40)
        n_before = len(log)
        await ask("1+1=? 只回答一个数字。")
        await asyncio.sleep(5)
        rt.cancel()
        # 判定
        auto = [e for e in log[:n_before] if e[1] == "result"]
        i = max(k for k, e in enumerate(log) if e[1] == "user_text" and "1+1" in e[2])
        first_text = next((e[2] for e in log[i + 1:] if e[1] == "text"), None)
        print("====")
        print("问 1+1 之前收到的 result 个数：", len(auto), "（2 = 第一轮 + 后台任务自动那一轮都实时收到了）")
        print("1+1 后面第一段回复：", repr(first_text))
        ok = first_text is not None and first_text.strip().startswith("2")
        print("结论：", "顺序正确" if ok else "错位！")
        sys.exit(0 if ok else 1)

asyncio.run(main())
