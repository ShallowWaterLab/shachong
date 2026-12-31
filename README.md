# 随身沙虫 —— 在手机上指挥你电脑里的 AI

（内部名字沿用旧的：文件夹 `phone_claude`、服务 `phone-claude`、环境变量 `PHONE_CLAUDE_*`，都不要改。）

手机上一个图标，点开就能：在电脑上的项目里新建或接着聊 Claude / Hermes 会话；Claude 要改文件或跑命令时，手机上弹出「允许 / 拒绝」；还能在手机和电脑之间互传文件。

任何能被手机 SSH 登录的电脑都能用（Linux / macOS，装了 Claude Code 和 Python 3）。不经过 Claude 账号的远程控制或云端会话，整条链路只有手机、你的 SSH 服务器和电脑。

## 两种连接方式

```
直连：     安卓 App ──SSH(只能转发一个端口)──▶ 电脑 127.0.0.1:8846  server.py ──▶ claude（Agent SDK）

经中转：   安卓 App ──SSH(只能转发一个端口)──▶ 中转服务器 127.0.0.1:8846
                                                   │  反向隧道（电脑主动连出，autossh）
                                                   ▼
                                         电脑 127.0.0.1:8846  server.py ──▶ claude
```

- **直连**：手机能直接访问到电脑的 SSH 时用，比如同一局域网、Tailscale，或者电脑有公网 IP。
- **经中转**：电脑在内网、手机在外面时用。电脑用反向隧道把服务挂到一台有公网 IP 的服务器上，手机连那台服务器。

两种方式的安全设计相同：
- **手机的钥匙权限很小**：在 SSH 服务器上被限制为 `restrict,port-forwarding,permitopen="127.0.0.1:8846",command="/bin/false"`，不能登录 shell，只能连到这一个端口。
- **服务只监听 127.0.0.1**，不对外开端口；还要配对令牌，防止同一台机器上的其他程序冒充手机。
- **服务器指纹**：App 第一次连接时记住 SSH 服务器的指纹，之后指纹变了就拒绝连接。
- **项目白名单**：手机只能选 `server/projects.json` 里列出的目录。
- **危险功能默认关闭**：“全部自动允许”和终端都要电脑主人在 `server/settings.json` 里打开。手机上只能查看这些设置，不能修改。

## 目录

| 路径 | 内容 |
|---|---|
| `server/server.py` | 电脑端服务（aiohttp + claude-agent-sdk） |
| `server/projects.json` | 手机能用的项目白名单，以及每个项目的默认权限档位、启动参数 |
| `server/settings.json` | 这台电脑的规矩：是否允许“全部自动允许”、是否开放终端、全局启动参数（没有这个文件就全用安全的默认值） |
| `server/data/token` | 配对令牌（首次启动自动生成，权限 600，不进仓库） |
| `deploy/install_services.sh` | 装成 systemd 用户服务（`--via` 时再加反向隧道） |
| `deploy/add_phone_key.sh` | 把手机公钥加到 SSH 服务器，并加上限制 |
| `deploy/setup_qr.sh` | 生成连接二维码 |
| `deploy/publish_apk.sh` | 把打好的包发布给手机在线升级 |
| `app/` | 安卓 App 源码（Kotlin + Compose，SSH 用 JSch） |
| `app/run_tests.sh` | App 的单元测试 |
| `build_apk.sh` | 打包脚本，产出 `dist/SuishenShachong.apk` |
| `design/` | 主题设计稿和截图 |
| `toolchain/` | JDK 17、安卓 SDK、Gradle（只在本地，不进仓库） |

## 在一台新电脑上安装

下面用 `$P` 表示本目录（`phone_claude/`）的路径。经中转时，`中转` 是你在 `~/.ssh/config` 里给中转服务器起的别名，电脑要能免密 SSH 过去。

1. **准备服务端**：
   ```bash
   cd $P/server && python3 -m venv .venv && .venv/bin/pip install claude-agent-sdk aiohttp 'qrcode[pil]'
   ```
   按需修改 `server/projects.json`，列出手机能用的项目目录。
2. **装成服务**（Linux，开机自启；要在没登录时也运行，再执行 `loginctl enable-linger`）：
   ```bash
   $P/deploy/install_services.sh                # 直连
   $P/deploy/install_services.sh --via 中转      # 经中转（需要 autossh）
   ```
   macOS 或不想装服务时，直接运行 `$P/server/run.sh` 也行。
