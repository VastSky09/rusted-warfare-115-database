# 铁锈战争 PC 1.15 Agent 接口 0.2.0

这里提供公开资料库的单位操作索引、本地宿主、HTTP 接口契约和 Python SDK。客户端需要 Python 3.10 以上版本及标准库，宿主还需要 JDK 21 和使用者自备的原版游戏。已在 Windows 上通过原版离线测试。

| 想做什么 | 从这里开始 |
|---|---|
| 离线查看单位可以有哪些原版操作 | [`catalog.json`](catalog.json)，以 `objectId` 对接 [`data/units.csv`](../data/units.csv) |
| 用自备原版运行一次接入测试 | [下面的启动步骤](#启动原版本地宿主) |
| 了解请求格式和实际限制 | [HTTP 接口说明](PROTOCOL.md)及 [JSON Schema 0.2.0](agent-api-0.2.0.json) |
| 从 Python 接入已经启动的宿主 | [`client.py`](client.py) |
| 检查操作索引中的引用 | `python agent-api/check_catalog.py` |
| 检查客户端请求、兼容和重试行为 | `python -m unittest discover -s agent-api -p test_client.py -v` |
| 检查宿主隔离目录和协议解析 | `python -m unittest discover -s agent-api/host -p test_host.py -v`，需要 JDK |

## 离线查单位

操作索引覆盖公开目录的 91 个对象、99 个研究状态、61 项操作定义和 945 条适用记录。单位类型、价格、科技来源及战斗属性继续查原有数据表。

通过 `objects[].nativeType` 找到 `objectId`，再查同一对象的 `bindings`，以 `abilityId` 对接 `abilities`。`bindings` 保留原版入口种类、作用域内的原生键、状态、证据等级、限制及相关公开科技边。`observation` 的 `true`、`false`、`unknown` 均指研究时的观察上下文。每条记录的 `assessment` 描述是否仍需运行时判断或记录场景中观察到了限制。一个动作可有多条状态或条件不同的记录。

`packet:*` 与 `queue_cancel_modifier` 等原生入口记录用于理解游戏能力。运行时的 `actorId` 来自 `/v1/observe`，`actionId` 来自当前单位的 `/v1/units/{actorId}/actions`。例如离线记录可以查到原版运输装载和守卫，但这版 HTTP 普通命令尚未提供对应入口。

## 启动原版本地宿主

准备 Windows 版 PC 1.15 安装目录。目录需要同时含有 `game-lib.jar`、`assets/`、`libs/` 和 `res/`。宿主会校验原版 JAR 的 SHA-256，将运行依赖复制到系统临时目录中的独立工作目录，并通过 JVM 内存插桩观察原生执行。确保 `java`、`javac` 和 `jar` 都来自 JDK 21，并可在终端运行。

下载本仓库。在仓库根目录打开 PowerShell，把下列示例路径换成你的游戏安装目录：

```powershell
python agent-api/host/launcher.py --game-root 'D:\Games\Rusted Warfare' --smoke
```

自测会启动离线原版引擎，通过 HTTP 读取己方单位及动态动作，然后向建造者发送移动命令。它会核对原生执行记录和坐标变化，最后关闭宿主。看到 `"smoke": "PASS"` 即表示本机这一流程通过。用 `--work-dir` 可指定仓库目录之外一个尚不存在的路径，自测记录和运行日志留在这一目录。

手动连接时，先在 PowerShell 生成一次性的本机令牌，再去掉 `--smoke` 启动宿主：

```powershell
$env:B05_TOKEN = python -c 'import secrets; print(secrets.token_urlsafe(32))'
python agent-api/host/launcher.py --game-root 'D:\Games\Rusted Warfare'
```

宿主会打印本机 URL。另一个终端中的客户端需要将该 URL 设置为 `B05_URL`，并使用此次启动的同一 `B05_TOKEN`。运行期间，宿主只接受本机回环连接。宿主面向可信脚本的离线开发与测试，尚未用于正式比赛验收。

## 连接宿主

在 `agent-api` 目录运行客户端代码，或把 `client.py` 复制到自己的项目。由宿主向各客户端分别提供 `B05_URL` 和该玩家的 `B05_TOKEN` 两个环境变量。客户端通过版本头请求 0.2.0，查询当前对局和可见的原版动作：

```python
from client import Client

api = Client.from_environment()
world = api.world()
observation = api.observe()
if world.status == 200 and observation.status == 200:
    print(world.data["apiVersion"], world.data.get("features", []))
    for unit in observation.data["ownedUnits"]:
        reply = api.actions(unit["id"])
        if reply.status == 200:
            print(unit["type"], reply.data.get("actions", []))
```

普通移动、停止、建造、维修、攻击姿态、指定目标攻击及攻击移动走 `/v1/commands`。生产、升级、取消以及其他通过 `supported` 检查的原生菜单动作走 `/v1/actions`，部分技能需要地图坐标。执行会受到当前单位、状态、资源、地形和合法目标约束。查询 `/v1/requests/{requestId}` 获取逐主体执行证据；收到 HTTP 200 或 202 后，实际效果仍可能需要等待或无法确认。

游戏安装需由使用者自行准备。此仓库发布原创接入程序和整理后的研究数据，适用[仓库许可](../LICENSE.md)。
