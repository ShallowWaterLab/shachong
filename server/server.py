"""随身沙虫 服务端：让手机经 SSH 和这台机器上的 AI（Claude / Hermes）对话。

只监听 127.0.0.1，手机经 SSH 端口转发访问（直连本机，或经中转服务器的反向隧道）。
每个会话一个 Runner（持有 ClaudeSDKClient），WebSocket 断开后 Runner 仍在，
重连时补发事件；工具权限通过 can_use_tool 推到手机确认，权限档位可在手机上切换。
settings.json 决定是否允许“全部自动允许”和终端（/api/term 交互式终端、对话里的 ! 命令），
手机只能查看（/api/server），不能修改。
"""

from __future__ import annotations

import asyncio
import fcntl
import getpass
import hmac
import json
import logging
import os
import pty
import re
import secrets
import signal
import socket
import sqlite3
import struct
import subprocess
import termios
import time
import uuid
from pathlib import Path
from typing import Any

from aiohttp import WSMsgType, web
from claude_agent_sdk import (
    AssistantMessage,
    ClaudeAgentOptions,
    ClaudeSDKClient,
    PermissionResultAllow,
    PermissionResultDeny,
    ResultMessage,
    SystemMessage,
    TaskNotificationMessage,
    TaskStartedMessage,
    TaskUpdatedMessage,
    TERMINAL_TASK_STATUSES,
    TextBlock,
    ToolPermissionContext,
    ToolResultBlock,
    ToolUseBlock,
    UserMessage,
    delete_session,
    fork_session,
    get_session_messages,
    list_sessions,
    rename_session,
    tag_session,
)

HOST = os.environ.get("PHONE_CLAUDE_HOST", "127.0.0.1")
PORT = int(os.environ.get("PHONE_CLAUDE_PORT", "8846"))
DEFAULT_CWD = os.environ.get("PHONE_CLAUDE_CWD", str(Path.home()))
PROJECTS_FILE = Path(os.environ.get("PHONE_CLAUDE_PROJECTS", str(Path(__file__).parent / "projects.json")))
SETTINGS_FILE = Path(os.environ.get("PHONE_CLAUDE_SETTINGS", str(Path(__file__).parent / "settings.json")))
RELEASE_DIR = Path(os.environ.get("PHONE_CLAUDE_RELEASE", str(Path(__file__).parent.parent / "dist"))).resolve()
DATA_DIR = Path(os.environ.get("PHONE_CLAUDE_DATA", str(Path(__file__).parent / "data"))).resolve()
DOWNLOAD_ROOT = Path.home().resolve()
IDLE_SECONDS = int(os.environ.get("PHONE_CLAUDE_IDLE", "1800"))
MAX_EVENTS = 2000
MAX_UPLOAD = 200 * 1024 * 1024
SHELL_TIMEOUT = 120          # 对话里 ! 命令最长运行秒数
TERM_BUFFER = 256 * 1024     # 每个终端保留的最近输出，重新连上时补发
MAX_TERMS = 8

# Hermes 后端：Hermes ACP（hermes acp）+ 本地会话库 ~/.hermes/state.db。
HERMES_HOME = Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes"))).resolve()
HERMES_DB = Path(os.environ.get("PHONE_CLAUDE_HERMES_DB", str(HERMES_HOME / "state.db"))).resolve()
_env_hermes_bin = os.environ.get("PHONE_CLAUDE_HERMES_BIN")
if _env_hermes_bin:
    HERMES_BIN = _env_hermes_bin
else:
    _cand = Path.home() / ".local/bin/hermes"
    HERMES_BIN = str(_cand) if _cand.exists() else "hermes"

log = logging.getLogger("phone_claude")
ARCHIVED_TAG = "archived"    # 归档 = 给会话打这个标签，列表默认不显示，可以恢复


# ---------- 服务器设置 ----------
#
# settings.json 是这台电脑的主人定的规矩，手机只能看、不能改。文件不存在时全部取下面
# 的默认值：默认值对陌生用户也要安全，所以“全部自动允许”和终端默认都关着。

MODES = ("default", "acceptEdits", "auto", "bypassPermissions")
DEFAULT_SETTINGS: dict[str, Any] = {
    "allow_bypass": False,          # 允许“全部自动允许”（跳过所有权限确认）
    "allow_auto": False,            # 允许“自动模式”（Claude 自带的安全检查把关，多数操作不再问）
    "terminal": False,              # 允许手机用终端页和对话里的 ! 命令
    "permission_mode": "default",   # 项目没写档位时用这个
    "model": None,                  # 启动 Claude 用的模型，None 表示跟随 Claude 自己的设置
    "extra_args": {},               # 其他启动参数，原样传给 claude 命令行：{"参数名": "值"或null}
    "shell": None,                  # 终端用的 shell，None 表示用 $SHELL
    "terminal_keep_minutes": 30,    # 离开终端页后，终端在后台保留多久
    "max_message_mb": 64,           # Claude 单条消息的上限（MB）。SDK 默认只有 1MB，读一张大图就会超，整个会话报错断开
}


def load_settings() -> dict[str, Any]:
    """每次用到都重新读，改了文件不用重启服务。"""
    out = dict(DEFAULT_SETTINGS)
    try:
        if SETTINGS_FILE.exists():
            data = json.loads(SETTINGS_FILE.read_text())
            if isinstance(data, dict):
                out.update({k: v for k, v in data.items() if k in DEFAULT_SETTINGS})
    except (OSError, ValueError):
        log.exception("settings.json 读不了，用默认设置")
    out["allow_bypass"] = out["allow_bypass"] is True
    out["allow_auto"] = out["allow_auto"] is True
    out["terminal"] = out["terminal"] is True
    if not isinstance(out["extra_args"], dict):
        out["extra_args"] = {}
    if out["permission_mode"] not in MODES:
        out["permission_mode"] = "default"
    return out


def allowed_modes(settings: dict) -> list[str]:
    need = {"bypassPermissions": "allow_bypass", "auto": "allow_auto"}
    return [m for m in MODES if m not in need or settings[need[m]]]


def clamp_mode(mode: Any, settings: dict) -> str:
    return mode if mode in allowed_modes(settings) else "default"


# ---------- 项目白名单 ----------

def load_project_cfgs() -> dict[str, dict]:
    """读 projects.json：[{"name": "Work", "path": "~/projects/work",
    "permission_mode": "acceptEdits", "model": ..., "extra_args": {...}}, ...]，后三项可省。
    每次请求都重新读，改了文件不用重启服务。手机只能在这张名单里选。"""
    items = []
    try:
        if PROJECTS_FILE.exists():
            items = json.loads(PROJECTS_FILE.read_text())
    except (OSError, ValueError):
        log.exception("projects.json 读不了，退回默认项目")
    out: dict[str, dict] = {}
    for it in items or []:
        try:
            name = str(it["name"]).strip()
            path = Path(str(it["path"])).expanduser().resolve()
        except (KeyError, TypeError):
            continue
        if name and path.is_dir() and name not in out:
            extra = it.get("extra_args")
            out[name] = {"name": name, "path": path,
                         "permission_mode": it.get("permission_mode"),
                         "model": it.get("model"),
                         "agent": str(it.get("agent") or "claude"),
                         "extra_args": extra if isinstance(extra, dict) else {}}
    if not out:
        out["Home"] = {"name": "Home", "path": Path(DEFAULT_CWD).expanduser().resolve(),
                      "permission_mode": None, "model": None, "agent": "claude", "extra_args": {}}
    return out


# 智能体在手机界面上显示的名字。App 只照着显示，以后加别的智能体不用改 App。
AGENT_NAMES = {"claude": "Claude", "hermes": "Hermes"}


def agent_name(proj: dict) -> str:
    a = proj.get("agent") or "claude"
    return AGENT_NAMES.get(a, a)


def load_projects() -> dict[str, Path]:
    return {n: c["path"] for n, c in load_project_cfgs().items()}


def project_cfg(name: str | None) -> dict:
    projects = load_project_cfgs()
    if not name:
        return next(iter(projects.values()))
    if name not in projects:
        raise web.HTTPBadRequest(text=f"未知项目：{name}")
    return projects[name]


def project_dir(name: str | None) -> Path:
    return project_cfg(name)["path"]


def launch_cfg(proj: dict, settings: dict) -> dict:
    """某个项目实际生效的启动设置：项目里写了的覆盖全局的。"""
    extra = {**settings["extra_args"], **proj["extra_args"]}
    if settings["allow_bypass"]:
        # 允许会话中途切到“全部自动允许”；不加这个参数，Claude 会拒绝中途切换
        extra.setdefault("allow-dangerously-skip-permissions", None)
    return {"permission_mode": clamp_mode(proj["permission_mode"] or settings["permission_mode"], settings),
            "model": proj["model"] or settings["model"],
            "extra_args": {str(k): (None if v is None else str(v)) for k, v in extra.items()}}


# ---------- 令牌 ----------

def load_token() -> str:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    path = DATA_DIR / "token"
    if not path.exists():
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w") as f:
            f.write(secrets.token_urlsafe(24))
        log.info("已生成新令牌：%s（用 pair.sh 查看）", path)
    return path.read_text().strip()


# ---------- 消息转换 ----------

def _clip(s: str, n: int = 4000) -> str:
    return s if len(s) <= n else s[:n] + f"\n…（截断，共 {len(s)} 字）"


def _one_line(s: str, n: int) -> str:
    s = re.sub(r"\s+", " ", s).strip()
    return s if len(s) <= n else s[:n] + "…"


def _plain_preview(s: str, n: int = 160) -> str:
    """通知里显示的回复开头：去掉 Markdown 记号，代码块写成 [代码]。"""
    s = re.sub(r"```[\s\S]*?```", " [代码] ", s)
    s = re.sub(r"(?m)^\s*(#+|>|[-*]\s)\s*", "", s)   # 标题、引用、列表符号
    s = re.sub(r"\*\*|__|`", "", s)                     # 加粗、行内代码
    return _one_line(s, n)