3. **装 App**：把 `dist/SuishenShachong.apk` 传到手机上打开安装（需要允许「安装未知应用」）。
4. **加手机公钥**：在 App 的 设置 → 本机公钥 里点「复制」，然后在电脑上运行：
   ```bash
   $P/deploy/add_phone_key.sh "粘贴公钥"                 # 直连：加到本机
   $P/deploy/add_phone_key.sh --via 中转 "粘贴公钥"      # 经中转：加到中转服务器
   ```
5. **扫码填设置**：
   ```bash
   $P/deploy/setup_qr.sh --direct --name 我的电脑      # 直连；地址默认取本机第一个 IP，可用 --host 指定
   $P/deploy/setup_qr.sh --via 中转 --name 我的电脑    # 经中转
   ```
   生成 `server/data/setup_qr.png`。在 App 设置里添加连接，点「📷 扫码填写」扫它，或者用手机相机扫了以后点链接，再点「保存并连接」。也可以加 `--terminal`，直接在终端里显示二维码。
   二维码里有配对令牌：不要发到任何对话或网上，用完就删掉图片。

## 日常使用

- 会话列表顶部的标签切换项目，右下角「新会话」在当前项目里开一个新对话。
- 点列表里的任意一项：加载历史记录，然后接着聊。
- **长按会话**：改名、归档（从列表隐藏，可恢复）、分叉（复制成新会话）、导出成 Markdown（和下载的文件存到同一个文件夹）、复制在电脑上继续的命令、彻底删除（删的是电脑上的会话文件，电脑上也找不到了，恢复不了；正在运行的会话不能删）。
- 列表上方的搜索框按标题和第一句话过滤；「已归档」切换到已归档的会话。归档就是给会话打上 `archived` 标签，会覆盖它原来的标签。
- 📎 / 附件：上传文件到当前项目的 `phone_uploads/`，并把路径自动填进输入框。
- 「下载」：输入电脑上的路径，文件默认保存到手机的 `下载/随身沙虫/`，可以在下载弹窗里换文件夹，下完可直接「打开文件」。代码在 `SaveDir.kt`，下载和导出都走 `SaveStore.save()`，两套弹窗共用 `SaveDirSection`。只能下载家目录下、不在隐藏目录里的文件。
- Claude 正在工作时，发送按钮会变成「中断」。
- 网络断了 App 会自动重连。服务端的会话一直在跑，重连后会补发断线期间的消息。
- 界面有 15 种风格，在设置页或对话页的「风格」里切换，深浅色跟随系统：
  - 原生 Material 三种：Bubble / Terminal / Claude，弹窗用系统原生样式。
  - 主题化的十二种：沙丘、报刊、新野兽派、掌机 RPG、极光玻璃，以及水墨、Windows 95、赛博霓虹、手账、瑞士网格、太空 HUD、黏土。长按菜单、改名、删除确认、权限档位、下载、搜索栏都跟着主题变，连菜单的说法也不同（水墨叫“易名 / 收卷 / 焚稿”，RPG 叫“重新命名存档 / 放入仓库”）。
  - 代码：`Themes.kt`（前五种）、`Looks.kt`（后七种）、`SkinDialogs.kt`（弹窗和各主题用词）。截图在 `design/screens/themes_*.jpg`。
- **权限档位**：对话页顶栏下面显示当前档位（🔒 每次确认 / ✎ 自动允许改文件 / ⚡ 全部自动允许），点一下切换，对正在进行的会话立即生效。新会话用项目的默认档位。
- **终端**（电脑开放了才有）：会话列表或对话页顶栏的「终端」，打开电脑上的交互式 shell，能跑 vim、top。输入框发送时自动回车，下面一排是 Esc、Tab、Ctrl、方向键等。离开终端页后 shell 在后台保留（默认 30 分钟），回来接着用。
- **! 命令**：对话框里输入 `!` 开头的内容，比如 `!git status`，会直接在项目目录里执行一次，结果显示在对话里，不经过 Claude。最长 120 秒。
- **服务器设置**：设置页 →「服务器设置」，只读查看这台电脑的权限、终端、启动参数和项目配置。

