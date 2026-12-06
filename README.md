# Phone Gateway

Phone Gateway 是一个跨平台设备消息推送与远程命令执行项目，采用 **Rust 服务端 + Rust 跨平台客户端核心 + 各系统原生适配层** 的结构。当前包含已经运行的 Rust 网关服务端、可编译的 Rust 客户端核心和 Android Kotlin 客户端；iOS 仅预留目录。Android 已完成主要功能代码与 APK 构建；通用多签名版本已在 Android 15 实机安装，并通过 OMAPI 读取实体 eUICC 配置列表。Android FCM 真实推送、设备注册、Token 更新、本地 eUICC 配置切换，以及一次远程 `/sim list` 执行并通过 Bark 回传结果均已真机验证；完整远程命令矩阵、远程切卡、开机自启和深度休眠仍待验收。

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
│   └── src/
│       ├── message.rs          # 消息协议
│       ├── command.rs          # 命令解析
│       └── security.rs         # HMAC 签名鉴权
└── platforms/
    ├── android/                # Kotlin Android 客户端
    │   ├── app/src/main/kotlin/io/phonegateway/android/
    │   │   ├── CommandExecutor.kt # 本地与远程命令共用的 Android 分发入口
    │   │   ├── core/           # JNI 与本地安全存储
    │   │   ├── push/           # FCM 接收、设备注册与通知
    │   │   ├── transport/      # Gateway HTTP 接口
    │   │   ├── background/     # WorkManager、开机与前台服务
    │   │   ├── sim/            # 电话服务与 OMAPI
    │   │   └── ui/             # 原生设置界面与命令控制台
    │   └── gradlew             # Gradle 工程入口
    └── ios/                    # 空占位