def _ask_detail(inp: str) -> str:
    """需要确认时，从工具参数里挑最能说明要干什么的那一项。"""
    try:
        o = json.loads(inp)
    except ValueError:
        return _one_line(inp, 140)
    if isinstance(o, dict):
        for k in ("command", "file_path", "path", "url", "pattern", "description"):
            v = o.get(k)
            if isinstance(v, str) and v.strip():
                return _one_line(v, 140)
    return _one_line(inp, 140)


def _clip_tail(s: str, n: int = 8000) -> str:
    """命令输出一般结尾最要紧，太长就留尾巴。"""
    return s if len(s) <= n else f"…（前面省略，共 {len(s)} 字）\n" + s[-n:]


def _killpg(pid: int, sig: int = signal.SIGKILL) -> None:
    try:
        os.killpg(pid, sig)
    except (ProcessLookupError, PermissionError):
        pass


def _result_text(content: Any) -> str:
    if content is None:
        return ""
    if isinstance(content, str):
        return content
    parts = []
    for c in content:
        if isinstance(c, dict):
            if c.get("type") == "text":
                parts.append(c.get("text", ""))
            else:
                parts.append(f"[{c.get('type')}]")
    return "\n".join(parts)


def blocks_to_events(role: str, content: Any) -> list[dict]:
    """把 SDK 对象或原始 dict 的内容块转成发给手机的事件。"""
    out: list[dict] = []
    if isinstance(content, str):
        if content.strip():
            out.append({"type": "user_text" if role == "user" else "text", "text": content})
        return out
    for b in content or []:
        if isinstance(b, TextBlock) or (isinstance(b, dict) and b.get("type") == "text"):
            text = b.text if isinstance(b, TextBlock) else b.get("text", "")
            if text.strip():
                out.append({"type": "user_text" if role == "user" else "text", "text": text})
        elif isinstance(b, ToolUseBlock) or (isinstance(b, dict) and b.get("type") == "tool_use"):
            if isinstance(b, ToolUseBlock):
                tid, name, inp = b.id, b.name, b.input
            else:
                tid, name, inp = b.get("id"), b.get("name"), b.get("input")
            out.append({"type": "tool_use", "id": tid, "name": name,
                        "input": _clip(json.dumps(inp, ensure_ascii=False, indent=1), 2000)})
        elif isinstance(b, ToolResultBlock) or (isinstance(b, dict) and b.get("type") == "tool_result"):
            if isinstance(b, ToolResultBlock):
                tid, c, err = b.tool_use_id, b.content, b.is_error
            else:
                tid, c, err = b.get("tool_use_id"), b.get("content"), b.get("is_error")
            out.append({"type": "tool_result", "id": tid, "is_error": bool(err),
                        "text": _clip(_result_text(c), 3000)})
    return out


# ---------- Runner ----------

