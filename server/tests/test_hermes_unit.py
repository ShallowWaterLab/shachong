"""Hermes 入口的规则（用假的 hermes，不联网、几秒跑完）：python server/tests/test_hermes_unit.py"""
import asyncio, logging, os, sys, tempfile, time
from pathlib import Path
HERE = Path(__file__).resolve().parent
t = Path(tempfile.mkdtemp(prefix="pc_unit."))
BROKEN = t / "broken"
os.environ.update(PHONE_CLAUDE_SETTINGS=str(t / "s.json"), PHONE_CLAUDE_PROJECTS=str(t / "p.json"), PHONE_CLAUDE_DATA=str(t / "d"),
                  PHONE_CLAUDE_HERMES_BIN=str(HERE / "fake_hermes.py"), PHONE_CLAUDE_HERMES_DB=str(t / "no.db"),
                  FAKE_HERMES_BROKEN=str(BROKEN), PHONE_CLAUDE_IDLE="1")
sys.path.insert(0, str(HERE.parent))
import server as S
logging.disable(logging.CRITICAL)
PROJ = {"name": "H", "path": t, "permission_mode": "default", "model": None, "agent": "hermes", "extra_args": {}}
bad = 0


def check(name, ok, info=""):
    global bad
    bad += not ok
    print(("通过  " if ok else "失败  ") + name + ("" if ok else f"  {info}"))


async def idle(r, n=100):
    for _ in range(n):
        await asyncio.sleep(0.05)
        if not r.busy and r.prompt_queue.empty():
            await asyncio.sleep(0.1)
            if not r.busy: return
    raise SystemExit("失败  一直显示“正在工作”")


async def ask(r, *texts):
    """依次发出去（后面的会排队），等全部做完，返回这期间的事件（类型, 文字）。"""
    n = r.seq
    for x in texts: await r.send_prompt(x)
    await idle(r)
    return [(e["type"], e.get("text", e.get("value"))) for e in r.events if e["seq"] > n]


def texts(evs): return [x for k, x in evs if k == "text"]


async def main():
    hub = S.Hub(); r = await hub.get_async(None, PROJ)
    ev = await ask(r, "碎")
    check("一段回答是一个气泡，空格和换行不丢", texts(ev) == ["第一段 \n还是第一段"], ev)
    check("完成预览不重复", r.preview == "第一段 还是第一段", r.preview)
    ev = await ask(r, "工具")
    check("工具前后的话各一段，顺序对", [k for k, _ in ev if k in ("text", "tool_use", "tool_result")] == ["text", "tool_use", "tool_result", "text"]
          and texts(ev) == ["先看看", "看完了"], ev)
    ev = await ask(r, "大行")
    check("300KB 的单行不断线", [len(x) for x in texts(ev)] == [300_000] and not [1 for k, _ in ev if k == "error"])
    ev = await ask(r, "报错", "后面这条")
    check("请求报错：话显示出来，排队的继续处理", texts(ev) == ["说到一半", "答：后面这条"] and [x for k, x in ev if k == "error"] == ["Hermes 请求失败：坏了"], ev)
    ev = await ask(r, "崩溃", "再来")
    check("进程崩了：只报一次，排队的重启后继续，不回放旧记录", texts(ev) == ["崩之前", "答：再来"] and len([1 for k, _ in ev if k == "error"]) == 1, ev)
    check("重启后还是同一个会话", r.session_id == "fake-1" and r.acp_session_id == "fake-1")
    ev = await ask(r, "过期确认")
    check("一轮结束后没答的确认会清掉", not r.pending and ("permission_done", None) in ev, ev)
    await r.close_client(); BROKEN.touch()
    ev = await ask(r, "一", "二")
    check("启动失败：每条都报错，不会一直“正在工作”", len([1 for k, _ in ev if k == "error"]) == 2 and ev[-1] == ("busy", False), ev)
    BROKEN.unlink()
    check("修好后能接着用", texts(await ask(r, "三")) == ["答：三"])

    # 关闭会话不能把调用的人一起取消；一个会话关不掉也不能让回收停下
    await asyncio.wait_for(r.close_client(), 10)
    check("关闭会话不抛 CancelledError", r.acp is None)
    class Stuck(S.HermesRunner):
        async def close_client(self): raise RuntimeError("关不掉")
    hub.runners = {"stuck": Stuck("stuck", True, PROJ)}
    good = S.HermesRunner("fake-1", True, PROJ); await ask(good, "四"); hub.runners["fake-1"] = good
    for x in hub.runners.values(): x.last_active = time.time() - 100
    reaper = asyncio.create_task(hub.reaper()); await asyncio.sleep(2.5)
    check("有会话关不掉时，别的照样回收，回收任务还活着", "fake-1" not in hub.runners and good.acp is None and not reaper.done(), hub.runners)
    reaper.cancel()

asyncio.run(main())
import shutil; shutil.rmtree(t, ignore_errors=True)
print("test_hermes_unit", "通过" if not bad else f"有 {bad} 项失败")
sys.exit(1 if bad else 0)
