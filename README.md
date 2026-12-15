# Phone Gateway

Phone Gateway 用 Rust 网关投递消息，由 Android 设备接收并执行已授权的命令。iPhone 上的快捷指令按目标设备返回的数据展示 SIM 管理与短信操作，执行结果通过同一网关返回。

## 快速使用

1. 部署下方网关，通过 HTTPS 提供访问。用与服务端匹配的 Firebase 项目构建并安装 Android 应用。
2. 在 Android 输入网关地址和注册凭证，点击「连接设备」。按需授权通知、远程命令和订阅信息读取。「检查连接」向本机发一条推送，收到后首页会更新最近接收时间。
3. 在「后台运行与设备设置」查看接收、开机同步和前台服务。远程切卡需要额外确认，还需要卡片允许当前应用证书访问。按需分别开启「允许远程读取短信」和「允许远程发送短信」，系统询问时授予对应权限。
4. 点击「导出 iOS 快捷指令」，阅读下文的凭据风险并确认后保存文件，通过可信方式传到 iPhone 导入。点击运行即可按实时菜单操作。

**升级到 Android 0.4.0 后，请重新导出并导入快捷指令，停止使用旧版发送短信。** 已经使用 `/commands/{id}` 的网关无需更改接口。本版删除按卡查询短信，旧文件不会自动获得新的号码校验和分页提示。重新导出不会撤销既有命令密钥。若以前将文件交给了不再信任的人，请先重置全部访问凭据，并更新所有发送端。

## 工程结构

```text
phone-gateway/
├── Makefile                    # 通用构建入口（make server / make android）
├── Cargo.toml                  # Rust 工作区（默认构建服务端）
├── Cargo.lock
├── AGENTS.md                   # 仓库开发约束
├── server/                     # Rust 消息网关服务端
│   ├── Cargo.toml
│   ├── .env.example
│   └── src/
├── core/                       # Rust 跨平台客户端核心
│   ├── Cargo.toml
│   ├── protocol/               # 可单独构建的公共命令协议
│   │   ├── wire.json           # 命令字和参数边界
│   │   ├── wire.js             # JavaScript 编码与校验
│   │   └── src/                # Rust 命令编码、解析和参数类型
│   └── src/
│       ├── message.rs          # 请求生成、验证与回执处理
│       ├── envelope.rs         # 敏感命令及回执加密
│       ├── security.rs         # HMAC 签名鉴权
│       └── android.rs          # 仅在 Android 构建的 JNI 入口
└── platforms/
    ├── android/                # Kotlin Android 客户端
    │   ├── app/src/main/kotlin/io/phonegateway/android/
    │   │   ├── CommandExecutor.kt # 本地与远程命令共用的 Android 分发入口
    │   │   ├── core/           # JNI 与本地安全存储
    │   │   ├── push/           # FCM 接收、设备注册与通知
    │   │   ├── transport/      # Gateway HTTP 接口
    │   │   ├── background/     # WorkManager、开机与前台服务
    │   │   ├── telephony/      # 系统卡槽、订阅和 OMAPI 访问
    │   │   ├── sim/            # 卡槽查询、运营商配置与切换
    │   │   ├── sms/            # 系统收件箱与指定订阅发送
    │   │   └── ui/             # 设备首页、连接设置、凭据与诊断
    │   └── gradlew             # Gradle 工程入口
    └── ios/shortcuts/          # iOS 快捷指令源码与模板构建工具
```

## 共享协议

[公共命令协议](core/protocol/README.md) 同时服务于发送端和执行端。设备按模块和动作声明可用能力，例如只支持短信读取就只公布 `sms.list`。协议库可以独立构建，使用 `cargo build --locked -p phone-gateway-protocol`。原生 iOS 或微控制器上的系统适配和加密传输仍需单独实现。

## Rust 网关功能（已实现）

生产者将请求交给 PG Server，消费者通过系统推送接收消息，直接向同一网关回报结果。生产者按原请求编号取回结果。网关负责设备注册、设备密钥管理、消息投递与通用请求/结果关联。服务端不解析或执行终端命令，不保存消息历史；只在内存中短期保留有容量和授权限制的不透明结果。