class Runner:
    def __init__(self, session_id: str, resume: bool, proj: dict):
        self.session_id = session_id
        self.cwd: Path = proj["path"]
        self.proj = proj
        self.resume = resume
        self.mode = launch_cfg(proj, load_settings())["permission_mode"]
        self.events: list[dict] = []
        self.seq = 0
        self.subscribers: set[web.WebSocketResponse] = set()
        self.pending: dict[str, tuple[asyncio.Future, dict]] = {}
        self.client: ClaudeSDKClient | None = None
        self.busy = False
        self.last_active = time.time()
        self.lock = asyncio.Lock()
        # 常驻读取：一直读 Claude 的消息流，不管这一轮是手机发起的，还是 Claude 自己开的
        # （后台任务结束时 Claude Code 会自动开一轮）。以前“发一条读一轮”，自动开的那一轮
        # 留在缓冲区里，下次提问时被当成回答读出来，回复就错位了。
        self.pump: asyncio.Task | None = None
        self.in_turn = False            # Claude 正在跑一轮
        # 发给 Claude、还没有哪一轮的结果认领的提问：uuid → [文字, 是否已经显示]。
        # Claude 忙着时发来的先不显示：CLI 会在下一个工具结果之后把它插进当前这一轮，
        # 或者等这一轮结束再单独开一轮，到那时再显示，位置才对（和会话原始记录一致）。
        self.outstanding: dict[str, list] = {}
        self.wait_next: asyncio.Task | None = None   # 结果出来后还有提问排着：等下一轮开始的看门狗
        self.interrupting = False       # 按了中断，这一轮还没结束
        self.bg_tasks: set[str] = set()  # 正在跑的后台任务（run_in_background 的命令等）
        # 给总览通道（/api/watch）用：手机靠它知道每个会话在不在干活、做完没有
        self.hub: "Hub | None" = None
        self.hint = ""                 # 这个会话里第一条用户消息，手机拿不到标题时用
        self.turn_text: list[str] = []  # 本轮 Claude 的文字回复
        self.turn_error = ""
        self.done = 0                  # 做完了几轮
        self.preview = ""              # 最近一轮回复的开头

    # 事件广播（带序号，供重连补发）
    async def emit(self, ev: dict) -> None:
        self.seq += 1
        ev = {**ev, "seq": self.seq}
        self.events.append(ev)
        if len(self.events) > MAX_EVENTS:
            del self.events[: len(self.events) - MAX_EVENTS]
        dead = []
        for ws in self.subscribers:
            try:
                await ws.send_json(ev)
            except Exception:
                dead.append(ws)
        for ws in dead:
            self.subscribers.discard(ws)
        await self._watch(ev)

    def brief(self) -> dict:
        return {"sid": self.session_id, "project": self.proj["name"], "agent_name": agent_name(self.proj),
                "busy": self.busy,
                "pending": len(self.pending), "done": self.done, "preview": self.preview, "hint": self.hint}

    async def _watch(self, ev: dict) -> None:
        t = ev["type"]
        if t == "user_text":
            self.turn_text, self.turn_error = [], ""
            if not self.hint:
                self.hint = _one_line(ev.get("text", ""), 60)
        elif t == "text":
            self.turn_text.append(ev.get("text", ""))
        elif t == "error" and ev.get("text") != "已中断":   # 自己按的中断不算出错，不必通知
            self.turn_error = ev.get("text", "")
        if not self.hub or not self.hub.watchers:
            if t == "busy" and not ev["value"]:
                self._finish_turn()
            return
        if t == "busy":
            if not ev["value"]:
                self._finish_turn()
                await self.hub.broadcast({"type": "done", **self.brief()})
            else:
                await self.hub.broadcast({"type": "state", **self.brief()})
        elif t == "permission_request":
            await self.hub.broadcast({"type": "ask", **self.brief(), "id": ev["id"], "tool": ev["tool"],
                                      "detail": _ask_detail(ev.get("input", ""))})
        elif t == "permission_done":
            await self.hub.broadcast({"type": "state", **self.brief()})

    def _finish_turn(self) -> None:
        self.done += 1
        text = _plain_preview("\n".join(self.turn_text))
        self.preview = text or (("出错了：" + _one_line(self.turn_error, 120)) if self.turn_error else "")

    async def can_use_tool(self, tool: str, inp: dict, ctx: ToolPermissionContext):
        rid = uuid.uuid4().hex[:12]
        fut: asyncio.Future = asyncio.get_running_loop().create_future()
        req = {"type": "permission_request", "id": rid, "tool": tool,
               "input": _clip(json.dumps(inp, ensure_ascii=False, indent=1), 3000),
               "reason": ctx.decision_reason or ""}
        self.pending[rid] = (fut, req)
        await self.emit(req)
        try:
            allow = await fut
        finally:
            self.pending.pop(rid, None)
            await self.emit({"type": "permission_done", "id": rid})
        if allow:
            return PermissionResultAllow(updated_input=inp)
        return PermissionResultDeny(message="用户在手机上拒绝了这个操作。")

    def answer(self, rid: str, allow: bool) -> None:
        item = self.pending.get(rid)
        if item and not item[0].done():
            item[0].set_result(allow)

    async def ensure_client(self) -> ClaudeSDKClient:
        if self.client is None:
            settings = load_settings()
            cfg = launch_cfg(self.proj, settings)
            self.mode = clamp_mode(self.mode, settings)   # 主人中途关了总开关，就不能再用
            opts = ClaudeAgentOptions(
                cwd=str(self.cwd),
                can_use_tool=self.can_use_tool,
                permission_mode=self.mode,
                model=cfg["model"],
                extra_args=cfg["extra_args"],
                setting_sources=["user", "project", "local"],
                client_app="phone-claude",
                max_buffer_size=max(1, int(settings.get("max_message_mb") or 64)) * 1024 * 1024,
            )
            if self.resume:
                opts.resume = self.session_id
            else:
                opts.session_id = self.session_id
            client = ClaudeSDKClient(options=opts)
            await client.connect()
            self.client = client
            self.resume = True
            self.in_turn = False
            self.pump = asyncio.create_task(self._pump(client))
        return self.client

    async def send_prompt(self, text: str) -> None:
        """只管发，不读回复（回复由 _pump 读）。Claude 正忙时也直接发，CLI 会自己安排。"""
        self.last_active = time.time()
        uid = str(uuid.uuid4())
        if self.busy:
            self.outstanding[uid] = [text, False]
            await self.emit({"type": "note", "text": "已收到，Claude 手上这一步做完就处理"})
        else:
            self.outstanding[uid] = [text, True]
            self.busy = True
            await self.emit({"type": "user_text", "text": text})
            await self.emit({"type": "busy", "value": True})

        async def one():   # 带上 uuid 发，结果里的 user_message_uuids 才能说明它被哪一轮处理了
            yield {"type": "user", "message": {"role": "user", "content": text},
                   "parent_tool_use_id": None, "uuid": uid}
        try:
            async with self.lock:
                client = await self.ensure_client()
                await client.query(one())
        except Exception as e:  # noqa: BLE001
            log.exception("会话 %s 发送失败", self.session_id)
            await self.emit({"type": "error", "text": f"{type(e).__name__}: {e}"})
            await self.close_client()
            await self._set_idle()

    async def _set_idle(self) -> None:
        if self.busy:
            self.busy = False
            self.last_active = time.time()
            await self.emit({"type": "busy", "value": False})

    async def _show_waiting(self) -> None:
        """把 Claude 忙时收到、还没显示的提问显示出来。"""
        for item in self.outstanding.values():
            if not item[1]:
                item[1] = True
                await self.emit({"type": "user_text", "text": item[0]})

    async def _turn_starts(self) -> None:
        self.in_turn = True
        if self.wait_next:
            self.wait_next.cancel()
            self.wait_next = None
        if self.outstanding:
            await self._show_waiting()
        else:
            await self.emit({"type": "note", "text": "Claude 自动继续（比如后台任务有了结果）"})
        if not self.busy:
            self.busy = True
            await self.emit({"type": "busy", "value": True})

    async def _turn_ends(self, msg: ResultMessage) -> None:
        self.in_turn = False
        self.interrupting = False
        if (msg.terminal_reason or "").startswith("aborted"):
            await self.emit({"type": "error", "text": "已中断"})   # 重进会话时历史里也是这样显示
        await self.emit({"type": "result", "is_error": msg.is_error,
                         "cost": msg.total_cost_usd, "turns": msg.num_turns})
        taken = msg.user_message_uuids
        if taken is None and msg.user_message_uuid:
            taken = [msg.user_message_uuid]
        if taken is None:      # 老版本 CLI 不报：已经显示的算处理过了
            taken = [u for u, it in self.outstanding.items() if it[1]]
        for u in taken:
            self.outstanding.pop(u, None)
        self.busy = False
        self.last_active = time.time()
        await self.emit({"type": "busy", "value": False})   # 总览通道靠它算“做完一轮”
        if self.outstanding:   # 还有提问排着，CLI 马上会为它开下一轮
            self.busy = True
            await self.emit({"type": "busy", "value": True})
            self.wait_next = asyncio.create_task(self._watchdog())

    async def _watchdog(self) -> None:
        """排着的提问迟迟没有开始（不该发生），别让手机一直显示“正在工作”。"""
        try:
            await asyncio.sleep(30)
        except asyncio.CancelledError:
            return
        self.wait_next = None
        if not self.in_turn and self.outstanding:
            log.warning("会话 %s 有提问没被处理：%d 条", self.session_id, len(self.outstanding))
            await self._show_waiting()
            self.outstanding.clear()
            await self.emit({"type": "error", "text": "上面的消息 Claude 好像没有处理，请再发一次。"})
            await self._set_idle()

    async def _pump(self, client: ClaudeSDKClient) -> None:
        """常驻读取，直到客户端关闭。"""
        try:
            async for msg in client.receive_messages():
                self.last_active = time.time()
                if isinstance(msg, TaskStartedMessage):
                    self.bg_tasks.add(msg.task_id)
                elif isinstance(msg, TaskNotificationMessage):
                    self.bg_tasks.discard(msg.task_id)
                elif isinstance(msg, TaskUpdatedMessage):
                    if (msg.status or (msg.patch or {}).get("status")) in TERMINAL_TASK_STATUSES:
                        self.bg_tasks.discard(msg.task_id)
                elif isinstance(msg, SystemMessage):
                    if msg.subtype == "init" and not self.in_turn:   # 每一轮开头都有一条 init
                        await self._turn_starts()
                elif isinstance(msg, AssistantMessage):
                    if not self.in_turn:
                        await self._turn_starts()
                    for ev in blocks_to_events("assistant", msg.content):
                        await self.emit(ev)
                elif isinstance(msg, UserMessage):
                    evs = [ev for ev in blocks_to_events("user", msg.content) if ev["type"] == "tool_result"]
                    if evs and not self.in_turn:
                        await self._turn_starts()
                    for ev in evs:
                        await self.emit(ev)
                    # CLI 在主线的工具结果之后，把 Claude 忙时收到的提问插进这一轮
                    # （中断时不会：被中断的这一轮不再接收，排着的提问另开一轮）
                    if evs and msg.parent_tool_use_id is None and not self.interrupting:
                        await self._show_waiting()
                elif isinstance(msg, ResultMessage):
                    if not self.in_turn:
                        await self._turn_starts()
                    await self._turn_ends(msg)
            raise RuntimeError("Claude 进程意外退出")
        except asyncio.CancelledError:
            raise
        except Exception as e:  # noqa: BLE001
            log.exception("会话 %s 读取出错", self.session_id)
            await self.emit({"type": "error", "text": f"{type(e).__name__}: {e}"})
            if self.client is client:
                self.pump = None                   # 别在 close_client 里取消自己
                await self.close_client()
            await self._set_idle()

    async def set_mode(self, mode: str) -> None:
        """手机上切换权限档位；会话正在跑也立即生效。"""
        settings = load_settings()
        if mode not in allowed_modes(settings):
            await self.emit({"type": "error", "text": "这台电脑没有允许这个权限档位（见服务器设置）。"})
            await self.emit({"type": "mode", "mode": self.mode})
            return
        if self.client is not None:
            try:
                res = await self.client.set_permission_mode(mode)  # type: ignore[arg-type]
                if isinstance(res, dict) and res.get("mode") in MODES:
                    mode = res["mode"]
            except Exception as e:  # noqa: BLE001
                log.exception("切换权限档位失败")
                await self.emit({"type": "error", "text": f"切换失败：{e}"})
                await self.emit({"type": "mode", "mode": self.mode})
                return
        self.mode = mode
        await self.emit({"type": "mode", "mode": mode})
        if mode == "bypassPermissions":   # 切到全部自动允许时，等着的请求也一并放行
            for fut, _ in list(self.pending.values()):
                if not fut.done():
                    fut.set_result(True)

    async def run_shell(self, cmd: str) -> None:
        """对话里的 ! 命令：在项目目录直接执行一次，结果显示在对话里，不经过 Claude。"""
        settings = load_settings()
        if not settings["terminal"]:
            await self.emit({"type": "error", "text": "这台电脑没有开放终端（见服务器设置）。"})
            return
        await self.emit({"type": "shell_cmd", "text": cmd})
        shell = settings["shell"] or os.environ.get("SHELL") or "/bin/bash"
        code: int | None = None
        try:
            proc = await asyncio.create_subprocess_exec(
                shell, "-lc", cmd, cwd=str(self.cwd), stdin=asyncio.subprocess.DEVNULL,
                stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.STDOUT,
                env={**os.environ, "TERM": "dumb", "PAGER": "cat", "GIT_PAGER": "cat"},
                start_new_session=True)
            try:
                out, _ = await asyncio.wait_for(proc.communicate(), SHELL_TIMEOUT)
                code = proc.returncode
                text = out.decode(errors="replace")
            except asyncio.TimeoutError:
                _killpg(proc.pid)
                await proc.wait()
                text = f"（超过 {SHELL_TIMEOUT} 秒，已停止。要长时间运行的命令请用终端页。）"
        except OSError as e:
            text = f"{type(e).__name__}: {e}"
        await self.emit({"type": "shell_out", "text": _clip_tail(text.rstrip()), "code": code,
                         "is_error": code != 0})

    async def interrupt(self) -> None:
        for fut, _ in list(self.pending.values()):
            if not fut.done():
                fut.set_result(False)
        if self.client and self.busy:
            self.interrupting = True
            try:
                await self.client.interrupt()
            except Exception:  # noqa: BLE001
                log.exception("中断失败")

    async def close_client(self) -> None:
        for fut, _ in list(self.pending.values()):
            if not fut.done():
                fut.set_result(False)
        pump, self.pump = self.pump, None
        if pump and pump is not asyncio.current_task():
            pump.cancel()
        self.outstanding.clear()
        self.interrupting = False
        if self.wait_next:
            self.wait_next.cancel()
            self.wait_next = None
        self.in_turn = False
        if self.bg_tasks:
            log.info("会话 %s 关闭时还有后台任务在跑，会被一起结束：%s", self.session_id, sorted(self.bg_tasks))
            self.bg_tasks.clear()
        if self.client:
            try:
                await self.client.disconnect()
            except Exception:  # noqa: BLE001
                pass
            self.client = None


# ---------- Hermes ACP 后端 ----------
# Hermes 通过 stdio ACP（hermes acp）跑会话；会话库是 ~/.hermes/state.db。
# 手机看到的事件和 Claude 版统一成同一套：user_text / text / tool_use / tool_result /
# permission_request / busy / result。权限由 Hermes 的 session/request_permission 推过来。

def _hermes_connect(readonly: bool = True) -> sqlite3.Connection:
    uri = f"file:{HERMES_DB}?mode={'ro' if readonly else 'rw'}"
    con = sqlite3.connect(uri, uri=True, timeout=5)
    con.row_factory = sqlite3.Row
    return con


def _acp_text(content: Any) -> str:
    """ACP 内容块（text / content 嵌套 / 字符串）提成纯文本。"""
    if content is None:
        return ""
    if isinstance(content, str):
        return content
    if isinstance(content, dict):
        if content.get("type") == "text":
            return content.get("text") or ""
        inner = content.get("content")
        if inner is not None:
            return _acp_text(inner)
        return content.get("text") or ""
    if isinstance(content, list):
        out = []
        for b in content:
            if isinstance(b, str):
                out.append(b)
            elif isinstance(b, dict):
                if b.get("type") == "text":
                    out.append(b.get("text") or "")
                elif "content" in b:
                    out.append(_acp_text(b["content"]))
                else:
                    out.append(b.get("text") or "")
        return "\n".join(x for x in out if x)
    return str(content)


def _json_list(value: Any) -> list[dict]:
    if not value:
        return []
    if isinstance(value, list):
        return [x for x in value if isinstance(x, dict)]
    if isinstance(value, dict):
        return [value]
    try:
        data = json.loads(value)
    except (ValueError, TypeError):
        return []
    if isinstance(data, dict):
        return [data]
    if isinstance(data, list):
        return [x for x in data if isinstance(x, dict)]
    return []