## 后台和通知
- Claude 在电脑上运行。手机息屏、切到别的 App、甚至断网，都不会让它停下；回到 App 会自动重连，把离开期间的内容补上。
- 例外：不是“全部自动允许”时，Claude 遇到要确认的操作会一直等你回来批准。
- 通知（`Notify.kt`，不经过任何推送服务器，全部走自己的 SSH 连接）：
  - 「正在工作」：Claude 干活期间的常驻通知，同时开一个前台服务（类型 remoteMessaging）加 CPU 唤醒锁，让息屏后连接也不被系统断开；干完就关。
  - 「回复完成」：带回复开头一两句（去掉 Markdown 记号，代码块显示成 [代码]），点开回到那个会话。
  - 「需要确认」：写明 Claude 想用哪个工具、做什么。
  - 多个会话同时在跑也都管：服务端有一条总览通道 `/api/watch`，连上先发所有会话的快照（在不在干活、等几个确认、做完了几轮、最近一轮回复的开头），之后有变化就推。每个会话各一条通知，互不覆盖；常驻通知写“N 个会话在工作”。
  - 会话列表上实时标「工作中 / 待确认」。
  - 正开着某个会话看的时候，这个会话不发通知；看着时来了确认请求、没批准就离开，会补发一条。
  - 断线重连后按“做完了几轮”对账，断线期间做完的也会补发。
- 声音、振动、锁屏显示跟随系统，可以在 设置 → 通知 → 声音和振动 里按类别改（打开的是安卓自己的通知设置）。
- 杀后台很狠的手机（小米、华为、OPPO 等）建议在 设置 → 通知 → 后台运行 里把随身沙虫设成不优化 / 无限制。

## 语音输入

- 手机直接连 Gemini Live API 做实时转写，不经过电脑，服务端没有改动。要用户自己填密钥（设置 → 语音输入）。
- `VoiceCore.kt`：协议、出错分类、从录音到发送的流程，不依赖安卓界面；`VoiceAndroid.kt`：录音、密钥加密、联网判断；`VoiceUi.kt`：麦克风按钮、状态条、设置页。
- 录音边录边写进缓存 `voice.pcm`，再从文件发出去。所以连接慢、中途断线都不丢，停止后从头重新转写。成功、取消、下次启动时删除。
- 停止后发 `audioStreamEnd`：还有草稿没定稿就最多等 8 秒，已经定稿就等 0.8 秒没有新消息。一直不定稿就用草稿。
- 输入框的文字存在 `vm.input`（每个会话一份草稿），不在界面里，离开页面不会丢。
- 文档：https://ai.google.dev/gemini-api/docs/live-api/live-transcribe （2026-12-31 核对：模型 `gemini-transcribe-live-1`，单次最长 10 分钟，App 里限 9 分钟，热词最多 1000 个）。

## Agents' Bar

- 设置 → Agents' Bar 里填网页地址（例如 `https://…/bar-xxxx/`），顶栏「⋮」菜单里就出现「Agents' Bar」；留空则没有这个入口。
- App 不内嵌网页：只读 `<地址>/api/state` 的 JSON，用当前主题的部件画（`Board.kt`）；派单说明读 `<地址>/brief?id=…` / `?q=…`。
- 栏目的顺序、名字、语义（tone）由服务器的 `columns` 给，加栏改名不用改 App；`schema` 比 App 认识的新时会提示升级。
- **标签**：规则全在 `BoardTags.kt`（不依赖界面的纯函数），界面在 `BoardTagsUi.kt`，定义和选中的标签存在 `Prefs` 的 `boardTags`（JSON，空 = 没自定义过）、`boardTab`（标签 id）。
  - 一个标签 = 名字 + 一组项目 + 一组栏目 key，空 = 全部，两样都有时要同时满足。待派队列算 `queue` 这个栏目。
  - 没自定义过时按项目自动列，id 是 `p:项目名`；第一次保存改动时把当时的自动标签转成可编辑的，id 不变，选中的标签不会丢。只打开编辑页再取消，不会转。
  - 「其他」只在自定义过以后才有：收没归类的卡和队列。隐藏的标签算归类；只按状态筛的不算，否则新项目会被漏掉。判断时不管“2 天前的已完成”开关，免得标签忽隐忽现。
  - 项目进度那几行是整个项目的数字：只选了项目的标签按项目名筛；带状态的标签和「其他」，要这个项目有没做完的任务在里面才显示。
  - 换看板地址不清标签；换到别的看板可以用「恢复自动标签」。