```

## Rust 网关功能（已实现）

网关负责设备注册、设备密钥管理与消息转发。服务端不解析或执行终端命令，不保存消息历史，也不记录设备执行结果。

- **FCM**（Firebase Cloud Messaging，Firebase 云消息推送）：跨平台云推送通道，当前已与 Android 真机联通，发送 data-only（纯数据）消息，包含 `gateway_content_type` 和 `gateway_content`。未来 iOS 可选择经 FCM 转交 APNs，但尚未实现 iOS 客户端。
- **APNs**（Apple Push Notification service，苹果推送通知服务）：向自有 iOS 应用发送通知及自定义数据。
- **Bark**：可选的第三方普通通知渠道，不支持远程命令透传。

每台注册设备获得一个 `pg_` 开头的随机设备密钥。SQLite 数据库仅保存 SHA-256（Secure Hash Algorithm 256-bit，256 位安全散列算法）密钥摘要与推送路由，不保存消息正文。

### HTTP API

| 方法 | 路径 | 功能 |
| --- | --- | --- |
| `POST` | `/devices` | 注册设备，返回设备密钥 |
| `GET` | `/devices/{key}` | 查询设备通道 |
| `PUT` | `/devices/{key}` | 更新设备推送令牌 |
| `DELETE` | `/devices/{key}` | 注销设备 |
| `POST` | `/push` | 使用 `Authorization: Bearer <设备密钥>` 发送消息 |
| `POST` | `/push/{key}` | 在 URL 中提供密钥发送消息（不推荐） |
| `GET` | `/healthz` | 健康检查 |

注册支持 `platform=fcm`、`apns`、`bark`。只有设备注册需要服务端准入凭证 `PHONE_GATEWAY_REGISTRATION_SECRET`；未配置时默认禁止注册，原生推送必须先配置平台凭证。

`/push` 接受 JSON（JavaScript Object Notation，JavaScript 对象表示法）或纯文本，单条 UTF-8 消息最长 **2800 字节**。对于 JSON，`title`、`body`、`type`、`action` 等字段不会被网关解释为可执行命令；客户端自行解析、授权并处理。平台接受推送后返回 `202 Accepted`，不表示手机已经收到或执行成功。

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
| `BARK_BASE_URL` | 可选的 Bark 服务地址 |
| `FCM_SERVICE_ACCOUNT` | Firebase 服务账号 JSON 路径 |
| `APNS_TEAM_ID`、`APNS_KEY_ID`、`APNS_TOPIC`、`APNS_PRIVATE_KEY` | Apple 推送凭证 |
| `APNS_SANDBOX` | Apple 推送开发环境开关 |

面向公网应使用 HTTPS（Hypertext Transfer Protocol Secure，加密超文本传输协议）。设备密钥可用于发送消息和更新、删除对应设备路由，不应写入访问日志。

## Android 客户端（已实现主体代码，部分真机功能待验收）

Android 最低版本为 9（API 28），当前仅打包 ARM64 架构。采用 Kotlin 作为系统适配层，Rust `core/` 负责统一消息语义、斜杠命令解析、时间限制与 HMAC-SHA256（Hash-based Message Authentication Code using Secure Hash Algorithm 256，基于 SHA-256 的消息认证码）签名验证。JNI（Java Native Interface，Java 本地接口）连接 Kotlin 与 Rust。

具备的代码功能：

- FCM（Firebase Cloud Messaging，Firebase 云消息推送）接收 Gateway 发出的纯数据消息，并展示 Android 本地通知。
- 通过现有 Gateway `POST /devices` 注册 Android 设备、`PUT /devices/{key}` 更新 FCM Token；服务器无需任何新增路由。
- 设备注册完成后，可在客户端点「发送端到端测试通知」通过现有 `/push` 向自身发送真实推送，整个流程不导出设备密钥。
- 原生设置界面：HTTPS Gateway 地址、注册准入凭证、加密保存设备密钥和回执投递密钥。
- 后台接收、开机恢复 Token 同步、可选的用户主动开启的前台服务。Android 电池优化和厂商自启动限制不保证完全常驻。
- 通用远程命令鉴权：HMAC 签名、180 秒时间窗口、持久化编号去重和敏感指令独立开关。Rust Core 负责消息解析、命令解析和鉴权；Android 的 `CommandExecutor` 统一分发本地与远程命令。正式构建默认使用独立命令密钥；开发验收可显式启用设备 PG Token 复用模式。不会执行任意 Shell 指令。
- 本地命令控制台、最近操作记录；eUICC 标识在记录中脱敏。界面可查看当前 APK 每个签名者的公开证书指纹，用于诊断和管理卡片授权。
- 本地 SIM 切换通过系统界面确认执行，不依赖远程切卡开关；远程签名命令必须另行获得用户授权。
- SIM 卡槽和当前订阅查询，兼容 eUICC 通过 Android OMAPI（Open Mobile API，开放移动接口）读取配置及发起启用请求；不依赖 9eSIM 官方 App，也没有品牌 Provider 层。

### 构建 Android APK

开发机需要 Android SDK 35、NDK、Java 17+、Rust Android 目标与 `cargo-ndk`。在仓库根目录运行：

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked
make android
# 自行部署者可指定自己的 Firebase 配置，不需要修改仓库文件：
make android FIREBASE_CONFIG=/absolute/path/to/google-services.json
# 受控开发验收时，显式复用设备 PG Token 作为命令 HMAC 密钥：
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

对于允许持卡人管理 ARA-M 的卡片，可以通过卡片支持的授权管理方式添加发行者的自有证书指纹，无需增加额外签名者。若卡片规则不允许修改，且不存在可用的已授权签名材料，则应明确报告授权不足，不保证任意 eUICC 都可管理。手机内「查看应用签名证书」提供当前签名者 SHA-1 和 SHA-256 指纹（公开信息，而不是私钥）。

**注意**：多签名 APK 更适合自行分发；Google Play 对多签名发布有额外限制，不能默认将这一 APK 当作可上架的 Play 版本。

### 配置 Firebase 与 Gateway

要使 FCM 真正工作，需为**自己的 Android 应用**创建 Firebase 项目、注册包名 `io.phonegateway.android`（如更改包名则同时修改 Firebase 应用记录）、使用 `make android FIREBASE_CONFIG=/absolute/path/to/google-services.json` 构建。也可将配置放在 `platforms/android/app/google-services.json` 后使用普通 `make android`。该文件被 Git 忽略，不能提交包含部署者专属设置的配置。FCM 客户端配置参数不是服务端私钥；自行部署者需使用自己的 Firebase 项目，并把具备 FCM 发送权限的服务账号凭证仅放在自己的 PG Server 环境中，严禁打包进 APK 或仓库。服务端仍需由部署者提供相应 Firebase 服务账号，具体见前面的 `FCM_SERVICE_ACCOUNT`。

打开客户端后填写 HTTPS Gateway 地址和注册准入密钥，点击「注册 FCM 设备」；注册凭证不会保存到客户端。注册成功后可点击「发送端到端测试通知」直接通过当前设备密钥向本机发出真实测试推送，无须导出密钥。设备令牌变动后可自动同步路由，或点击手动同步。

### 消息格式

普通通知通过现有 `/push` 发送 JSON 或 `text/plain`：

```json
{"title":"状态通知","body":"网关已正常运行"}
```

远程命令必须使用以下 JSON 格式，并在客户端启用「允许签名的远程命令」：

```json
{
  "type": "command",
  "id": "cmd-unique-0001",
  "timestamp": 1790000000,
  "command": "/sim list",
  "signature": "<64 位十六进制 HMAC-SHA256>"
}
```

`timestamp` 必须是发送时的 Unix 秒级时间戳，与客户端时间偏差不可超过 180 秒。签名消息是 `id + "\n" + timestamp + "\n" + command` 的 UTF-8 字节。默认情况下，HMAC 密钥是 Android 客户端首次使用时在本机生成的 32 字节随机数，可在 App 中复制，仅交给受信任的命令发送者；设备投递 PG Token 与命令签名密钥相互独立。

开发验收时可显式设置 Gradle 属性 `phoneGatewayUseDeviceKeyForCommands=true`，让当前构建使用设备 PG Token 中 64 位十六进制部分作为 HMAC 密钥。这样电脑只需配置 `PG_API_KEY`，即可同时完成 `/push` 投递认证和命令 HMAC 签名，无需单独复制命令密钥。该模式默认关闭，任何持有该设备 PG Token 的人都能发送普通远程命令，**仅用于受控开发验收，不得用于公开发行**。远程 SIM 切换仍必须单独打开客户端的高风险操作开关。

命令执行结果写入客户端本地记录；如果用户配置另一台 Gateway 设备的投递密钥作为「回复设备密钥」，还会使用现有 `POST /push` 将执行结果推送到该设备（例如已注册的 Bark），不需要新增服务端接口。`202 Accepted` 只代表转发受理，不是远端已阅读的确认。

### 从电脑发送消息与远程命令

电脑可以用目标设备的 **PG 设备密钥**向 PG Server 发起消息投递，不需要 FCM Token。例如（先在本机安全设置 `PG_SERVER`、`PG_DEVICE_KEY`，不要把凭证写入脚本或版本库）：

```bash
curl -i "$PG_SERVER/push" \
  -H "Authorization: Bearer $PG_DEVICE_KEY" \
  -H 'Content-Type: application/json' \
  --data '{"title":"电脑测试","body":"来自 PG Server 的消息"}'