def hermes_list_sessions(cwd: str, archived: bool) -> list[dict]:
    """从 Hermes 的 state.db 列项目目录下的会话；archived 取/还原。"""
    flag = 1 if archived else 0
    con = _hermes_connect()
    try:
        rows = con.execute(
            "SELECT id,title,started_at,COALESCE(last_activity_at,started_at) AS modified "
            "FROM sessions WHERE cwd=? AND hidden=0 AND archived=? "
            "ORDER BY modified DESC LIMIT 100",
            (cwd, flag),
        ).fetchall()
        ids = [r["id"] for r in rows]
        firsts: dict[str, str] = {}
        if ids:
            marks = ",".join("?" * len(ids))
            q = f"""
                SELECT m.session_id, m.content FROM messages m JOIN (
                    SELECT session_id, MIN(id) AS id FROM messages
                    WHERE role='user' AND session_id IN ({marks}) GROUP BY session_id
                ) f ON f.session_id=m.session_id AND f.id=m.id
                ORDER BY m.id
            """
            for r in con.execute(q, ids):
                firsts[r["session_id"]] = r["content"] or ""
        out = []
        for r in rows:
            out.append({
                "id": r["id"],
                "title": r["title"] or r["id"][:8],
                "first_prompt": (firsts.get(r["id"]) or "")[:200],
                "modified": int((r["modified"] or 0) * 1000),
                "busy": False,
                "tag": "archived" if archived else "",
            })
        return out
    finally:
        con.close()


def hermes_history_events(sid: str) -> list[dict]:
    """把 Hermes messages 表读成手机事件（最后 400 条）。"""
    con = _hermes_connect()
    try:
        rows = con.execute(
            "SELECT role,content,tool_calls,tool_call_id,tool_name FROM messages "
            "WHERE session_id=? AND active=1 ORDER BY id",
            (sid,),
        ).fetchall()
    finally:
        con.close()
    events: list[dict] = []
    for r in rows:
        role = r["role"]
        content = r["content"] or ""
        if role == "user":
            if content.strip():
                events.append({"type": "user_text", "text": content})
        elif role == "assistant":
            if content.strip():
                events.append({"type": "text", "text": content})
            for call in _json_list(r["tool_calls"]):
                fn = call.get("function") or {}
                name = fn.get("name") or r["tool_name"] or "tool"
                args = fn.get("arguments")
                if args is None:
                    args = "{}"
                if not isinstance(args, str):
                    args = json.dumps(args, ensure_ascii=False)
                cid = str(call.get("id") or call.get("call_id") or uuid.uuid4().hex)
                events.append({"type": "tool_use", "id": cid, "name": name, "input": args})
        elif role == "tool":
            events.append({"type": "tool_result", "id": str(r["tool_call_id"] or ""),
                           "is_error": False, "text": content})
    return events[-400:]


def _hermes_require(sid: str) -> None:
    """会话不在库里就报 404。命令行工具找不到时只有一句话和退出码 1，分不清是不存在还是出错。"""
    con = _hermes_connect()
    try:
        found = con.execute("SELECT 1 FROM sessions WHERE id=?", (sid,)).fetchone()
    finally:
        con.close()
    if not found:
        raise FileNotFoundError(sid)


def _hermes_rename(sid: str, title: str) -> None:
    p = subprocess.run([HERMES_BIN, "sessions", "rename", sid, title],
                       capture_output=True, text=True, timeout=20)
    if p.returncode != 0:
        raise RuntimeError((p.stderr or p.stdout or "rename 失败").strip())


def _hermes_archive(sid: str, archived: bool) -> None:
    con = _hermes_connect(readonly=False)
    try:
        cur = con.execute("UPDATE sessions SET archived=? WHERE id=?",
                          (1 if archived else 0, sid))
        con.commit()
        if cur.rowcount == 0:
            raise FileNotFoundError(sid)
    finally:
        con.close()


def _hermes_delete(sid: str) -> None:
    p = subprocess.run([HERMES_BIN, "sessions", "delete", "--yes", sid],
                       capture_output=True, text=True, timeout=30)
    if p.returncode != 0:
        raise RuntimeError((p.stderr or p.stdout or "delete 失败").strip())