- **FCM**（Firebase Cloud Messaging，Firebase 云消息推送）：跨平台云推送通道，当前已与 Android 真机联通，发送 data-only（纯数据）消息，包含 `gateway_content_type` 和 `gateway_content`。未来 iOS 可选择经 FCM 转交 APNs，但尚未实现 iOS 客户端。
- **APNs**（Apple Push Notification service，苹果推送通知服务）：向自有 iOS 应用发送通知及自定义数据。

每台注册设备获得两枚独立的随机密钥。`pg_` 设备管理密钥只保存在接收端，`pgs_` 发送 Token 用于投递和查询。SQLite 数据库仅保存 SHA-256（Secure Hash Algorithm 256-bit，256 位安全散列算法）密钥摘要与推送路由，不保存消息正文。

### HTTP API

| 方法 | 路径 | 功能 |
| --- | --- | --- |
| `POST` | `/devices` | 注册设备，返回 `device_key`、`sender_key`、`platform` |
| `POST` | `/devices/rotate` | 使用设备管理密钥和当前注册的完整 `platform`、`token` 更换两枚密钥 |
| `GET` | `/devices` | 查询设备通道 |
| `PUT` | `/devices` | 更新设备推送令牌 |
| `DELETE` | `/devices` | 注销设备 |
| `POST` | `/commands/{id}` | 投递命令并最多等待 15 秒；完成返回 JSON `status=done`，否则返回 `status=pending` |
| `GET` | `/commands/{id}` | 查询未过期的结果，支持 `?wait=15` 等待，默认立即返回，最多等待 15 秒 |
| `POST` | `/commands/{id}/result` | 执行端用自身设备令牌回报 `{ "result": "..." }` |
| `POST` | `/push` | 使用发送 Token 或本机管理密钥发送普通消息 |
| `GET` | `/healthz` | 健康检查 |

注册仅支持 `platform=fcm` 和 `apns`。升级后旧数据库中已停用渠道的记录会保留，不能用于投递或更新路由。只有设备注册需要服务端准入凭证 `PHONE_GATEWAY_REGISTRATION_SECRET`；未配置时默认禁止注册，原生推送必须先配置平台凭证。

`/push` 接受 JSON（JavaScript Object Notation，JavaScript 对象表示法）或纯文本，单条 UTF-8 消息最长 **2800 字节**。对于 JSON，`title`、`body`、`type`、`action` 等字段不会被网关解释为可执行命令；客户端自行解析、授权并处理。平台接受推送后返回 `202 Accepted`，不表示手机已经收到或执行成功。

`/commands` 以请求 ID 关联任务，命令投递和查询使用发送 Token，设备管理和结果回报使用设备管理密钥。原先把密钥放在路径中的 `/devices/{key}` 和 `/push/{key}` 已移除。均通过 `Authorization: Bearer <token>` 传递。服务端只保存结果文本，不识别业务模块；内存最多缓存 512 条、保留 10 分钟，重启后清空，超时不能证明命令未执行。查询和切换均不能自动重发命令。`/push` 仅用于普通消息。网关向 FCM/APNs 附带独立的 `gateway_request_id` 传输字段，客户端要求它与已签名的正文 ID 相同。服务端不解析命令语义。

### 构建与运行服务端

安装 Rust 和 Cargo 后，在仓库根目录运行：

```bash
make server
cp server/.env.example server/.env
# 根据自身环境填写 server/.env，不要提交真实密钥
set -a
. server/.env
set +a
./target/release/phone-gateway
```

`make server` 只调用 Cargo 构建当前主机架构的 Rust 服务端，输出为 `target/release/phone-gateway`。也可直接运行 `cargo build --release --locked -p phone-gateway`。Android 在 `platforms/android/` 使用独立的 Gradle 工程，不参与此构建目标。运行 `make android` 会先交叉编译 Rust ARM64 动态库，再在未配置签名者时构建 Debug APK；设置 `ANDROID_SIGNERS_FILE` 后会构建经过独立签名者配置签名的 Release APK。

