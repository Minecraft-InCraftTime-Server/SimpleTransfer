# SimpleTransfer

面向 Velocity 的 Minecraft Java 版线路切换插件。玩家可以通过命令选择入口，也可以根据域名、地理位置、运营商、UUID 或历史偏好自动分配线路。

> **线路切换是客户端重连，不是后端服务器传送。** 插件调用 Minecraft Transfer 协议，将目标域名和端口发送给客户端。目标地址必须能被玩家直接访问；背包、坐标、会话和小地图是否保留取决于后端及跨服数据同步，插件不提供这些保证。

## 横向动画展示

每张动画演示一个功能。它们是工作流程示意，不是客户端测速或到达确认；动画中的域名与数据为示例。

### 选择线路

查看有权限的入口，再使用线路命令切换；客户端收到目标地址后重新连接。

![选择线路：查看线路、选择电信入口、发送 Transfer 并由客户端重连](docs/assets/choose-route.gif)

### 规则匹配

地理位置、运营商、域名、UUID 和历史条件可以组合，按顺序找到第一个匹配规则即停止。

![规则匹配：玩家上下文依次检查规则，电信与无历史条件命中 DX](docs/assets/rule-matching.gif)

### 后端 IP 隔离

玩家连接公开代理，代理再连接受保护的后端；防火墙只允许可信代理访问后端。**隐藏的是后端地址，不是 Transfer 的目标代理 IP**，也不是插件自带防 DDoS 功能。

![后端 IP 隔离：玩家只能经公网代理进入，绕过代理的直接连接被防火墙拒绝](docs/assets/backend-isolation.gif)

### 延迟监控

积累当前连接的延迟样本，持续高延迟时给出提醒和可点击的线路建议；不把运营商建议当作真实候选线路测速。

![延迟监控：采样窗口检测持续高延迟，向电信玩家建议可尝试的线路](docs/assets/latency-monitoring.gif)

### 历史偏好

本机 H2 记录玩家提交的线路选择，下次普通入口登录可读取偏好，再经过统一转移校验。

![历史偏好：UUID 对应的 DX 选择保存到本机 H2，下次登录读取](docs/assets/history-memory.gif)

### 兼容与防循环

校验客户端版本与线路权限，识别 Transfer 握手，跳过同目标或重复请求，避免入口之间反复跳转。

![兼容与防循环：支持的客户端可切换，旧版本、Transfer 入站和相同目标分别得到保护](docs/assets/transfer-guards.gif)

### 安全热重载

先解析、校验，再发布完整配置快照。错误配置不会清空已有线路；重载后监控间隔及命令同步更新。

![安全热重载：合法配置发布新快照，不合法配置被拒绝，仍使用原有效快照](docs/assets/safe-reload.gif)

### 路由诊断

使用 /st check [玩家] 预览首条匹配规则、历史候选和校验结果。只读诊断，不执行切换或写入偏好。

![路由诊断：管理员检查 Alex 的上下文与候选 DX，玩家仍留在原 BGP 入口](docs/assets/route-diagnostics.gif)

### 像素风启动名称

Velocity 加载完成后显示像素字形的 SimpleTransfer 名称和就绪信息，不刷屏、不持续播放；启动日志中的版本来自插件元数据。

![像素风启动名称：Velocity 初始化后输出 SIMPLE TRANSFER 像素字和版本信息](docs/assets/startup-banner.gif)

## 环境与安装

- 默认编译基线：Velocity **3.5.1**、Java **21**；同时针对 Velocity **4.2.0 API** 验证构建，运行 4.2.0 需要 Java 25。
- 线路切换需要 Minecraft Java 版 **1.20.5+**（协议 766+）。低版本仍可正常进入默认后端，但不会收到 Transfer 请求。Floodgate 玩家绕过本插件的登录路由与延迟采样。
- GeoIP 使用 ip2region 2.7.0 对应的 IPv4 数据库。IPv6 或数据库不可用时，域名、UUID 和历史规则仍可使用；不会把未知位置当作海外。

将构建产物放入 Velocity 的 plugins/ 目录，重启后编辑 plugins/simpletransfer/ 中的 config.conf 和 rules.conf。示例域名必须替换为自己的真实入口。

若目标也是 Velocity，在**目标代理**的 velocity.toml 中启用：

~~~toml
[advanced]
accepts-transfers = true
~~~

配置各入口的认证、转发密钥及后端数据同步。Transfer 会把目标地址暴露给客户端，不能用于隐藏目标代理 IP 或保证防 DDoS；后端隔离应使用防火墙及 Velocity 安全转发。

## 快速配置

config.conf 使用 HOCON。所有权限组内的线路名必须全局唯一，使用小写字母、数字、下划线或连字符；不要使用 st、transfer、simpletransfer 等保留名称。