class HermesRunner(Runner):
    """用 Hermes ACP 跑一个会话；对外的接口和 Claude Runner 一致。"""

    def __init__(self, session_id: str, resume: bool, proj: dict):
        super().__init__(session_id, resume, proj)
        self.acp: asyncio.subprocess.Process | None = None
        self.acp_reader: asyncio.Task | None = None
        self.acp_session_id = session_id or ""
        self.pending_requests: dict[str, asyncio.Future] = {}
        self._req_seq = 0
        self.active_prompt_id: str | None = None
        self.prompt_queue: asyncio.Queue[str] = asyncio.Queue()
        self.incoming_permissions: dict[str, Any] = {}  # 手机端 id -> ACP 请求 id（保持原始数字/字符串）
        self.pending_kind: dict[str, str] = {}
        self.tool_ids: set[str] = set()
        self._write_lock = asyncio.Lock()
        self._acp_lock = asyncio.Lock()
        self._turn = 0                  # 第几轮；同一轮的失败可能从两处发现，靠它只报一次
        self._loading = False           # 正在新建/恢复会话：这时推来的是旧记录的回放，不能当成新回复
        # Hermes 一小段一小段地推文字，攒成整段再发给手机，不然一段话会碎成很多气泡
        self._text_buf: list[str] = []
        self._text_msg: Any = None      # 攒着的文字属于哪条消息（ACP 的 messageId）
        self._text_timer: asyncio.Task | None = None

    @classmethod
    async def create_new(cls, proj: dict) -> "HermesRunner":
        r = cls("", False, proj)
        try:
            await r.ensure_acp()
        except BaseException:
            await r.close_client()
            raise
        return r

    async def _spawn(self) -> None:
        """启动 hermes acp 并握手，还不涉及任何会话。"""
        # asyncio 默认一行最多 64KB，而 Hermes 改文件时会把整个文件放在一行里发来
        limit = max(1, int(load_settings().get("max_message_mb") or 64)) * 1024 * 1024
        self.acp = await asyncio.create_subprocess_exec(
            HERMES_BIN, "acp",
            stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.DEVNULL, limit=limit,
            cwd=str(self.cwd), env={**os.environ})
        self.acp_reader = asyncio.create_task(self._read_acp(self.acp))
        await self._request("initialize", {
            "protocolVersion": 1,
            "clientCapabilities": {},
            "clientInfo": {"name": "phone-claude", "version": "1.0"},
        }, timeout=20)

    async def ensure_acp(self) -> None:
        async with self._acp_lock:
            if self.acp and self.acp.returncode is None:
                return
            self._loading = True
            try:
                await self._spawn()
                if self.resume:
                    # 恢复时的回复里可以没有会话 ID（ACP 规范如此），没有就是原来那个
                    res = await self._request("session/resume", {
                        "sessionId": self.session_id, "cwd": str(self.cwd),
                    }, timeout=30)
                    sid = (res or {}).get("sessionId") or self.session_id
                    if sid != self.session_id:
                        raise RuntimeError(f"Hermes 会话 ID 不一致：{self.session_id} != {sid}")
                else:
                    res = await self._request("session/new", {
                        "cwd": str(self.cwd), "mcpServers": [],
                    }, timeout=30)
                    sid = (res or {}).get("sessionId")
                    if not sid:
                        raise RuntimeError("Hermes ACP 没有返回会话 ID")
                    self.session_id = sid
                    self.resume = True   # 进程以后重启要接着这个会话，不能再新建一个
                self.acp_session_id = sid
            finally:
                self._loading = False

    async def _write(self, obj: dict) -> None:
        data = json.dumps(obj, ensure_ascii=False) + "\n"
        async with self._write_lock:
            if not self.acp or self.acp.stdin is None:
                raise RuntimeError("Hermes ACP 已退出")
            self.acp.stdin.write(data.encode())
            await self.acp.stdin.drain()

    async def _request(self, method: str, params: dict, timeout: float = 30) -> dict:
        self._req_seq += 1
        rid = f"q{self._req_seq}"
        fut = asyncio.get_running_loop().create_future()
        self.pending_requests[rid] = fut
        try:
            await self._write({"jsonrpc": "2.0", "id": rid, "method": method, "params": params})
            return await asyncio.wait_for(fut, timeout)
        except asyncio.TimeoutError as e:
            raise RuntimeError(f"Hermes ACP {method} 超时") from e
        finally:
            self.pending_requests.pop(rid, None)

    async def _read_acp(self, proc: asyncio.subprocess.Process) -> None:
        why = "Hermes ACP 进程已退出"
        try:
            while line := await proc.stdout.readline():
                try:
                    obj = json.loads(line)
                except ValueError:
                    continue
                if isinstance(obj, dict):
                    await self._on_message(obj)
        except asyncio.CancelledError:
            raise
        except Exception as e:  # noqa: BLE001
            log.exception("Hermes ACP 读取失败")
            why = f"Hermes 连接断开：{e}"
        # 连接没了：进程一并收掉，下次发消息会重新启动并恢复会话
        if self.acp is proc:
            self.acp = None
        self.acp_reader = None
        try:
            proc.kill()
        except ProcessLookupError:
            pass
        for fut in list(self.pending_requests.values()):   # 正在等回复的请求由等的人报错
            if not fut.done():
                fut.set_exception(RuntimeError(why))
        if self.active_prompt_id:
            await self._fail_turn(self._turn, why)

    async def _on_message(self, obj: dict) -> None:
        if "method" in obj:
            method = obj["method"]
            if "id" in obj:
                if method == "session/request_permission":
                    await self._on_permission(obj["id"], obj.get("params") or {})
                else:
                    log.warning("Hermes ACP 收到客户端请求 %s", method)
            elif method == "session/update":
                if not self._loading:
                    await self._on_update((obj.get("params") or {}).get("update") or {})
            else:
                log.debug("Hermes ACP 通知 %s", method)
        elif "id" in obj:
            rid = str(obj["id"])
            err = obj.get("error")
            if rid == self.active_prompt_id:
                if err:
                    await self._fail_turn(self._turn, f"Hermes 请求失败：{err.get('message') or 'unknown'}")
                else:
                    await self._prompt_done(obj.get("result"))
                return
            fut = self.pending_requests.pop(rid, None)
            if fut and not fut.done():
                if err:
                    fut.set_exception(RuntimeError(err.get("message") or "ACP 错误"))
                else:
                    fut.set_result(obj.get("result"))

    def _auto_allows(self, kind: str) -> bool:
        if self.mode in ("auto", "bypassPermissions"):
            return True
        if self.mode == "acceptEdits":
            return kind in ("edit", "read", "write")
        return False

    def _allow_option(self, params: dict) -> str:
        for o in params.get("options") or []:
            if o.get("kind") == "allow_once":
                return o.get("optionId") or "allow_once"
        return "allow_once"

    def _deny_option(self, params: dict) -> str:
        for o in params.get("options") or []:
            if o.get("kind") in ("reject_once", "deny"):
                return o.get("optionId") or "deny"
        return "deny"

    async def _allow_permission(self, acp_id: Any, option: str) -> None:
        await self._write({"jsonrpc": "2.0", "id": acp_id, "result": {
            "outcome": {"outcome": "selected", "optionId": option},
        }})

    async def _on_permission(self, acp_id: Any, params: dict) -> None:
        tool_call = params.get("toolCall") or {}
        kind = str(tool_call.get("kind") or "")
        raw = tool_call.get("rawInput") or {}
        name = raw.get("tool") or ("terminal" if kind == "execute"
                                   else "edit" if kind in ("edit", "write") else kind or "tool")
        inp = raw.get("arguments")
        if inp is None:
            inp = raw.get("input")
        if inp is None:
            inp = tool_call.get("content") or ""
        if not isinstance(inp, str):
            inp = json.dumps(inp, ensure_ascii=False, indent=1)
        title = tool_call.get("title") or params.get("title") or name
        if self._auto_allows(kind):
            await self._allow_permission(acp_id, self._allow_option(params))
            return
        app_id = uuid.uuid4().hex[:12]
        req = {"type": "permission_request", "id": app_id, "tool": name,
               "input": _clip(inp, 3000), "reason": title}
        self.pending[app_id] = (asyncio.get_running_loop().create_future(), req)
        self.incoming_permissions[app_id] = acp_id
        self.pending_kind[app_id] = kind
        await self._flush_text()   # 先把请求之前说的话显示出来
        await self.emit(req)

    async def answer(self, rid: str, allow: bool) -> None:
        item = self.pending.get(rid)
        if not item:
            return
        fut, _ = item
        acp_id = self.incoming_permissions.pop(rid, None)
        self.pending.pop(rid, None)
        self.pending_kind.pop(rid, None)
        if acp_id is not None:
            # answer() 里不能 await，改成不阻塞地写：由写锁保护；失败则直接拒绝。
            asyncio.create_task(self._answer_async(acp_id, allow))
        fut.set_result(allow)
        asyncio.create_task(self.emit({"type": "permission_done", "id": rid}))

    async def _answer_async(self, acp_id: Any, allow: bool) -> None:
        try:
            # 这里需要选项；用通用 allow_once/deny 即可，Hermes 支持。
            await self._allow_permission(acp_id, "allow_once" if allow else "deny")
        except Exception:  # noqa: BLE001
            log.exception("回复 Hermes 权限失败")

    async def set_mode(self, mode: str) -> None:
        settings = load_settings()
        if mode not in allowed_modes(settings):
            await self.emit({"type": "error", "text": "这台电脑没有允许这个权限档位（见服务器设置）。"})
            await self.emit({"type": "mode", "mode": self.mode})
            return
        self.mode = mode
        if mode in ("auto", "bypassPermissions"):
            for app_id in list(self.pending):
                await self.answer(app_id, True)
        elif mode == "acceptEdits":
            for app_id, kind in list(self.pending_kind.items()):
                if kind in ("edit", "read", "write"):
                    await self.answer(app_id, True)
        await self.emit({"type": "mode", "mode": mode})

    async def send_prompt(self, text: str) -> None:
        self.last_active = time.time()
        if self.busy:
            await self.prompt_queue.put(text)
            await self.emit({"type": "note", "text": "已收到，Hermes 手上这一步做完就处理"})
            return
        self.busy = True
        self._turn += 1
        turn = self._turn
        await self.emit({"type": "user_text", "text": text})
        await self.emit({"type": "busy", "value": True})
        try:
            await self.ensure_acp()
            await self._start_prompt(text)
        except Exception as e:  # noqa: BLE001
            log.exception("Hermes 启动/发送失败")
            if turn == self._turn and self.busy:   # 读取那边可能已经发现断开并报过了
                await self.close_client()
                await self._fail_turn(turn, f"Hermes 启动失败：{e}")

    async def _start_prompt(self, text: str) -> None:
        self._req_seq += 1
        rid = f"p{self._req_seq}"
        await self._flush_text()   # 两轮之间收到的零星提示，别混进这一轮的回答
        self.active_prompt_id = rid
        self.in_turn = True
        await self._write({
            "jsonrpc": "2.0", "id": rid, "method": "session/prompt",
            "params": {"sessionId": self.acp_session_id,
                       "prompt": [{"type": "text", "text": text}]},
        })

    async def _prompt_done(self, result: dict | None) -> None:
        stop = (result or {}).get("stopReason") or "end_turn"
        ok = stop in ("end_turn", "success")
        await self._flush_text()
        if self.interrupting or stop == "cancelled":
            await self.emit({"type": "error", "text": "已中断"})
        elif not ok:
            await self.emit({"type": "error", "text": f"Hermes 结束：{stop}"})
        await self.emit({"type": "result", "is_error": not ok,
                         "cost": None, "turns": None})
        await self._turn_over()

    async def _fail_turn(self, turn: int, text: str) -> None:
        """这一轮出错结束（请求被拒、启动失败、进程退出）。同一轮只报一次。"""
        if turn != self._turn or not self.busy:
            return
        await self._flush_text()   # 出错前已经说了的话照样显示
        await self.emit({"type": "error", "text": text})
        await self._turn_over()

    async def _turn_over(self) -> None:
        """一轮结束的收尾，不管是正常、中断还是出错：清掉过期的确认，再处理排队的消息。"""
        self.in_turn = False
        self.interrupting = False
        self.active_prompt_id = None
        for app_id in list(self.pending):   # 没人答的确认已经过期，留着会让会话一直“待确认”
            fut, _ = self.pending.pop(app_id)
            self.incoming_permissions.pop(app_id, None)
            self.pending_kind.pop(app_id, None)
            if not fut.done():
                fut.set_result(False)
            await self.emit({"type": "permission_done", "id": app_id})
        await self._set_idle()
        if not self.prompt_queue.empty():
            asyncio.create_task(self.send_prompt(self.prompt_queue.get_nowait()))

    async def _flush_text(self) -> None:
        """把攒着的文字作为一整段发给手机。"""
        timer, self._text_timer = self._text_timer, None
        if timer and timer is not asyncio.current_task():
            timer.cancel()
        text, self._text_buf = "".join(self._text_buf).strip("\n"), []
        if text.strip():
            await self.emit({"type": "text", "text": text})   # turn_text 由 _watch 记，这里不要再记

    async def _flush_later(self) -> None:
        await asyncio.sleep(1)
        await self._flush_text()

    async def _on_update(self, update: dict) -> None:
        su = update.get("sessionUpdate")
        if su == "agent_message_chunk":
            mid = update.get("messageId")
            if self._text_buf and mid != self._text_msg:   # 换了一条消息，上一条到此为止
                await self._flush_text()
            self._text_msg = mid
            self._text_buf.append(_acp_text(update.get("content")))   # 只有空格、换行的小段也要留着
            if not self.in_turn:   # 不在一轮里（比如 Hermes 自己的提示）：没有“结束”可等，停一会儿就发
                if self._text_timer:
                    self._text_timer.cancel()
                self._text_timer = asyncio.create_task(self._flush_later())
        elif su == "tool_call":
            await self._flush_text()
            tid = str(update.get("toolCallId") or uuid.uuid4().hex)
            self.tool_ids.add(tid)
            await self.emit({"type": "tool_use", "id": tid,
                             "name": self._tool_name(update),
                             "input": _clip(self._tool_input(update), 2000)})
        elif su == "tool_call_update":
            tid = str(update.get("toolCallId") or "")
            if tid not in self.tool_ids:
                return  # 权限提示自己的更新，不展示成工具结果
            status = update.get("status")
            if status in ("pending", "in_progress"):
                return  # 还没有结果
            text = _acp_text(update.get("content"))
            is_error = status not in ("completed", "success") if status else False
            await self.emit({"type": "tool_result", "id": tid,
                             "is_error": is_error, "text": _clip(text, 3000)})

    def _tool_name(self, update: dict) -> str:
        raw = update.get("rawInput") or {}
        name = raw.get("tool")
        if name:
            return name
        kind = update.get("kind") or ""
        title = update.get("title") or ""
        if ":" in title:
            return title.split(":", 1)[0]
        return {"execute": "terminal", "edit": "edit", "read": "read"}.get(kind, kind or "tool")

    def _tool_input(self, update: dict) -> str:
        raw = update.get("rawInput") or {}
        inp = raw.get("arguments")
        if inp is None:
            inp = raw.get("input")
        if inp is None:
            inp = update.get("content") or ""
        if isinstance(inp, str):
            return inp
        return json.dumps(inp, ensure_ascii=False, indent=1)

    async def interrupt(self) -> None:
        for app_id in list(self.pending):
            await self.answer(app_id, False)
        if self.acp and self.busy:
            self.interrupting = True
            try:
                await self._write({"jsonrpc": "2.0", "method": "session/cancel",
                                   "params": {"sessionId": self.acp_session_id}})
            except Exception:  # noqa: BLE001
                log.exception("Hermes 中断失败")

    async def close_client(self) -> None:
        for app_id in list(self.pending):
            await self.answer(app_id, False)
        reader, self.acp_reader = self.acp_reader, None
        if reader and reader is not asyncio.current_task():
            reader.cancel()
            # 用 wait 而不是 await reader：后者会抛 CancelledError，except Exception 接不住，
            # 会把调用的人（删除请求、空闲回收）一起弄死
            await asyncio.wait([reader], timeout=5)
        acp, self.acp = self.acp, None
        if acp:
            try:
                acp.stdin.close()
            except Exception:  # noqa: BLE001
                pass
            try:
                await asyncio.wait_for(acp.wait(), timeout=3)
            except asyncio.TimeoutError:
                try:
                    acp.kill()
                    await acp.wait()
                except ProcessLookupError:
                    pass
        if self._text_timer:
            self._text_timer.cancel()
            self._text_timer = None
        self.in_turn = False
        self.active_prompt_id = None
        self.interrupting = False
        self.pending.clear()
        self.incoming_permissions.clear()
        self.pending_kind.clear()
        self.tool_ids.clear()

    @classmethod
    async def fork_remote(cls, cwd: Path, sid: str) -> str:
        """分叉不需要先开会话：只握手就能调用，所以不会留下临时的空会话。"""
        r = cls("", False, {"name": "tmp", "path": cwd, "permission_mode": "default",
                            "model": None, "agent": "hermes", "extra_args": {}})
        r._loading = True   # 分叉时推来的都是旧记录，不用理
        try:
            await r._spawn()
            res = await r._request("session/fork", {"sessionId": sid, "cwd": str(cwd)}, timeout=60)
            new = (res or {}).get("sessionId")
            if not new:
                raise RuntimeError(f"Hermes fork 没有返回会话 ID：{str(res)[:500]}")
            return new
        finally:
            await r.close_client()