用户自行选择服务器、操作系统服务管理、容器或反向代理等部署方式；仓库不提供绑定特定运营者基础设施的部署脚本。跨架构构建时由部署者自行安装 Rust 目标与交叉链接器，并按自己的环境配置 Cargo。

| 服务端环境变量 | 作用 |
| --- | --- |
| `PHONE_GATEWAY_ADDR` | 默认 `127.0.0.1:18180` |
| `PHONE_GATEWAY_DB` | 默认 `~/.local/share/phone-gateway/devices.db` |
| `PHONE_GATEWAY_REGISTRATION_SECRET` | 设备注册准入凭证，至少 24 字符 |
| `PHONE_GATEWAY_TTL_SECONDS` | 推送平台允许缓冲的秒数，默认 60 |
| `FCM_SERVICE_ACCOUNT` | Firebase 服务账号 JSON 路径 |
| `APNS_TEAM_ID`、`APNS_KEY_ID`、`APNS_TOPIC`、`APNS_PRIVATE_KEY` | Apple 推送凭证 |
| `APNS_SANDBOX` | Apple 推送开发环境开关 |

面向公网应使用 HTTPS（Hypertext Transfer Protocol Secure，加密超文本传输协议）。密钥不得写入 URL 或访问日志。轮换如果遇到断网，服务端生效但设备未收到新凭据时需重新注册。

## Android 客户端（已实现主体代码，部分真机功能待验收）

Android 最低版本为 9（API 28），当前仅打包 ARM64 架构。采用 Kotlin 作为系统适配层，Rust `core/` 负责统一消息语义、斜杠命令解析、时间限制与 HMAC-SHA256（Hash-based Message Authentication Code using Secure Hash Algorithm 256，基于 SHA-256 的消息认证码）签名验证。JNI（Java Native Interface，Java 本地接口）连接 Kotlin 与 Rust。

### 运行和诊断

- 首页展示本地就绪状态、最近接收和回报成功时间。就绪只表示配置允许接收命令，不能保证设备始终在线。开机、启动应用、恢复后台接收和 FCM Token 变化时检查推送路由，Token 未变化且无故障时免于重复上传。
- 首页仅显示最近两条活动。「查看全部」保留最近 30 条及时间，可清空记录，防重放编号、待发结果和凭据独立保留。活动详情展示调度、验证和执行耗时，设备设置显示最近一次回执调度、回报耗时。网关响应头 `Server-Timing` 分别给出推送接口耗时 `delivery` 和等待回执耗时 `wait`，单位为毫秒。
- 在「设备设置 → 诊断工具」可同步路由、查看签名证书、执行本地命令。本地切卡须在设备上确认。更换网关时必须重新注册，成功后替换本机凭据，关闭远程命令、远程切卡和远程短信授权。旧网关的注册需由管理者单独处理，原待发结果不会投递到新网关。
- 执行完成后，独立的 WorkManager 任务持久化加密回执，等待 Wi-Fi 或蜂窝网络可用。Android 12 及以上请求加急调度，配额不足时转为普通任务。只有回执可重试，过期停止。过大的结果会返回明确错误。

### 构建 Android APK

