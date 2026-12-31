"""权限档位规则（不启动 Claude、不联网）：python server/tests/test_modes.py"""
import json, os, sys, tempfile
from pathlib import Path
t = Path(tempfile.mkdtemp())
os.environ.update(PHONE_CLAUDE_SETTINGS=str(t/"s.json"), PHONE_CLAUDE_PROJECTS=str(t/"p.json"), PHONE_CLAUDE_DATA=str(t/"d"))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import server as S
def mode(settings, proj):
    (t/"s.json").write_text(json.dumps(settings))
    s = S.load_settings()
    return S.launch_cfg({"permission_mode": proj, "model": None, "extra_args": {}}, s)["permission_mode"], S.allowed_modes(s)
assert mode({}, "auto") == ("default", ["default", "acceptEdits"])          # 主人没开放：退回每次确认
assert mode({"allow_auto": True}, "auto") == ("auto", ["default", "acceptEdits", "auto"])
assert mode({"allow_auto": True}, "bypassPermissions")[0] == "default"      # 开放自动模式不等于开放全部允许
assert mode({"allow_bypass": True}, "auto")[0] == "default"
assert mode({"allow_auto": True, "permission_mode": "auto"}, None)[0] == "auto"
assert mode({"allow_auto": "yes"}, "auto")[0] == "default"                  # 只认 true
print("test_modes 通过")