class Hub:
    def __init__(self):
        self.runners: dict[str, Runner] = {}
        self.watchers: set[web.WebSocketResponse] = set()

    def snapshot(self) -> dict:
        items = []
        for r in self.runners.values():
            b = r.brief()
            b["asks"] = [{"id": rid, "tool": req["tool"], "detail": _ask_detail(req.get("input", ""))}
                         for rid, (_, req) in r.pending.items()]
            items.append(b)
        return {"type": "snapshot", "items": items}

    async def broadcast(self, msg: dict) -> None:
        dead = []
        for ws in self.watchers:
            try:
                await ws.send_json(msg)
            except Exception:  # noqa: BLE001
                dead.append(ws)
        for ws in dead:
            self.watchers.discard(ws)

    def get(self, session_id: str | None, proj: dict) -> Runner:
        if session_id and session_id in self.runners:
            return self.runners[session_id]
        if session_id:
            r = Runner(session_id, resume=True, proj=proj)
        else:
            r = Runner(str(uuid.uuid4()), resume=False, proj=proj)
        r.hub = self
        self.runners[r.session_id] = r
        return r

    async def get_async(self, session_id: str | None, proj: dict) -> Runner:
        """Hermes 项目需要先启动 ACP 拿到会话 ID，所以用异步版本。"""
        if session_id and session_id in self.runners:
            return self.runners[session_id]
        if proj.get("agent", "claude") == "hermes":
            if session_id:
                r = HermesRunner(session_id, resume=True, proj=proj)
            else:
                r = await HermesRunner.create_new(proj)
        else:
            r = self.get(session_id, proj)
        r.hub = self
        self.runners[r.session_id] = r
        return r

    async def reaper(self) -> None:
        while True:
            await asyncio.sleep(max(1, min(60, IDLE_SECONDS / 2)))
            for sid, r in list(self.runners.items()):
                try:
                    await self._reap(sid, r)
                except Exception:  # noqa: BLE001  一个会话关不掉，不能连累别的会话都不再回收
                    log.exception("回收会话 %s 出错", sid)

    async def _reap(self, sid: str, r: Runner) -> None:
        now = time.time()
        if r.busy or r.pending or r.subscribers or now - r.last_active <= IDLE_SECONDS:
            return
        # 关掉 Claude 会把它的后台任务（后台命令、监听脚本）一起杀掉：有后台任务就先不回收，
        # 除非已经闲了很久（一天），那多半是任务结束的消息没收到
        if r.bg_tasks and now - r.last_active < max(IDLE_SECONDS, 86400):
            if not getattr(r, "_bg_logged", False):
                log.info("会话 %s 空闲但有后台任务在跑，暂不回收：%s", sid, sorted(r.bg_tasks))
                r._bg_logged = True
            return
        await r.close_client()
        self.runners.pop(sid, None)
        log.info("回收空闲会话 %s", sid)


# ---------- 终端 ----------

def _take_ctty() -> None:
    """子进程里：把 pty 设成控制终端，这样 Ctrl-C、作业控制才正常。"""
    fcntl.ioctl(0, termios.TIOCSCTTY, 0)


class Term:
    """一个交互式终端：pty 加一个登录 shell。手机断开后继续在后台跑，重连时补发输出。"""

    def __init__(self, cwd: Path, shell: str, cols: int, rows: int):
        self.id = uuid.uuid4().hex[:12]
        self.cwd = cwd
        self.buf = bytearray()
        self.total = 0                 # 产生过的输出总字节数，用来续传
        self.subscribers: set[web.WebSocketResponse] = set()
        self.detached_at = time.time()
        self.exit_code: int | None = None
        master, slave = pty.openpty()
        self._winsize(slave, cols, rows)
        env = {**os.environ, "TERM": "xterm-256color", "COLORTERM": "truecolor"}
        self.proc = subprocess.Popen(
            [shell, "-l"], cwd=str(cwd), env=env, stdin=slave, stdout=slave, stderr=slave,
            start_new_session=True, preexec_fn=_take_ctty, close_fds=True)
        os.close(slave)
        self.fd = master
        os.set_blocking(master, False)
        asyncio.get_running_loop().add_reader(master, self._on_read)

    @staticmethod
    def _winsize(fd: int, cols: int, rows: int) -> None:
        cols = max(10, min(int(cols), 500))
        rows = max(4, min(int(rows), 300))
        fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))

    @property
    def alive(self) -> bool:
        return self.exit_code is None

    def _on_read(self) -> None:
        try:
            data = os.read(self.fd, 65536)
        except BlockingIOError:
            return
        except OSError:
            data = b""
        if not data:   # shell 退出了
            self._finish()
            return
        self.buf += data
        self.total += len(data)
        if len(self.buf) > TERM_BUFFER:
            del self.buf[: len(self.buf) - TERM_BUFFER]
        for ws in list(self.subscribers):
            asyncio.ensure_future(self._send(ws, data))

    async def _send(self, ws: web.WebSocketResponse, data: bytes) -> None:
        try:
            await ws.send_bytes(data)
        except Exception:  # noqa: BLE001
            self.subscribers.discard(ws)

    def _finish(self) -> None:
        if not self.alive:
            return
        loop = asyncio.get_running_loop()
        loop.remove_reader(self.fd)
        try:
            os.close(self.fd)
        except OSError:
            pass
        try:
            self.exit_code = self.proc.wait(timeout=2)
        except subprocess.TimeoutExpired:
            _killpg(self.proc.pid)
            self.exit_code = self.proc.wait()
        for ws in list(self.subscribers):
            asyncio.ensure_future(ws.send_json({"type": "exit", "code": self.exit_code}))

    def backlog(self, since: int) -> bytes:
        start = self.total - len(self.buf)
        return bytes(self.buf[max(0, since - start):])

    def write(self, s: str) -> None:
        if self.alive:
            try:
                os.write(self.fd, s.encode())
            except OSError:
                pass

    def resize(self, cols: int, rows: int) -> None:
        if self.alive:
            try:
                self._winsize(self.fd, cols, rows)
            except OSError:
                pass

    def kill(self) -> None:
        if self.alive:
            _killpg(self.proc.pid, signal.SIGHUP)
            self._finish()


class TermHub:
    def __init__(self):
        self.terms: dict[str, Term] = {}

    async def reaper(self) -> None:
        while True:
            await asyncio.sleep(60)
            keep = float(load_settings()["terminal_keep_minutes"] or 0) * 60
            now = time.time()
            for tid, t in list(self.terms.items()):
                if not t.alive:
                    self.terms.pop(tid, None)
                elif not t.subscribers and now - t.detached_at > keep:
                    t.kill()
                    self.terms.pop(tid, None)
                    log.info("回收后台终端 %s", tid)


# ---------- HTTP ----------

def check_auth(request: web.Request) -> None:
    token = request.app["token"]
    got = request.headers.get("Authorization", "").removeprefix("Bearer ").strip()
    if not got:
        got = request.query.get("token", "")
    if not hmac.compare_digest(got.encode(), token.encode()):
        raise web.HTTPUnauthorized(text="bad token")


@web.middleware
async def auth_mw(request: web.Request, handler):
    if request.path != "/api/ping":
        check_auth(request)
    return await handler(request)


async def ping(_: web.Request):
    return web.json_response({"ok": True, "app": "phone-claude"})


async def api_projects(_: web.Request):
    return web.json_response([{"name": n, "agent_name": agent_name(c)} for n, c in load_project_cfgs().items()])


_cli_version: str | None = None