开发机需要 Android SDK 35、NDK、Java 17+、Rust Android 目标与 `cargo-ndk`。在仓库根目录运行：

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked
make android
# 自行部署者可指定自己的 Firebase 配置，不需要修改仓库文件：
make android FIREBASE_CONFIG=/absolute/path/to/google-services.json
# 受控开发验收时，显式复用 PG 发送 Token 作为命令 HMAC 密钥：
ANDROID_SIGNERS_FILE=/absolute/path/to/signers.list \
ORG_GRADLE_PROJECT_phoneGatewayUseDeviceKeyForCommands=true make android
```

设置 `FIREBASE_CONFIG` 时，构建脚本只会在本次构建中临时使用指定的配置文件，优先于 App 目录已有的默认配置；构建完成或失败后自动清理临时文件，不覆盖原配置。未指定时仍兼容 `platforms/android/app/google-services.json`。Firebase 配置需要匹配当前 Android 包名，Android 安装实例会在运行时向 FCM 获取自己的 Token，而非在构建时配置 Token。用户自行构建的 APK 还需与自行部署的 PG Server 使用匹配的 Firebase 项目和发送凭证。

Debug APK（Android Package，Android 安装包）生成在：`platforms/android/app/build/outputs/apk/debug/app-debug.apk`。

### 通用多重签名构建与卡片授权

卡片授权和 eSIM 管理协议是两回事：Android OMAPI 访问控制根据 APK 的签名证书（有时也包括包名）核对卡片内 ARA-M（Access Rule Application Master，访问规则管理应用）权限。客户端不维护 SIM 品牌 Provider，不自行绕过卡片权限。

`make android` 支持使用仓库外的签名配置构建 **多签名 Release APK**。先创建私有的签名者列表文件，每行格式为：

```text
/absolute/path/to/owner.jks|release-alias|/absolute/path/to/owner-store-password.txt|/absolute/path/to/owner-key-password.txt
/absolute/path/to/community.jks|community-alias|/absolute/path/to/community-password.txt
```

第四列密钥口令文件可省略；如省略，`apksigner` 使用密钥库口令解锁密钥。签名者列表、密钥库和口令文件**必须保存在仓库外，不要提交到 Git**。第一个签名者应是发行者独立保管的私有签名；其他签名者只添加其授权证书和签名材料均可合法获得的通用社区身份。签名者数量不预设，品牌与具体服务器配置也不写入客户端。

```bash
ANDROID_SIGNERS_FILE=/absolute/path/to/signers.txt make android
```

产物为 `platforms/android/app/build/outputs/apk/release/app-release-signed.apk`。构建脚本会先做 ZIP alignment（ZIP 对齐），随后在**同一次** `apksigner` 调用中使用 APK Signature Scheme v2（APK 第二代签名方案）签署所有签名者，再验证签名者数量；v3 不支持这种多个当前签名者的组合。

Android 将**完整签名者集合**视作应用身份，正式发布后不能随意增删社区签名者，否则通常无法覆盖升级已有安装。已有单签名安装版改为多签名，需要卸载再安装，原应用本地设置会被清除；**SIM 卡内的运营商配置不会因应用卸载而删除**。社区公开签名并非私有身份，不能单独用于可靠的应用更新身份保护；正式发行应保留自己的私有签名。

对于允许持卡人管理 ARA-M 的卡片，可以通过卡片支持的授权管理方式添加发行者的自有证书指纹，无需增加额外签名者。若卡片规则不允许修改，且不存在可用的已授权签名材料，则应明确报告授权不足，不保证任意 eUICC 都可管理。手机内「诊断工具 → 查看签名证书」提供当前签名者 SHA-1 和 SHA-256 指纹（公开信息，而不是私钥）。

**注意**：多签名 APK 更适合自行分发；Google Play 对多签名发布有额外限制，不能默认将这一 APK 当作可上架的 Play 版本。

### 配置 Firebase 与 Gateway

要使 FCM 真正工作，需为**自己的 Android 应用**创建 Firebase 项目、注册包名 `io.phonegateway.android`（如更改包名则同时修改 Firebase 应用记录）、使用 `make android FIREBASE_CONFIG=/absolute/path/to/google-services.json` 构建。也可将配置放在 `platforms/android/app/google-services.json` 后使用普通 `make android`。该文件被 Git 忽略，不能提交包含部署者专属设置的配置。FCM 客户端配置参数不是服务端私钥；自行部署者需使用自己的 Firebase 项目，并把具备 FCM 发送权限的服务账号凭证仅放在自己的 PG Server 环境中，严禁打包进 APK 或仓库。服务端仍需由部署者提供相应 Firebase 服务账号，具体见前面的 `FCM_SERVICE_ACCOUNT`。

### 消息格式

普通通知通过现有 `/push` 发送 JSON 或 `text/plain`：

```json
{"title":"状态通知","body":"网关已正常运行"}
```

远程命令必须使用以下 JSON 格式，并在客户端启用「允许远程命令」：

```json
{
  "type": "command",
  "id": "cmd-unique-0001",
  "timestamp": 1790000000,
  "command": "/sim slots",
  "signature": "<64 位十六进制 HMAC-SHA256>"
}
```

`timestamp` 必须是发送时的 Unix 秒级时间戳，与客户端时间偏差不可超过 180 秒。签名消息是 `id + "\n" + timestamp + "\n" + command` 的 UTF-8 字节。默认情况下，HMAC 密钥是 Android 客户端首次使用时在本机生成的 32 字节随机数，可在 App 中复制，仅交给受信任的命令发送者；PG 发送 Token 与命令签名密钥相互独立。

快捷指令使用独立密钥，签名覆盖的 ID 以 `sc-` 开头。普通命令使用其他前缀，客户端只读取对应的一把密钥。ID 长度为 8～64 个 ASCII 字符，允许字母、数字、点、下划线和连字符。开发验收构建可显式设 `phoneGatewayUseDeviceKeyForCommands=true`，让主命令密钥取自发送 Token 的十六进制部分。此模式默认关闭，任何持有 Token 的人都可以签署设备允许的全部命令，包括短信读取、付费发送和切卡，禁止用于公开发行。开关仍由设备控制。

### 从电脑发送消息与远程命令

电脑可以用目标设备的 **PG 发送 Token** 向 PG Server 发起消息投递，不需要 FCM Token。例如（先在本机安全设置 `PG_SERVER`、`PG_SENDER_KEY`，不要把凭证写入脚本或版本库）：

```bash
curl -i "$PG_SERVER/push" \
  -H "Authorization: Bearer $PG_SENDER_KEY" \
  -H 'Content-Type: application/json' \
  --data '{"title":"电脑测试","body":"来自 PG Server 的消息"}'