- 直接走 HTTPS，不经过 SSH 隧道。看板本身的代码和部署见 Agents' Bar 自己的项目。
- 顶栏按钮统一收进「⋮」菜单（`Menu.kt`）：会话列表和会话页是同一份菜单（看板、终端、换风格、下载、刷新、设置）；只有没开放终端、没填看板地址时隐藏对应项。

## 实时推送怎么读 Claude 的回复

- 每个会话有一个常驻读取任务（`Runner._pump`），从连上 Claude 起一直读到关闭。发消息（`send_prompt`）只管发，不读回复。
  以前是“发一条、读一轮”：后台任务（`run_in_background` 的命令、监听脚本）结束时 Claude Code 会自己开一轮，这一轮留在缓冲区，下次提问时被当成回答读出来，回复越积越错位。
- Claude 自己开的一轮：手机上照常显示，状态变成“工作中”，另发一条 `note` 事件（目前 App 不显示它）。
- Claude 忙时也能发消息：每条带 uuid 发出，先不显示；CLI 在下一个工具结果之后把它插进当前这一轮，或者等这一轮结束另开一轮，到那时才显示，位置和会话原始记录一致。结果消息里的 `user_message_uuids` 说明哪些消息被处理了，还有没处理的就继续显示“工作中”。
- 重进会话读历史时，也会补上这些“Claude 忙时插进去的消息”（原始记录里是 queued_command 附件），中断显示为“已中断”，和实时一致。
- 空闲回收会把 Claude 连同它的后台任务一起结束，所以有后台任务在跑的会话先不回收（日志里记一笔），最多等一天。
- 回归测试：`server/tests/run_sandbox.sh [unit|claude|hermes]`（沙箱里另起服务，不碰正在用的；不写参数就全跑）。改了 Hermes 部分至少跑 `unit` 和 `hermes`，后者用真的 Hermes，约 3 分钟。

## 避坑（接手前先看）

**服务端**
- **SDK 单条消息默认上限只有 1MB**，Claude 读一张大图就超，整个会话报 `CLIJSONDecodeError` 断开。已用 `max_message_mb`（默认 64）传给 `max_buffer_size`，别删。
- **不要“发一条、读一轮”**：后台任务结束时 Claude 会自己开一轮，必须有常驻读取（见「实时推送怎么读 Claude 的回复」）。Claude 忙时发的消息可能被插进当前这一轮，也可能另开一轮，靠结果里的 `user_message_uuids` 判断，别靠猜。
- **会话之间发消息，两边的权限模式要一致**，否则会被对方扣下，过期作废。桌面版会话是 `auto`，所以手机上的项目默认也用 `auto`。
- **加新档位时，先重启服务，再改 projects.json**：projects.json 即时生效，旧服务不认识新档位，会退回“每次确认”。
- **历史接口**用了 SDK 的私有函数 `_read_session_file` 来补“Claude 忙时插进去的消息”；升级 SDK 后它没了也不会报错，只是历史里少这些消息，升级后跑一遍 `server/tests/run_sandbox.sh`。
- **重启 phone-claude 会中断它上面的所有会话**，包括别的会话的后台监听。重启前看一眼哪些会话在忙，先告诉用户；自己发起重启时用 `systemd-run --user --on-active=30 systemctl --user restart phone-claude`，回完消息再生效。
- **测试要做沙箱**：清掉 `XDG_*` 环境变量，另起端口（测试用 8851）和临时目录，不碰正在用的服务和配置。`server/tests/run_sandbox.sh` 已经这样做了。
- **Hermes 的回答是一小段一小段推来的**（ACP `agent_message_chunk`），要攒成整段再 `emit`，不然手机上碎成几十个气泡。遇到工具调用、权限请求、`messageId` 变化、一轮结束或出错就发出。只有空格、换行的小段不能丢。`turn_text` 只由 `_watch` 记，别处再记预览就会重复。
- **Hermes 恢复会话时会把旧记录全部回放一遍**，和新回答是同一种消息，用 `_loading` 挡掉。`session/resume` 的回复里没有会话 ID。
- **ACP 一条消息就是一行，改文件时整个文件都在里面**。asyncio 默认一行最多 64KB，已用 `max_message_mb` 调大，别删 `limit`。
- **取消任务后不要 `await` 它**：会抛 `CancelledError`，`except Exception` 接不住，会把删除请求、空闲回收一起弄死。用 `asyncio.wait([任务])`。
- **Hermes 分叉只需要握手，不要先开会话**，否则每次分叉都多留一条空会话。
- `note` 事件服务端会发，但 App 目前不显示（不认识的事件类型 App 会忽略）。

