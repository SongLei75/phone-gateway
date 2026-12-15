# PG 公共命令协议

同一台设备可以发送命令，也可以执行命令。传输、硬件访问和界面分别由适配器提供。网关只处理投递和请求关联。文本编码统一为 UTF-8，命令长度上限为 1024 字节，数字使用十进制。

## 复用方式

- Rust 的 `phone-gateway-protocol` 是 `no_std + alloc` 库。`Command::encode()` 生成命令文本，`parse()` 将文本解析为同一个 `Command` 枚举。`Command::requires_encryption()` 指明必须加密的命令。该库不依赖 JNI、系统电话服务、网络或加密实现。
- 具备标准库和相应加密支持的 Rust 客户端可以直接使用 `phone-gateway-core`。发送端调用 `message::signed_command` 和 `message::open_result`，执行端调用 `message::parse_incoming` 和 `message::seal_result`。明文请求的结果按 JSON 读取，加密请求只接受认证成功的加密结果。
- [wire.json](wire.json) 定义命令字和边界。Rust 构建时生成常量，快捷指令编译时嵌入同一份定义及 [wire.js](wire.js)。其他语言可依照本文实现。传输字段、签名、防重放和加密格式见[工程说明](../../README.md#消息格式)。只有实现命令语法的设备仍需适配安全传输和设备能力。

## 能力发现

`/capabilities` 返回当前可以使用的模块。模块用 `id` 标识，`name` 用于展示，`actions` 只声明实际支持且当前可用的操作。只支持读短信的设备可以只返回以下内容。

```json
{"outcome":"ok","modules":[{"id":"sms","name":"SMS","actions":["list"]}]}
```

发送端按模块和动作选择可用入口。执行端在执行时重新检查能力和授权。不支持的操作返回 `UNSUPPORTED`，参数错误返回 `INVALID_ARGUMENTS`，没有授权返回 `PERMISSION_DENIED`。成功结果带 `outcome=ok`，失败结果带 `outcome=error`、供程序判断的 `code` 和供用户阅读的 `message`。结果超限返回 `RESULT_TOO_LARGE`，不会截断配置或短信。

| 模块与动作 | 命令 | 结果 |
| --- | --- | --- |
| sim · slots | `/sim slots` | `slots` 包含从 0 开始的逻辑卡槽号、状态和可用的订阅信息 |
| sim · overview | `/sim slots profiles` | 卡槽信息附带可读的名称和配置，根字段 `can_switch` 表示当前能否切换 |
| sim · show | `/sim <slot> show` | 单个卡槽的订阅信息 |
| sim · list | `/sim <slot> list` | `slot`、`profiles`、`can_switch`。配置的 `id` 为 ICCID 字符串，`name` 为展示名，`status` 为 `active` 或 `inactive` |
| sim · switch | `/sim <slot> switch <iccid>` | 回报实际可确认的受理或启用状态 |
| sms · list | `/sms list [count [cursor]]` | `messages` 及可选的 `next_cursor` |
| sms · slots | `/sms slots` | `slots` 中每项给出 `slot`、`state`、`name`、`can_send` 和可用时的 `subscription_id` |
| sms · send | `/sms <slot>[:<subscription_id>] send <number> "<body>"` | 一位收件人，号码为 3～15 位数字，可带前导 `+`，正文为 JSON 字符串。不得自动重发 |

SIM 卡槽范围为 0～4294967295，SMS 卡槽为 0～65535，订阅编号为 0～2147483647，均只接受十进制数字。设备还须检查实际卡槽是否存在。传入订阅编号时必须核对所选卡槽的当前订阅。无法核对或订阅改变时停止，禁止回退到其他卡。传输 SMS 命令和结果必须加密。

## 短信分页

省略 `count` 表示请求最多 100 条。显式指定时范围为 1～100。执行端按接收时间从新到旧返回可见收件箱内容，同一时间的记录需要稳定排序。每条包含 `address`、`received_at`（Unix 毫秒）、`body`，无法确定的 `slot` 和 `subscription_id` 可为空。

一页放不下本次所需的全部记录时，执行端返回能容纳的完整记录和 `next_cursor`。游标由执行端生成，由 1～64 个 ASCII 字母、数字、点、下划线或连字符组成。发送端不解释游标内部格式。例如请求 30 条，首批返回 12 条和游标 `p2`，下一次发送 `/sms list 18 p2`。每页使用新 ID 和签名，同一页的 pending 等待只使用原 ID。

没有下一页或已达到请求数即结束。空页不得附带续查游标。单条超出可传输大小时明确返回 `RESULT_TOO_LARGE`。每次续查必须向更旧记录推进，无需在网关保存收件箱或分页会话。