```

发送签名命令前，在「管理访问凭据」复制发送 Token 和主命令密钥，分别安全设置为 `PG_SENDER_KEY` 和 `PG_COMMAND_KEY`。以下示例使用默认的独立命令密钥。

```bash
python3 - <<'PYTHON'
import hashlib, hmac, json, os, secrets, time, urllib.request
command = '/capabilities'
request_id = secrets.token_hex(12)
timestamp = int(time.time())
payload = f'{request_id}\n{timestamp}\n{command}'.encode()
signature = hmac.new(bytes.fromhex(os.environ['PG_COMMAND_KEY']), payload, hashlib.sha256).hexdigest()
body = dict(type='command', id=request_id, timestamp=timestamp, command=command, signature=signature)
url = os.environ['PG_SERVER'].rstrip('/') + '/commands/' + request_id
headers = {'Authorization': 'Bearer ' + os.environ['PG_SENDER_KEY'], 'Content-Type': 'application/json'}
print('请求编号', request_id)
with urllib.request.urlopen(urllib.request.Request(url, json.dumps(body).encode(), headers), timeout=45) as r:
    reply = json.load(r)
    print(r.headers.get('Server-Timing'))
if reply['status'] == 'pending':
    with urllib.request.urlopen(urllib.request.Request(url + '?wait=15', headers=headers), timeout=25) as r:
        reply = json.load(r)
