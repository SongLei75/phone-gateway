# Phone Gateway

Phone Gateway 是一个跨平台设备消息推送与远程命令执行项目，采用 **Rust 服务端 + Rust 跨平台客户端核心 + 各系统原生适配层** 的结构。目前已提交的工程包含 Rust 网关服务端与跨平台客户端核心骨架；Android 和 iOS 平台客户端将按后续开发进度加入。

## 工程结构

```text
phone-gateway/
├── Makefile                    # 通用构建入口（make server）
├── Cargo.toml                  # Rust 工作区（默认构建服务端）
├── Cargo.lock
├── AGENTS.md                   # 仓库开发约束
├── server/                     # Rust 消息网关服务端
│   ├── Cargo.toml
│   ├── .env.example
│   └── src/
└── core/                       # Rust 跨平台客户端核心（待实现）
    ├── Cargo.toml
    └── src/
        ├── message.rs          # 消息协议
        ├── command.rs          # 命令分发
        └── security.rs         # 命令安全验证
```

## Rust 网关功能（已实现）

网关负责设备注册、设备密钥管理与消息转发。服务端不解析或执行终端命令，不保存消息历史，也不记录设备执行结果。

- **FCM**（Firebase Cloud Messaging，Firebase 云消息推送）：面向 Android 应用，发送 data-only（纯数据）消息，包含 `gateway_content_type` 和 `gateway_content`。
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

`make server` 只调用 Cargo 构建当前主机架构的 Rust 服务端，输出为 `target/release/phone-gateway`。也可直接运行 `cargo build --release --locked -p phone-gateway`。Android 在 `platforms/android/` 使用独立的 Gradle 工程，不参与此构建目标。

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

## Android 客户端（规划中，尚未实现）

计划接收 FCM 推送、展示通知、支持开机恢复与可配置的后台运行，并通过通用指令框架扩展系统能力。SIM 模块的目标命令包括：

```text
/sim list
/sim <slot> list
/sim <slot> switch <profile-id>
```

卡槽及当前订阅通过 Android 电话服务读取；兼容的可拔插 eUICC 配置通过 OMAPI（Open Mobile API，开放移动接口）管理，并受卡片访问权限约束。Rust `core/` 负责与平台无关的协议、命令及安全逻辑；Kotlin 负责系统适配、推送和界面。二者尚未进行 JNI（Java Native Interface，Java 本地接口）集成。

**当前提交版本尚未包含 Android 或 iOS 客户端实现。** Android 端在独立开发中；完成并提交后再同步更新本节与对应的 Make 构建目标。