**App**
- **这个功能对用户叫「Agents' Bar」**，菜单、标题、设置里都不要写成「看板」。卡片详情里的「看板状态」指的是 Hermes 任务看板的状态，那个保留。
- **签名钥匙** `toolchain/signing/release.jks` 和密码 `release.pass` 丢了任何一个，已装的 App 就没法在线升级，只能卸载重装。两个都要另外备份，不要分发，不要把密码发到对话里。旧版使用的调试密钥也留着。工具链整个保留，别删。
- **界面上称呼 AI 时别写死 Claude**：会话页用 `vm.chatAgent`，各主题的部件用 `LocalAgent.current`，列表页用 `vm.agent`，通知用 `agentOf(live)`。名字由服务端的 `agent_name` 给。
- **包名是 `app.suishen.shachong`**，和旧版 App 是两个包名，可以同时装着；新版二维码前缀 `shachong://setup`，App 内扫码也认旧链接前缀。
- **打包前先问用户**（打包慢、每次出新版本号）。发布前在 `changelog.md` 最前面加一段，版本号先定好再用同一个号打包（见「打包和在线升级」）。
- **报刊风格的卡片默认是透明底**：叠在内容上的东西（菜单、弹层）要给 `SkinBox` 传实色 `fill`。玻璃、霓虹的卡片是半透明的，同理。
- **Windows 95 风格的顶栏自己画按钮**（在标题栏下面的菜单栏里），不走通用的按钮行；给顶栏加东西要把 `LTopBar` 每个分支都看一遍。
- **标签栏 `SkinTabs` 自己会横向滚动**，外面不要再包 `horizontalScroll`（会崩）。要长按传 `onLong`，要末尾的「＋」传 `onAdd`；系统风格用 `MaterialTabs`，参数一样。加新风格时，每一格的点按用 `TabCell.tap`，别自己写 `clickable`，否则长按没了。
- **标签的弹窗放在看板列表外面**（`BoardScreen` 里），草稿放在 `vm.tagDraft`：放进列表项里，一滚动或刷新就没了。
- **语音密钥放请求头 `x-goog-api-key`，不放网址**：网址会出现在网络库的报错里。Google 的原始报错也不显示、不写日志。
- **Google 的 JSON 走二进制帧**，`onMessage` 两种都要接。密钥错是 1007、没权限是 1008、额度是 1011，主要靠原因文字区分（`VoiceRules.classify`）。
- **主题输入栏加东西**：`SkinInput` 和 `LInput` 每个分支都要放，麦克风是传进去的 `mic`。
- `SkinDialogs.kt` 里已经有 `MenuEntry` 类，顶栏菜单用的是 `TopMenuItem`，新类起名先搜一下。
- **保存文件夹**：默认文件夹走 MediaStore，自选的走系统文件夹选择器（SAF），没有存储权限，不能直接用 `File` 写。建文件时 MIME 必须和扩展名对得上（`SaveStore.mimeOf`），否则系统会再加一个扩展名。
- **选文件夹、打开文件的 launcher 注册在 `MainActivity` 上**，别挪进弹窗：系统界面开着时 App 可能被重建，弹窗里注册的会收不到结果。弹窗里的 `LocalContext` 不是 Activity，要在 `SkinDialog` 外面取。
- 深浅色由 `LocalDark` 决定（可以不跟随系统），别再直接用 `isSystemInDarkTheme()`；状态栏图标颜色在 `MainActivity` 里跟着切。

