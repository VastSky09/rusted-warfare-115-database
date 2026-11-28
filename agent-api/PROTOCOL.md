# 本地 Agent HTTP 协议 0.2.0

每个请求发送 `Authorization: Bearer <player-token>`。启用 0.2.0 需发送 `X-Agent-Api-Version: 0.2.0`，未指定时服务使用 0.1.0。读取 `GET /v1/world` 的 `apiVersion`、`features` 和 `worldEpoch` 确认当前能力及会话。HTTP 使用字面地址 `127.0.0.1`，操作请求使用 UTF-8 JSON、`Content-Type: application/json` 和 `Content-Length`，正文最大 65536 字节。

| 请求 | 内容 |
|---|---|
| `GET /v1/world` | 版本、特性、玩家、世界和当前帧 |
| `GET /v1/map` | 地图边界、资源点。建筑放置和寻路仍由原版判定 |
| `GET /v1/observe` | 己方对象、余额、当前可见的敌方、盟友和中立对象 |
| `GET /v1/units/{actorId}/actions` | 当前己方单位的可见动作、可用性、锁定、费用、参数及入口支持 |
| `GET /v1/schema` | 协商版本的 JSON Schema |
| `POST /v1/commands` | 普通命令，支持主体列表 |
| `POST /v1/actions` | 当前单位的菜单动作及原生取消 |
| `GET /v1/requests/{requestId}` | 当前玩家的请求及执行证据 |

所有游戏对象 ID 使用十进制字符串。每项操作带 `worldEpoch` 和 `requestId`，后者按 `[A-Za-z0-9._-]{1,96}` 选择。同一世界和玩家内，重放同一请求会返回其现有结果，同一个 ID 配不同内容则返回冲突。连接超时后用同一请求字节重试或查询。因资源或状态被拒绝后，可以重新查询并用新 ID 提交新的操作意图。

## 普通命令

`POST /v1/commands` 需要 `subjects` 数组和 `kind`。队列默认 `queuePolicy: "replace"`。支持追加的操作用 `"append"`。

| `kind` | 所需字段 | 队列 |
|---|---|---|
| `move` | `point` | replace、append |
| `stop` | 无额外字段 | replace |
| `build` | `point`、`buildType`，可选 `tech`，默认 1 | replace、append |
| `repair` | `targetId` | replace、append |
| `set_attack_mode` | `stance`，例如 `holdFire` | replace |
| `attack` | 当前合法可见的敌对 `targetId`，宿主需有 `ordinary_attack` | replace、append |
| `attack_move` | `point`，宿主需有 `ordinary_attack_move` | replace、append |

```json
{"worldEpoch":"由宿主返回","requestId":"move-001","subjects":["315","316"],"kind":"move","point":{"x":1300,"y":900},"queuePolicy":"append"}
```

## 菜单动作

`POST /v1/actions` 需要 `actorId` 和该单位当前菜单的 `actionId`。定点动作使用 `point`。取消时使用 `cancel: true`，同时检查发现结果的 `playerCancel`。当前菜单动作入口只接受空的或省略的 `targetId`。普通 `attack`、`repair` 仍接受它们各自的对象目标。发现项标注 `commandRoute: "build"` 时，按该项的类型和科技信息走普通 `build`。

```json
{"worldEpoch":"由宿主返回","requestId":"produce-001","actorId":"315","actionId":"从当前动作列表取得","cancel":false}
```

`supported` 表示这版宿主提供对应入口，`available` 表示查询时的原版条件，`locked` 和 `playerCancel` 各有独立含义。以当前动作的费用向量及其 `known` 字段为准。对局对象与动作 ID 均可能随状态变化，静态资料库用于规划和查询。

## 查看执行结果

200 可能对应已向引擎提交，202 可能仍在等待引擎或仅是传输等待期届满。查询请求可查看引擎提交、原版分派、任务、队列与效果证据。只有 `result: "effect_confirmed"` 及对应证据能确认该项有界效果。攻击任务和位移可以观察，通用的伤害、击杀和胜负请求归因尚未提供。能力发现、请求接纳和效果确认需要分别处理。

本机宿主适合可信脚本实验。保持绑定回环地址，令牌通过各客户端自己的环境传递。连到关闭或发生世代变化的世界时，应重新建立会话。幂等作用域是本次世界和玩家，跨重启的持久执行恢复未定义。