async def claude_cli_version() -> str:
    global _cli_version
    if _cli_version is None:
        try:
            proc = await asyncio.create_subprocess_exec(
                "claude", "--version", stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
            out, _ = await asyncio.wait_for(proc.communicate(), 15)
            _cli_version = out.decode().strip() or "未知"
        except (OSError, asyncio.TimeoutError):
            _cli_version = "未知"
    return _cli_version


async def api_server(_: web.Request):
    """服务器设置，只读：手机上的「服务器设置」页显示这些。改要到电脑上改文件。"""
    s = load_settings()
    projects = []
    for p in load_project_cfgs().values():
        cfg = launch_cfg(p, s)
        projects.append({"name": p["name"], "path": str(p["path"]),
                         "permission_mode": cfg["permission_mode"], "model": cfg["model"],
                         "agent": p.get("agent", "claude"), "agent_name": agent_name(p),
                         "extra_args": cfg["extra_args"]})
    import claude_agent_sdk
    return web.json_response({
        "host": socket.gethostname(), "user": getpass.getuser(),
        "settings_file": str(SETTINGS_FILE), "settings_exists": SETTINGS_FILE.exists(),
        "projects_file": str(PROJECTS_FILE),
        "allow_bypass": s["allow_bypass"], "allow_auto": s["allow_auto"], "terminal": s["terminal"],
        "permission_mode": s["permission_mode"], "model": s["model"], "extra_args": s["extra_args"],
        "shell": s["shell"] or os.environ.get("SHELL") or "/bin/bash",
        "terminal_keep_minutes": s["terminal_keep_minutes"],
        "idle_minutes": IDLE_SECONDS // 60,
        "modes": allowed_modes(s),
        "projects": projects,
        "sdk_version": claude_agent_sdk.__version__,
        "claude_version": await claude_cli_version(),
    })


async def api_sessions(request: web.Request):
    hub: Hub = request.app["hub"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    want_archived = request.query.get("archived") == "1"
    if proj.get("agent", "claude") == "hermes":
        items = await asyncio.to_thread(hermes_list_sessions, str(cwd), want_archived)
        for it in items:
            r = hub.runners.get(it["id"])
            it["live"] = bool(r and r.acp and r.acp.returncode is None)
            it["busy"] = bool(r and r.busy)
            it["pending"] = len(r.pending) if r else 0
        return web.json_response(items[:100])
    items = await asyncio.to_thread(list_sessions, str(cwd), 300, 0, False)
    out = []
    for s in items:
        if (s.tag == ARCHIVED_TAG) != want_archived:
            continue
        r = hub.runners.get(s.session_id)
        out.append({
            "id": s.session_id,
            "title": s.custom_title or s.summary or s.first_prompt or s.session_id[:8],
            "first_prompt": (s.first_prompt or "")[:200],
            "modified": s.last_modified,
            "live": bool(r and r.client),
            "busy": bool(r and r.busy),
            "pending": len(r.pending) if r else 0,
            "tag": s.tag,
        })
        if len(out) >= 100:
            break
    return web.json_response(out)


# ---------- 会话管理：改名、归档、删除、分叉、导出 ----------

def _session_call(fn, *args):
    try:
        return fn(*args)
    except FileNotFoundError:
        raise web.HTTPNotFound(text="找不到这个会话")
    except ValueError as e:
        raise web.HTTPBadRequest(text=str(e))


async def _json_body(request: web.Request) -> dict:
    try:
        data = await request.json()
    except ValueError:
        data = {}
    return data if isinstance(data, dict) else {}


async def api_rename(request: web.Request):
    sid = request.match_info["sid"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    title = str((await _json_body(request)).get("title") or "").strip()
    if not title:
        raise web.HTTPBadRequest(text="名字不能为空")
    if proj.get("agent", "claude") == "hermes":
        # Hermes 要求会话名唯一；冲突时自动加后缀，手机端不用自己处理。
        await asyncio.to_thread(_session_call, _hermes_require, sid)
        base = title[:200]
        last_error = None
        for i in range(1, 50):
            candidate = base if i == 1 else f"{base} ({i})"
            try:
                await asyncio.to_thread(_hermes_rename, sid, candidate)
                return web.json_response({"ok": True, "title": candidate})
            except RuntimeError as e:
                last_error = e
                if "already in use" not in str(e).lower():
                    raise web.HTTPBadRequest(text=f"改名失败：{e}")
        raise web.HTTPBadRequest(text=f"名字冲突：{last_error}")
    await asyncio.to_thread(_session_call, rename_session, sid, title[:200], str(cwd))
    return web.json_response({"ok": True})


async def api_archive(request: web.Request):
    sid = request.match_info["sid"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    archived = bool((await _json_body(request)).get("archived", True))
    if proj.get("agent", "claude") == "hermes":
        await asyncio.to_thread(_session_call, _hermes_archive, sid, archived)
        return web.json_response({"ok": True})
    await asyncio.to_thread(_session_call, tag_session, sid, ARCHIVED_TAG if archived else None, str(cwd))
    return web.json_response({"ok": True})


async def api_delete(request: web.Request):
    """彻底删除：会话文件/记录删掉就没了，电脑上的 resume 也找不到。"""
    hub: Hub = request.app["hub"]
    sid = request.match_info["sid"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    if proj.get("agent", "claude") == "hermes":
        r = hub.runners.get(sid)
        if r:
            if r.busy or r.pending:
                raise web.HTTPConflict(text="这个会话还在运行，先中断再删除")
            await r.close_client()
            for ws in list(r.subscribers):
                await ws.close()
            hub.runners.pop(sid, None)
        await asyncio.to_thread(_session_call, _hermes_require, sid)
        await asyncio.to_thread(_hermes_delete, sid)
        log.info("删除 Hermes 会话 %s", sid)
        return web.json_response({"ok": True})
    r = hub.runners.get(sid)
    if r:
        if r.busy or r.pending:
            raise web.HTTPConflict(text="这个会话还在运行，先中断再删除")
        await r.close_client()
        for ws in list(r.subscribers):
            await ws.close()
        hub.runners.pop(sid, None)
    await asyncio.to_thread(_session_call, delete_session, sid, str(cwd))
    log.info("删除会话 %s", sid)
    return web.json_response({"ok": True})


async def api_fork(request: web.Request):
    sid = request.match_info["sid"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    title = str((await _json_body(request)).get("title") or "").strip() or None
    if proj.get("agent", "claude") == "hermes":
        await asyncio.to_thread(_session_call, _hermes_require, sid)
        try:
            new_id = await HermesRunner.fork_remote(cwd, sid)
        except Exception as e:  # noqa: BLE001
            log.exception("Hermes fork 失败")
            raise web.HTTPBadRequest(text=f"fork 失败：{e}")
        log.info("Hermes 分叉 %s -> %s", sid, new_id)
        return web.json_response({"id": new_id})
    res = await asyncio.to_thread(_session_call, fork_session, sid, str(cwd), None, title)
    return web.json_response({"id": res.session_id})


async def api_export(request: web.Request):
    """整段对话导出成 Markdown。工具调用只留一行摘要，不然太长。"""
    sid = request.match_info["sid"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    title = request.query.get("title") or sid
    if proj.get("agent", "claude") == "hermes":
        events = await asyncio.to_thread(hermes_history_events, sid)
        lines = [f"# {title}", "", f"会话 ID：`{sid}`", ""]
        for ev in events:
            t = ev["type"]
            if t == "user_text":
                lines += ["## 你", "", ev["text"], ""]
            elif t == "text":
                lines += ["## Hermes", "", ev["text"], ""]
            elif t == "tool_use":
                first = next((l.strip() for l in ev["input"].splitlines()
                              if l.strip() not in ("", "{")), "")
                lines += [f"> 🔧 {ev['name']}：{first[:200]}", ""]
        body = "\n".join(lines)
        return web.Response(text=body, content_type="text/markdown", charset="utf-8")
    msgs = await asyncio.to_thread(get_session_messages, sid, str(cwd))
    lines = [f"# {title}", "", f"会话 ID：`{sid}`", ""]
    for m in msgs:
        if m.parent_tool_use_id:
            continue
        content = (m.message or {}).get("content") if isinstance(m.message, dict) else None
        for ev in blocks_to_events(m.type, content):
            t = ev["type"]
            if t == "user_text":
                if ev["text"].lstrip().startswith("<"):
                    continue
                lines += ["## 你", "", ev["text"], ""]
            elif t == "text":
                lines += ["## Claude", "", ev["text"], ""]
            elif t == "tool_use":
                first = next((l.strip() for l in ev["input"].splitlines() if l.strip() not in ("", "{")), "")
                lines += [f"> 🔧 {ev['name']}：{first[:200]}", ""]
    body = "\n".join(lines)
    return web.Response(text=body, content_type="text/markdown", charset="utf-8")


def _queued_prompts(sid: str, cwd: str, known: set[str]) -> dict[str, list[str]]:
    """Claude 忙时收到、被插进当时那一轮的提问。原始记录里它们是 queued_command 附件，
    get_session_messages 不返回。顺着 parentUuid 往上找到它挂在哪条消息后面：消息 uuid → [提问]。"""
    try:
        from claude_agent_sdk._internal.sessions import _read_session_file
        raw = _read_session_file(sid, cwd) or ""
    except Exception:  # noqa: BLE001  SDK 内部函数，换了版本没有也不影响看历史
        return {}
    parent: dict[str, str] = {}
    found: list[tuple[str, str]] = []
    for line in raw.splitlines():
        try:
            o = json.loads(line)
        except ValueError:
            continue
        u = o.get("uuid")
        if u and o.get("parentUuid"):
            parent[u] = o["parentUuid"]
        att = o.get("attachment") if o.get("type") == "attachment" else None
        if isinstance(att, dict) and att.get("type") == "queued_command" and isinstance(att.get("prompt"), str) and u:
            found.append((u, att["prompt"]))
    out: dict[str, list[str]] = {}
    for u, prompt in found:
        p, hops = parent.get(u), 0
        while p and p not in known and hops < 200:
            p, hops = parent.get(p), hops + 1
        if p in known:
            out.setdefault(p, []).append(prompt)
    return out


INTERRUPTED = "[Request interrupted by user"


async def api_history(request: web.Request):
    sid = request.match_info["sid"]
    proj = project_cfg(request.query.get("project"))
    cwd = proj["path"]
    if proj.get("agent", "claude") == "hermes":
        events = await asyncio.to_thread(hermes_history_events, sid)
        return web.json_response(events[-400:])
    msgs = await asyncio.to_thread(get_session_messages, sid, str(cwd))
    queued = await asyncio.to_thread(_queued_prompts, sid, str(cwd), {m.uuid for m in msgs})
    events: list[dict] = []
    for m in msgs:
        if m.parent_tool_use_id:
            continue
        content = (m.message or {}).get("content") if isinstance(m.message, dict) else None
        for ev in blocks_to_events(m.type, content):
            if m.type == "user" and ev["type"] == "user_text":
                if ev["text"].lstrip().startswith("<"):
                    continue  # 跳过系统注入的提醒等
                if ev["text"].startswith(INTERRUPTED):
                    events.append({"type": "error", "text": "已中断"})   # 和实时推送一致
                    continue
            events.append(ev)
        for prompt in queued.get(m.uuid, []):
            events.append({"type": "user_text", "text": prompt})
    return web.json_response(events[-400:])


async def api_upload(request: web.Request):
    upload_dir = project_dir(request.query.get("project")) / "phone_uploads"
    upload_dir.mkdir(parents=True, exist_ok=True)
    reader = await request.multipart()
    saved = []
    async for part in reader:
        if part.filename is None:
            continue
        name = Path(part.filename).name or "file"
        stamp = time.strftime("%Y%m%d-%H%M%S")
        dest = upload_dir / f"{stamp}_{name}"
        size = 0
        with open(dest, "wb") as f:
            while chunk := await part.read_chunk(1 << 16):
                size += len(chunk)
                if size > MAX_UPLOAD:
                    f.close()
                    dest.unlink(missing_ok=True)
                    raise web.HTTPRequestEntityTooLarge(max_size=MAX_UPLOAD, actual_size=size)
                f.write(chunk)
        saved.append({"path": str(dest), "size": size})
    return web.json_response(saved)


def safe_download_path(raw: str, base: Path) -> Path:
    p = Path(raw).expanduser()
    if not p.is_absolute():
        p = base / p
    p = p.resolve()
    if not p.is_relative_to(DOWNLOAD_ROOT):
        raise web.HTTPForbidden(text="只能下载家目录下的文件")
    rel = p.relative_to(DOWNLOAD_ROOT)
    if any(part.startswith(".") for part in rel.parts):
        raise web.HTTPForbidden(text="不能下载隐藏目录里的文件")
    if not p.is_file():
        raise web.HTTPNotFound(text="文件不存在")
    return p


async def api_download(request: web.Request):
    p = safe_download_path(request.query.get("path", ""), project_dir(request.query.get("project")))
    return web.FileResponse(p, headers={"Content-Disposition": f'attachment; filename="{p.name}"'})


def release_info() -> dict:
    """build_apk.sh 打包后写的 dist/version.json；没有就是还没发布过可升级的包。"""
    try:
        info = json.loads((RELEASE_DIR / "version.json").read_text())
        apk = RELEASE_DIR / Path(str(info["apk"])).name
        if not apk.is_file():
            raise FileNotFoundError(apk)
        info["apk_path"] = apk
        return info
    except (OSError, ValueError, KeyError):
        raise web.HTTPNotFound(text="还没有可升级的版本")


async def api_app_version(_: web.Request):
    info = release_info()
    return web.json_response({k: info[k] for k in ("versionCode", "versionName", "sha256", "size")})


async def api_app_apk(_: web.Request):
    p = release_info()["apk_path"]
    return web.FileResponse(p, headers={"Content-Disposition": f'attachment; filename="{p.name}"'})


async def ws_watch(request: web.Request):
    """总览通道：所有会话的状态。连上先发一份快照，之后有变化就推（开始干活、做完、需要确认）。"""
    hub: Hub = request.app["hub"]
    ws = web.WebSocketResponse(heartbeat=25)
    await ws.prepare(request)
    hub.watchers.add(ws)
    try:
        await ws.send_json(hub.snapshot())
        async for _ in ws:   # 手机这边不发东西，只是保持连接
            pass
    finally:
        hub.watchers.discard(ws)
    return ws


async def ws_chat(request: web.Request):
    hub: Hub = request.app["hub"]
    ws = web.WebSocketResponse(heartbeat=25)
    await ws.prepare(request)
    runner: Runner | None = None
    try:
        async for msg in ws:
            if msg.type != WSMsgType.TEXT:
                continue
            try:
                data = json.loads(msg.data)
            except ValueError:
                continue
            t = data.get("type")
            if t == "open":
                if runner:
                    runner.subscribers.discard(ws)
                try:
                    proj = project_cfg(data.get("project"))
                except web.HTTPBadRequest as e:
                    await ws.send_json({"type": "error", "text": e.text})
                    continue
                try:
                    runner = await hub.get_async(data.get("session_id"), proj)
                except Exception as e:  # noqa: BLE001
                    log.exception("Hermes/Claude 会话打开失败")
                    await ws.send_json({"type": "error", "text": f"无法打开会话：{e}"})
                    continue
                since = int(data.get("since") or 0)
                if since < 0:  # 客户端已从历史加载过，只要之后的新事件
                    since = runner.seq
                settings = load_settings()
                await ws.send_json({"type": "session", "session_id": runner.session_id,
                                    "agent_name": agent_name(runner.proj),
                                    "busy": runner.busy, "seq": runner.seq,
                                    "mode": runner.mode, "modes": allowed_modes(settings),
                                    "terminal": settings["terminal"]})
                for ev in runner.events:
                    if ev["seq"] > since:
                        await ws.send_json(ev)
                for _, req in list(runner.pending.values()):
                    await ws.send_json(req)
                runner.subscribers.add(ws)
            elif runner is None:
                await ws.send_json({"type": "error", "text": "请先打开会话"})
            elif t == "prompt":
                text = (data.get("text") or "").strip()
                if text:
                    await runner.send_prompt(text)
            elif t == "permission":
                await runner.answer(str(data.get("id")), bool(data.get("allow")))
            elif t == "interrupt":
                await runner.interrupt()
            elif t == "set_mode":
                await runner.set_mode(str(data.get("mode")))
            elif t == "shell":
                cmd = (data.get("text") or "").strip()
                if cmd:
                    asyncio.create_task(runner.run_shell(cmd))
    finally:
        if runner:
            runner.subscribers.discard(ws)
    return ws


async def ws_term(request: web.Request):
    """交互式终端。查询参数：id（续用后台终端）、since（已收到的字节数）、project、cols、rows。
    服务端发：二进制帧是终端输出；文本帧是 {"type":"hello"|"exit"|"error"}。
    手机发：{"type":"in","data":"..."}、{"type":"resize","cols":..,"rows":..}、{"type":"kill"}。"""
    th: TermHub = request.app["terms"]
    ws = web.WebSocketResponse(heartbeat=25)
    await ws.prepare(request)
    settings = load_settings()
    if not settings["terminal"]:
        await ws.send_json({"type": "error", "text": "这台电脑没有开放终端（见服务器设置）。"})
        await ws.close()
        return ws
    q = request.query
    try:
        cols, rows = int(q.get("cols", 80)), int(q.get("rows", 24))
    except ValueError:
        cols, rows = 80, 24
    term = th.terms.get(q.get("id", ""))
    since = 0
    resumed = bool(term and term.alive)
    if resumed:
        try:
            since = int(q.get("since", 0))
        except ValueError:
            since = 0
        term.resize(cols, rows)
    else:
        if len([t for t in th.terms.values() if t.alive]) >= MAX_TERMS:
            await ws.send_json({"type": "error", "text": f"后台终端太多（最多 {MAX_TERMS} 个），等旧的超时回收。"})
            await ws.close()
            return ws
        try:
            cwd = project_dir(q.get("project"))
        except web.HTTPBadRequest as e:
            await ws.send_json({"type": "error", "text": e.text})
            await ws.close()
            return ws
        shell = settings["shell"] or os.environ.get("SHELL") or "/bin/bash"
        term = Term(cwd, shell, cols, rows)
        th.terms[term.id] = term
        log.info("新终端 %s（%s）", term.id, cwd)
    await ws.send_json({"type": "hello", "id": term.id, "cwd": str(term.cwd),
                        "resumed": resumed, "total": term.total})
    back = term.backlog(since)
    if back:
        await ws.send_bytes(back)
    term.subscribers.add(ws)
    try:
        async for msg in ws:
            if msg.type != WSMsgType.TEXT:
                continue
            try:
                data = json.loads(msg.data)
            except ValueError:
                continue
            t = data.get("type")
            if t == "in":
                term.write(str(data.get("data", "")))
            elif t == "resize":
                try:
                    term.resize(int(data.get("cols", 80)), int(data.get("rows", 24)))
                except (TypeError, ValueError):
                    pass
            elif t == "kill":
                term.kill()
                th.terms.pop(term.id, None)
    finally:
        term.subscribers.discard(ws)
        term.detached_at = time.time()
    return ws


async def on_startup(app: web.Application):
    app["reaper"] = asyncio.create_task(app["hub"].reaper())
    app["term_reaper"] = asyncio.create_task(app["terms"].reaper())


async def on_cleanup(app: web.Application):
    app["reaper"].cancel()
    app["term_reaper"].cancel()
    for t in list(app["terms"].terms.values()):
        t.kill()
    for r in list(app["hub"].runners.values()):
        await r.close_client()


def make_app() -> web.Application:
    app = web.Application(middlewares=[auth_mw], client_max_size=MAX_UPLOAD + (1 << 20))
    app["token"] = load_token()
    app["hub"] = Hub()
    app["terms"] = TermHub()
    app.router.add_get("/api/ping", ping)
    app.router.add_get("/api/server", api_server)
    app.router.add_get("/api/term", ws_term)
    app.router.add_get("/api/projects", api_projects)
    app.router.add_get("/api/sessions", api_sessions)
    app.router.add_get("/api/sessions/{sid}/history", api_history)
    app.router.add_post("/api/sessions/{sid}/rename", api_rename)
    app.router.add_post("/api/sessions/{sid}/archive", api_archive)
    app.router.add_post("/api/sessions/{sid}/fork", api_fork)
    app.router.add_get("/api/sessions/{sid}/export", api_export)
    app.router.add_delete("/api/sessions/{sid}", api_delete)
    app.router.add_post("/api/upload", api_upload)
    app.router.add_get("/api/download", api_download)
    app.router.add_get("/api/chat", ws_chat)
    app.router.add_get("/api/watch", ws_watch)
    app.router.add_get("/api/app/version", api_app_version)
    app.router.add_get("/api/app/apk", api_app_apk)
    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)
    return app


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    log.info("项目 %s，监听 %s:%d", {k: str(v) for k, v in load_projects().items()}, HOST, PORT)
    web.run_app(make_app(), host=HOST, port=PORT, print=None)