**测试**
- App 的单元测试：`app/run_tests.sh`（标签的筛选、编辑规则），不需要手机和签名钥匙。改了 `BoardTags.kt` 就跑一遍。
- 语音输入用假服务器测（`VoiceTest.kt`）。模拟器上可以改 `cfg.xml` 里的 `voiceEndpoint` 指到 `ws://127.0.0.1:端口`（要 `adb reverse`），界面上没有这一项。不要用电脑上 Hermes 的 Google 密钥。
- 模拟器很卡时，`adb shell input swipe` 可能只发出按下和抬起，横滑会被当成点按，看着像误选。用 `input motionevent` 一步步发就正常。
- 电脑上可能还插着真手机，adb 一律写明 `-s emulator-5600`。
- 模拟器：`toolchain` 里的 AVD，用 `setsid nohup` 无窗口启动，端口 5600。刚开机常弹「System UI isn't responding」，点 Wait。点按用 `uiautomator dump` 按文字找坐标；风格列表靠下的项要先往下滑。
- 网页截图用 `/opt/google/chrome/chrome --headless=new`；`/usr/local/bin/google-chrome` 是个包装脚本，不认 `--headless`。
- 给 AI 接手者：截图先缩小再看（宽 300 左右的 JPEG），原图太大会把会话撑爆。

## 已知限制

- 通知只覆盖“手机在跟踪”的时候：Claude 都做完后 App 不再在后台保持连接（省电），之后如果在电脑上发起新任务，手机不会收到通知。
- 和电脑上同一个会话**同时**操作会互相打架，最好一次只在一边用。
- `!` 命令的结果只在服务端内存里，重新打开会话、或服务重启后就不显示了（Claude 的历史里没有它们）。
- 终端没有直接键盘输入，靠输入框加按键栏；外接键盘暂不支持。
- 回复是整段显示的，还不支持逐字流式输出。

## 多项目
`server/projects.json` 例如：

```json
[
  {"name": "Work", "path": "~/projects/work"},
  {"name": "Home", "path": "~/projects/home"}
]
```

App 会话列表顶部的标签就来自这里。加项目只要在这里加一行，不用重启服务，也不用重新打包。

每个项目还可以写（都可省略）：
- `permission_mode`：默认权限档位，`default`（每次确认）、`acceptEdits`（自动允许改文件）、`auto`（自动模式，和桌面版的 auto 相同，需要 `allow_auto` 为 true）、`bypassPermissions`（全部自动允许，需要 settings.json 里 `allow_bypass` 为 true，否则退回 `default`）。
- `model`：这个项目用的模型。
- `extra_args`：额外的 claude 启动参数，例如 `{"add-dir": "/data/shared"}`；值写 `null` 表示不带值的开关。值和全局的合并。

### 第三个入口：Hermes

还可以加一个 Hermes 项目，App 的会话列表顶部就多一个「Hermes」标签，用法和 Claude 的项目一样：

```json
{"name": "Hermes", "path": "~", "agent": "hermes", "permission_mode": "default"}
```

- `agent: "hermes"` 让后端用 Hermes ACP（`hermes acp`）跑会话；会话、历史、改名、归档、分叉、导出、删除都走 Hermes 自己的 `~/.hermes/state.db`，不是 Claude 的会话，两个世界不能互相迁移。
- 项目路径要存在；上传/下载都在这个路径下。Hermes 按项目目录工作，改的文件也在这里。
- **档位管不到 Hermes 自己放行的命令**。命令先过 Hermes 自己的审批（`~/.hermes/config.yaml` 的 `approvals.mode`：`manual` / `smart` / `off`，没写就是 `smart`，由 AI 自动审批），它决定要问人时才会推到手机。实测 `smart` 下 `touch`、`rm -rf <目录>` 都没问就执行了。所以 App 里 Hermes 的 `default` 档显示为「按 Hermes 审批」，不叫「每次确认」。用改文件的工具时会问，允许和拒绝都有效。
- 推到手机上的请求怎么处理才看档位：`default` 都弹出来；`acceptEdits` 改文件的自动放行；`auto`/`bypassPermissions` 全部放行（需要 settings 里先打开对应开关）。
- `approvals.mode` 是按智能体存的，改了会影响它的所有用途（聊天平台、无人值守的任务），不要为了手机去改它。
- Hermes 要求会话名字唯一；冲突时服务端自动加 ` (2)`、` (3)` 后缀，不会失败。
- `!` 命令和终端页仍然是服务器的 shell（不是 Hermes 内部），所以和 Claude 入口一样，取决于 settings 里的 `terminal`。
- 需要电脑上装好 Hermes 且 `hermes acp` 可用。服务端用 `hermes` 启动（可用 `PHONE_CLAUDE_HERMES_BIN` 覆盖）；Hermes 配置在 `HERMES_HOME`，会话库默认 `~/.hermes/state.db`（可用 `PHONE_CLAUDE_HERMES_DB` 覆盖）。
- 加项目不用重建 APK；Hermes 后端代码第一次上线需要重启服务。重启会中断正在跑的回复，已经开着的 Claude 会话下次打开会 resume。