print(json.loads(reply['result']) if reply['status'] == 'done' else '结果未知，请按同一编号查询')
PYTHON
```

HTTP 层的 `done` 表示收到设备回执。解析 `result` 中的 JSON 后（加密请求需先解密回执），`outcome=ok` 表示操作已完成或已受理，`outcome=error` 时程序根据 `code` 判断错误类型，界面显示 `message`。超时、网络错误或 `pending` 都不能证明未执行，禁止自动重新发送切卡命令。

SIM 与设备命令

```text
/capabilities                  # 查询模块列表 modules
/sim slots                     # 只查系统卡槽和订阅
/sim slots profiles            # 查询卡槽、当前名称和可读取的卡内配置
/sim <slot> show               # 当前订阅信息
/sim <slot> list               # 读取实体 eUICC 卡内配置
/sim <slot> switch <iccid>     # 请求启用配置，需另外授权
```

选中 SIM 后，快捷指令一次获取卡槽和可读配置。卡槽从 `SIM0` 开始，优先显示当前启用配置的名称，读不到时显示系统订阅名称或状态。点击多配置卡槽后，列表用「· 使用中」标出当前配置，只有同名项才增加区分文字。点击当前配置查看信息，选择其他配置才请求切换。未插卡或不可用的卡槽只提示状态。总览过大或暂时无法读取时，可按卡槽单独请求配置。若单卡列表仍然超限，会返回 `RESULT_TOO_LARGE`，可在目标设备「诊断工具 → 本地命令」中用 `/sim <slot> list` 查看完整列表。

`slot` 是从 0 开始的系统逻辑卡槽编号，`iccid`（Integrated Circuit Card Identifier，集成电路卡标识符）是配置的稳定标识符。实体卡的管理必须得到卡片 ARA-M（Access Rule Application Master，访问规则管理应用）授权：**普通 Android 权限不意味着任意第三方签名都能访问 eUICC 配置**。远程切换可能中断运营商连接；当前实现仅在 eUICC 返回成功时表示卡片已受理，仍需要查询卡片状态与移动网络恢复情况确认最终结果。

### 短信

在 Android 的设备设置中分别授权读取和发送。默认两项都关闭。首页和设置会提示已开启但缺少系统权限的操作，设置中可重新授权。短信功能不需要先执行 SIM 命令，不需要卡片管理授权。切卡后请等蜂窝网络恢复，再在需要时单独查询。收件箱由系统正常接收短信，PG 不监听或自动转发新短信。

| 快捷指令入口 | 本地命令或加密前的内容 | 行为 |
| --- | --- | --- |
| 查询最新一条 | `/sms list 1` | 直接查看系统收件箱中最新的可见短信 |
| 查询最近 __ 条 | `/sms list [count]` | 留空确认显示全部可见短信，最多最近 100 条。也可输入 1～100 的整数，多条用横线分隔 |
| 选择发送卡槽 | `/sms slots` | 展示逻辑卡槽和系统订阅名称，空槽或不可用卡不进入发送流程 |
| 发送短信 | `/sms <slot> send <number> "<正文>"` | 使用指定订阅发送给一位收件人，正文是完整的 JSON 字符串 |

- 只查询系统可见的收件箱，所有卡片合并按接收时间倒序排列，不改变已读状态。选择「查询最新一条」不会打开数量输入框。数量留空并确认可能一次显示较多私人内容，取消则不查询。
- 单页放不下时，快捷指令自动按剩余数量和 `next_cursor` 续查，将各页合并后展示。每页独立加密。成功续页更新同一条读取通知，不重复写入活动记录。等待超时或设备报告错误时，快捷指令会显示已收到的部分内容。若系统网络动作直接中断工作流，已收到的内容可能无法显示。收件箱不足指定数量时显示实际条数。单条短信过长时会提示错误。其他发送端参见[分页规则](core/protocol/README.md#短信分页)。
- SMS 中的 `slot` 是 Android 逻辑卡槽，与界面一致，从 0 开始。还可以使用 `<slot>:<subscription_id>` 检查订阅是否已改变。快捷指令必须取得有效的订阅编号才允许发送，选卡时名称和编号取自同一条系统记录。切卡后若订阅已改变，重新选择即可。发送不会回退到默认卡，也不会改变默认卡。
- 号码为 3～15 位数字，可带前导 `+`。快捷指令在确认前去除号码首尾空白，拒绝内部空格和其他分隔符。正文保留空格、Unicode 和转义换行。当前只提交系统判断无需拆分的短信。发送可能收费，快捷指令在提交前显示卡槽、号码和正文并要求确认。Android 最多等待系统发送回调 12 秒。`sent` 表示系统报告已发送，对方是否收到仍未知。`SEND_UNKNOWN` 或网络超时请先在手机核对，切勿自动重发。
- 全机查询需要 `READ_SMS`，选卡需要 `READ_PHONE_STATE`，发送需要 `SEND_SMS`。系统或安装来源可能限制短信权限。部分验证码可能被 Android 隐藏或延迟显示，空结果只说明当前没有可见短信。参见 [Android 短信权限](https://developer.android.com/reference/android/Manifest.permission#READ_SMS) 和 [Android 验证码保护](https://developer.android.com/about/versions/17/behavior-changes-all)。

#### 加密命令的传输格式

仍使用 `/commands/{id}`。上文的明文命令示例只适用于普通命令。短信命令需在客户端加密，快捷指令自动处理。未加密的远程短信命令会被拒绝。新版快捷指令查询 SIM 卡槽和配置时同样使用加密请求。设备能力和切卡命令继续走原签名格式。

1. 使用独立的 32 字节命令密钥，对 UTF-8 文本 `pg/v1/request` 或 `pg/v1/result` 做 HMAC-SHA256，原始摘要分别作为请求或回执的密钥。
2. 使用 ChaCha20-Poly1305，每次生成新的随机 12 字节 nonce，附加认证数据为请求 ID 的 UTF-8 字节。加密命令文本或业务结果 JSON。传输字符串为 `pg1.` 加上对 `nonce || 密文 || 16 字节认证标签` 的无填充 Base64URL 编码。
3. 将加密后的命令填入 `command`，再按原规则对 ID、时间戳和该字符串签名。返回的 `result` 使用回执密钥及同一请求 ID 验证并解密。认证不通过时停止处理。PG 不需要识别短信或持有命令密钥。

### 导出、撤销和使用快捷指令

**文件包含 PG 发送 Token 和独立的快捷指令命令密钥。** 生成时会将整个文件交给第三方 Shortcuty 签名，Apple 也可能接收副本。持有文件者可投递、查询结果和执行已授权命令，不能更新或删除设备路由，也不能代设备回报结果。请仅在信任这些服务时确认上传，妥善保管文件。通过「管理访问凭据」撤销会停用所有已导出的快捷指令命令密钥，发送 Token 仍能投递和查询。泄露时请在「管理访问凭据」重置全部访问凭据，并更新所有发送端。

**命令凭据拥有相同的操作权限。** 持有快捷指令的人能执行接收端现在及今后开放的所有命令，包括读取私人短信、付费发短信和切换 SIM。关闭开关会阻止后续操作，重新开启后所有仍有效的命令凭据都能使用。重新导出和调整开关不会撤销旧密钥。签名服务能接触文件内的密钥，持有者可解密对应的加密回执。

首页通过 `/capabilities` 动态显示 SIM、SMS 等可用模块。SMS 子菜单在本地生成，只有发送时才读卡槽。SIM 选择卡槽后优先使用本次查询已返回的配置。每个请求只投递一次，收到 `pending` 时按原编号等待一次。详见[快捷指令源码与联调说明](platforms/ios/shortcuts/README.md)。

### 验证范围

- Android 0.4.0 双签名 Release 已覆盖安装在 Android 15 真机。392 动作模板经应用导出、在线签名后，在 Revyl iOS 27.0 模拟器原生导入并连接真实网关和 Android。已验证能力菜单、短信选卡、带空格号码拦截、国际格式号码、发送确认后取消、最近三条短信查询和数量超限提示。未向运营商提交短信，尚未在实体 iPhone 上验收此版。
- 0.4.0 早期 384 动作模板在同一链路验证了 SIM 查询、最新一条和最近三条短信查询，但会误拒合法号码。使用过此版的用户需从修复版重新导出。
- 此前的分页版曾用虚构数据离线验证 JavaScript 与 Rust 之间的分页及加密回执。
- 此前的 519 动作版已在 iPhone 和 Android 真机上完成收件箱查询、发送确认和取消。Android 模拟器验证了发送回调，未向真实运营商发送短信。
- Android 0.3.0 双签名 Release 与 ARM64 网关已构建，Android 15 真机覆盖安装、启动、设备凭据轮换、旧密钥失效、本机推送检查和活动记录显示已验证。网关同步返回、延迟回执和请求隔离已在本地隔离环境验证。
- 0.3.0 快捷指令模板通过编译、虚构凭据文件签名、Revyl iOS 27.0 模拟器导入及运行。隔离网关验证了三级动态菜单、按原 ID 等待、模拟切换回执、业务错误、未支持模块和配置页取消。真实 SIM 切换、断网回执恢复、重启和深度休眠场景仍待验证。
- 早期版本已验证 Android 真机读取卡槽、读取获授权卡片配置及本地切卡。当前版本未对真实 SIM 执行切换。设备是否能后台接收仍受系统省电策略、厂商设置和强制停止影响。