```

远程查询或切换 SIM 必须先显式开启「允许签名的远程命令」。默认正式构建还需要独立的 **命令签名密钥**；开发验收构建可按上文显式启用设备密钥复用模式。以下示例使用复用模式，电脑只需设置 `PG_API_KEY`（其值为目标 Android 设备现有 PG Token）：

```bash
python3 - <<'PY' | curl -i "$PG_SERVER/push" \
  -H "Authorization: Bearer $PG_API_KEY" \
  -H 'Content-Type: application/json' --data-binary @-
import hashlib, hmac, json, os, secrets, time
command = '/sim list'
command_id = secrets.token_hex(12)
timestamp = int(time.time())
payload = f'{command_id}\n{timestamp}\n{command}'.encode()
device_key = os.environ['PG_API_KEY']
secret_hex = device_key.removeprefix('pg_')
signature = hmac.new(bytes.fromhex(secret_hex), payload, hashlib.sha256).hexdigest()
print(json.dumps({'type': 'command', 'id': command_id, 'timestamp': timestamp,
                  'command': command, 'signature': signature}))
PY
```

**注意**：`curl` 的 HTTP 202 仅说明 FCM 接受了推送，不是手机执行结果。现有服务端不保存命令执行结果，也不支持在 `curl` 请求里同步返回。现有回执机制须由客户端预先配置另一台已注册 PG 设备的「回复设备密钥」；如需要电脑终端直接等待命令结果，必须额外设计受鉴权保护的异步结果接收机制。对于 SIM 信息，`/sim list` 提供系统卡槽与订阅状态，但 Android 的 `system_embedded` 字段不能可靠识别可拔插 eUICC；`/sim <slot> list` 提供卡内配置的标识、名称和启用状态，不代表具备任意运营商配置的全部详细信息。远程 `/sim <slot> switch` 还必须独立启用高风险授权，实际切卡可能中断蜂窝网络。

目前支持的命令：

```text
/sim list                      # 查询卡槽
/sim <slot> show               # 当前订阅信息
/sim <slot> list               # 读取实体 eUICC 卡内配置
/sim <slot> switch <iccid>     # 请求启用配置，需另外授权
```

`slot` 是从 0 开始的系统物理卡槽编号，`iccid`（Integrated Circuit Card Identifier，集成电路卡标识符）是配置的稳定标识符。实体卡的管理必须得到卡片 ARA-M（Access Rule Application Master，访问规则管理应用）授权：**普通 Android 权限不意味着任意第三方签名都能访问 eUICC 配置**。远程切换可能中断运营商连接；当前实现仅在 eUICC 返回成功时表示卡片已受理，仍需要查询卡片状态与移动网络恢复情况确认最终结果。

### 当前验收边界

- Rust 原生库与 Android Debug APK 已编译成功；通用多重签名 Release APK 也已完成双签名 v2 校验。未编写或运行单元测试。
- **FCM 真机验证通过**：Android 客户端已通过 Google Play 服务获取 FCM Token，向现有 PG Server 注册成功；电脑使用 `PG_API_KEY` 发送普通通知，服务端返回 HTTP 202，Android 通知栏实际出现消息。客户端手动更新 FCM Token 路由也返回成功。
- **SIM 真机已验证**：Android 15 ARM64 实机通过无线 ADB 安装正式包名 `io.phonegateway.android` 的双签名 APK，系统中读取到两个签名证书；应用通过 JNI 调用 Rust 后，使用标准 Android OMAPI 成功执行 `/sim 0 list`，列出卡内五个 eUICC 配置及启用状态，无须依赖其他 eSIM 管理 App。`/sim list` 也已读取两个卡槽及当前运营商订阅；本地切卡与切回均已验证，移动网络恢复正常。远程 `/sim list` 已经通过 FCM 执行并经 Bark 返回结果；本次设备密钥复用构建已安装，但其远程命令验收仍待完成。
- Android 15 真机已验证本地通知展示，以及多签名版前台服务手动开启、返回桌面持续运行和通过 App 开关关闭。开机恢复、深度休眠和锁屏远程推送尚未验收。Android 的休眠、厂商省电策略、用户强制停止均可能限制后台任务。`specialUse` 前台服务类型在上架 Google Play 时需要满足平台政策与用途审核。