## 服务器设置（settings.json）
`server/settings.json` 例如：

```json
{
  "allow_bypass": false,
  "allow_auto": false,
  "terminal": false,
  "permission_mode": "default",
  "model": null,
  "extra_args": {},
  "shell": null,
  "terminal_keep_minutes": 30,
  "max_message_mb": 64
}
```

- `allow_bypass`：允许手机选“全部自动允许”。打开后启动 Claude 时会加 `--allow-dangerously-skip-permissions`，会话中途才能切到这一档。
- `allow_auto`：允许手机选“自动模式”：多数操作不再问，由 Claude 自带的安全检查把关。
- `terminal`：开放终端页和 `!` 命令。开了以后，拿到手机和令牌的人等于能在这台电脑上执行任何命令，和 SSH 登录一样，只在自己的手机上开。
- `permission_mode` / `model` / `extra_args`：全局默认，项目里写了的优先。
- `shell`：终端用的 shell，`null` 表示用 `$SHELL`。
- `max_message_mb`：Claude 单条消息的上限，默认 64MB。SDK 自己的默认值只有 1MB，Claude 读一张大截图就会超过，会话会报 `CLIJSONDecodeError ... exceeded maximum buffer size` 然后断开。
- 改完立即生效，不用重启服务；已经开着的会话按旧设置跑，新会话用新设置。

## 打包和在线升级
- **每次发布前，在 `app/app/src/main/assets/changelog.md` 最前面加一段**：这一版解决了什么、有哪些变化，写给用户看。App 的 设置 → 关于 →「开发日志」显示的就是它；「功能介绍」是同目录下的 `guide.md`，功能有变化时一起改。
- `build_apk.sh` 每次打包都会自动递增版本号，打包完直接发布（写进 `dist/` 和 `dist/version.json`）。
- 想先检查再发布：`NO_PUBLISH=1 ./build_apk.sh` 只打包，不发布；确认没问题后再运行 `deploy/publish_apk.sh` 发布。
- 手机打开 App 时，会经 SSH 向服务端询问有没有新版。有新版就在列表顶部提示，点一下就下载，校验 SHA-256 后交给系统安装器，由你在系统界面确认安装。设置页也能手动「检查更新」。
- 第一次升级时，安卓会要求允许随身沙虫「安装未知应用」。
- **签名**：`build_apk.sh` 用 `toolchain/signing/release.jks`（密码在同目录的 `release.pass`），没有就直接失败，不会改用 debug 钥匙。也可以用 `PHONE_CLAUDE_KEYSTORE` / `PHONE_CLAUDE_KS_PASS` 指定别处的。升级包必须用同一把钥匙签名，换了钥匙，手机就只能先卸载再重装，App 里的设置和 SSH 钥匙也会跟着丢掉。
- 第一次打包没有钥匙时，自己生成一把（别名必须是 `phoneclaude`）：
  ```bash
  umask 077; mkdir -p toolchain/signing; head -c 24 /dev/urandom | base64 | tr -d '/+=\n' > toolchain/signing/release.pass
  KP=$(cat toolchain/signing/release.pass) toolchain/jdk/bin/keytool -genkeypair -keystore toolchain/signing/release.jks -storetype PKCS12 \
    -alias phoneclaude -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=你的应用名" -storepass:env KP -keypass:env KP
  ```

### 从旧版 App 换过来
新版换了包名和签名，对手机来说是另一个 App，**不会覆盖旧的**，旧 App 里的连接、设置和 SSH 钥匙也带不过来：
1. 装上新版（两个图标会同时存在）。
2. 在新版的 设置 → 本机公钥 里复制公钥，用 `deploy/add_phone_key.sh`（经中转加 `--via`）加到 SSH 服务器。
3. 用新的 `deploy/setup_qr.sh` 生成二维码，在新版里扫码连接。旧二维码在 App 内扫也认。
4. 确认新版能用以后，再卸载旧版，并到 SSH 服务器的 `~/.ssh/authorized_keys` 里删掉旧手机公钥那一行。