~~~hocon
settings {
  ping_threshold = 150
  check_interval = 30
  ping_monitor_enabled = true
  welcome_message_enabled = true
  startup_banner_enabled = true
  rules_enabled = true
  rules_file = "rules.conf"
  min_protocol_version = 766
  transfer_timeout_protection {
    enabled = true
    fallback_server = "default.bgp"
    timeout = 4000
    failure_memory_duration = 300
  }
}

permission_groups {
  default {
    permission = ""
    servers {
      bgp {
        host = "bgp.example.com"
        port = 25565
        display_name = "BGP"
        description = "默认入口"
      }
      dx {
        host = "dx.example.com"
        port = 25565
        display_name = "电信"
        description = "电信入口"
      }
    }
  }
  vip {
    permission = "simpletransfer.group.vip"
    servers {
      vip {
        host = "vip.example.com"
        port = 25565
        display_name = "VIP"
        description = "VIP 专属入口"
      }
    }
  }
}
~~~

线路权限同时用于命令、自动规则、历史偏好和管理员发起的在线转移；管理员权限不自动赋予目标玩家 VIP 线路权限。已被其他插件占用的线路命令不会覆盖注册，可用 /st transfer 由管理员操作。

rules.conf 的根节点必须是 rules 数组，而不是裸数组：

~~~hocon
rules = [
  {
    enabled = true
    name = "电信用户首选入口"
    conditions {
      isp = "电信"
      has_history = false
    }
    action { transfer = "dx" }
  },
  {
    enabled = true
    name = "拒绝错误域名"
    conditions { hostname = "!play.example.com|bgp.example.com|dx.example.com|vip.example.com" }
    action { reject = "请使用正确的服务器域名" }
  }
]
~~~

- 支持 country、province、isp、hostname、uuid、has_history；条件之间为 AND，第一个匹配规则决定动作。
- 字符串条件支持 | 分隔的 OR，以及 ! 开头的整体否定。未知地理位置不会匹配地理条件，包括否定条件。
- hostname 不区分大小写；未写端口时按 25565 匹配。匹配的是客户端虚拟主机，不保证等于 DNS/SRV 解析后的目标。
- uuid 支持字符串、| 分隔字符串或字符串数组；has_history 必须是布尔值。
- 动作三选一：transfer = "线路名"、reject = "纯文本拒绝理由"、skip = true。skip 终止本轮规则及历史自动转移。
- 没有匹配规则时使用历史偏好；历史线路被删除时可使用 fallback_server。纯域名 reject 不需要地理位置查询结果。
- 自动转移会检查客户端、权限、目标地址、冷却时间和 Transfer 握手，避免入口之间反复跳转；客户端通过 Transfer 到达目标后，不再二次自动路由。

## 命令与权限

主命令是 /simpletransfer，别名为 /st 和 /transfer。

| 命令 | 用途 | 权限 |
| --- | --- | --- |
| /st help | 查看帮助 | 所有人 |
| /st list | 查看有权限的线路 | 所有人 |
| /<线路名> | 手动切换线路，例如 /dx | 该线路权限组 |
| /st ping | 当前延迟及历史统计 | 玩家 |
| /st enable、/st disable | 开关本机上的个人监控及欢迎消息 | 玩家 |
| /st reload [all&#124;config&#124;rules] | 安全热重载，默认 all | simpletransfer.admin |
| /st rules | 查看规则 | simpletransfer.admin |
| /st check [玩家] | 预览首条匹配规则、历史候选与转移校验，不发送 Transfer | simpletransfer.admin |
| /st status <玩家> | 查看在线玩家状态 | simpletransfer.admin |
| /st transfer <玩家名或UUID> <线路> | 在线转移，或更新离线玩家偏好 | simpletransfer.admin |

控制台可使用管理员命令。离线玩家可以直接指定 UUID；按名称修改需要数据库中已有该名称记录。

## 监控、重载与数据

- check_interval 控制采样间隔（秒），ping_threshold 控制警告阈值（毫秒）；重载配置后调度立即采用新间隔。
- 登录后等待 10 秒再采样，保留最近 20 个有效样本，至少 15 个样本才判断警告，警告冷却 120 秒。默认 30 秒采样通常需要数分钟积累样本。
- 提示的是**当前玩家到代理**的延迟，不是每条候选线路的实测延迟。运营商推荐是启发式建议，无法保证候选线路更快；海外玩家及 hy 线路不自动警告。
- warning_message 支持 {ping} 替换，作为纯文本提示发送；不开启额外的 MiniMessage 或传统颜色代码解析。
- 登录及数据库后台队列有容量限制；登录处理异常或队列满时提示重试，不绕过 reject 规则。
- 重载先解析并校验完整配置，再替换不可变快照；语法错误、重复线路、无效端口、错误规则或不存在的备用线路会保留旧配置并报告失败。启用的 transfer 规则必须指向已配置线路。
- H2 playerdata.mv.db 保存 UUID、线路偏好、最近用户名。记录的是提交的选择，不是目标代理确认到达；多个代理的本地数据库、消息和监控开关不会自动同步。
- 个人监控开关在同一进程中保留，使用有界缓存，最长闲置 30 天；插件重启或缓存淘汰后恢复默认。历史偏好持久保存于 H2。
- 首次启动会下载与 2.7.0 兼容的 IPv4 xdb，使用连接/读取超时、大小限制及临时文件验证。已有不兼容数据库时请备份后更换，插件不会静默覆盖它。

### 超时保护的边界

transfer_timeout_protection.timeout 是**源代理等待客户端离开**的请求锁超时；超时会释放转移锁并暂记失败线路。它不能检测客户端离开后，是否成功连上另一台代理，也无法把已经断开的玩家拉回。

fallback_server 用于历史线路失效的兜底，仍需通过权限和防循环检查。后端踢出交由 Velocity 自身处理；插件不再用虚拟后端或“发送 Transfer 后立即 Disconnect”的方式假装完成跨代理故障切换。Velocity 的后端连接超时和尝试顺序应在 velocity.toml 配置。

## 构建与验证

Java 21、Maven 3.9+：

~~~shell
mvn -B -ntp clean verify
~~~

产物：target/simpletransfer-1.7.jar，已包含重定位后的 H2 与 ip2region；不要部署 original- 开头的 JAR。Velocity、Adventure、Configurate 由代理提供，不重复打包。

使用 Java 25 验证最新稳定 API：

~~~shell
mvn -B -ntp -Dvelocity.version=4.2.0 clean verify
~~~

仓库目前没有持久化测试用例，Maven 的成功结果不等于真实客户端转移验证。上线前请检查旧客户端、VIP 权限、取消转移、已在目标入口、错误配置重载和两台代理之间的重连。

### 动画维护

动画为本仓库生成的横向 GIF，不依赖外部图片服务。字体和尺寸统一；GitHub README 支持直接播放，未播放时也有替代文字。

需要 Python 3.10+、Pillow 和中文字体（Windows 自动使用微软雅黑，Linux 优先 Noto Sans CJK）：

~~~shell
python -m pip install Pillow
python scripts/render_readme_animations.py
python scripts/render_readme_animations.py --only startup-banner
~~~

可用 --font / --font-bold 指定其他中文字体。生成文件位于 docs/assets/，渲染脚本仅用于文档维护，不是插件运行依赖。

### 提示与启动日志

欢迎提示压缩为三行，包含当前入口、监控状态与可点击的操作按钮；延迟警告最多推荐三条有权限的线路。错误信息使用中文并提供下一步，不在校验前假装转移成功。设置 startup_banner_enabled = false 可关闭启动像素横幅。

## API 核对与后续方向

2026-10-06 核对 PaperMC 官方发布列表：最新稳定版为 4.2.0（构建 30，2026-09-14），4.2.1-SNAPSHOT 是开发版。默认保留 Java 21 / Velocity 3.5.1 构建基线，不为检查新 API 而强制升级整网 Java；4.2.0 API 构建使用 Java 25 验证。

本次使用 EventTask 等待登录路由、HandshakeIntent.TRANSFER 防重路由、PreTransferEvent 观察取消/改写，以及插件归属的 Scheduler 任务；不做代理端 DNS 解析，目标域名留给客户端解析。

参考：[官方发布 API](https://fill.papermc.io/v3/projects/velocity)、[Velocity 4.2.0 构建](https://fill.papermc.io/v3/projects/velocity/versions/4.2.0/builds/latest)、[官方事件说明](https://docs.papermc.io/velocity/dev/event-api/)、[Transfer API 实现](https://github.com/PaperMC/Velocity/blob/dev/4.0.0/proxy/src/main/java/com/velocitypowered/proxy/connection/client/ConnectedPlayer.java)、[ip2region 2.7.0 数据](https://github.com/lionsoul2014/ip2region/tree/v2.7.0/data)。

已补齐必要的安全重载、统一权限与转移校验、可取消的转移锁，以及无副作用的 /st check。可按实际部署需要再增加：

- **跨代理偏好/防循环共享**：共享存储或带签名的客户端 Cookie，需明确可信代理范围及数据生命周期。
- **真实候选线路质量检测**：客户端测量或安全的探测代理；当前不把源代理到目标的 TCP 延迟冒充玩家体验。
- **IPv6 GeoIP**：升级 ip2region 引擎和数据库格式后再启用，避免用旧引擎读取新版数据。

不为这些尚未定义部署需求的功能引入额外依赖或后台服务。

## 代码结构

SimpleTransfer 只负责生命周期；PlayerConnectionListener 负责事件；TransferService 是唯一的转移入口；PlayerLoginMiddleware 负责登录决策；ConfigManager / RulesLoader 分离配置快照与规则解析；PlayerMessages、PingMonitor、PlayerLatencyMonitor 分别负责欢迎提示、调度、延迟分析。重复的会话转发层和未使用的 PermissionGroup 已移除。

## 许可证

[LICENSE](LICENSE)
