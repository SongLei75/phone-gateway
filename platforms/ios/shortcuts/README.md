# PG iOS 快捷指令（Android 客户端一键导出）

此目录保存 **跨平台通用命令发送** 的 Shortcuts 模板源码，非 PG Server 代码。用户无须在 iPhone 安装 a-Shell、手动填写凭证或配置额外配对流程。

## 用户操作

1. Android PG 客户端注册设备，启用后台远程命令。切卡仍需 Android 端显式开启高风险切换权限和具备卡片访问授权。
2. 如需短信功能，先在 Android 的设备设置中分别授权读取或发送，再阅读第三方签名的凭证暴露提示并导出已签名快捷指令，通过可信方式导入 iPhone。
3. 快捷指令每次运行用 `/capabilities` 获取动态一级菜单。选择 SIM 时根据 `overview` 或 `slots` 能力查询可读配置或基础卡槽。选择 SMS 只打开本地子菜单。
4. 卡槽使用协议中的零基编号。SIM 菜单优先显示使用中的配置名，短信菜单显示系统订阅名称。点多配置卡槽可在本机展开「点击切换指定卡片」，只给当前项加「· 使用中」。已启用项显示订阅信息，未启用项在允许切换时才发出请求。读卡失败或回执过大时，可单独读卡内配置。
5. SMS 下「查询最新一条」直接查系统收件箱，「查询最近 __ 条」打开原生文本输入框，标题为「默认全部短信，最多 100 条」。留空确认最多查 100 条，输入时只接受 1～100 的整数，取消立即停止。多条之间有分隔线。「发送短信」才获取全部卡槽。未插卡或不能发送的卡槽只提示状态。选有效卡槽后输入号码和正文，确认前不提交。号码只接受可选的前导 + 和 3～15 位数字。续页等待超时或收到错误时展示已获取的短信，系统网络动作直接中止工作流时无法保证展示。
6. PG Server 优先在原请求中返回结果，仅收到 `pending` 时才按同一 ID 查询一次；**不自动重发切卡或短信发送命令**。设备端可能只确认 eUICC 接受请求，蜂窝网络恢复尚需自行确认。

## 命令与回执

- `POST /commands/{id}` 用现有带 HMAC 的 JSON 命令发送，网关最多等待 15 秒；`GET /commands/{id}` 读取暂存结果；Android 通过 `POST /commands/{id}/result` 回报。
- 服务端只管理请求与响应关联，不解释业务。读取结果需要本设备的发送 Token，结果仅短期缓存在内存。
- iOS 端调用相同请求流程实现多层动态菜单，回执由 PG Server 返回。命令及字段见[仓库 README](../../../README.md#短信)。
- `sc-` 前缀是已签名请求编号的一部分，选择独立的快捷指令密钥。收到 `done` 后解析 `result`。短信和 SIM 查询的请求及结果使用 `pg1.` 加密格式，本地网页验证并解密后再解析 JSON。必填 `outcome` 为 `ok` 时读取菜单字段或切换 `message`，为 `error` 时显示 `message` 并结束。收到 `pending` 时仅发一次 `GET /commands/{id}?wait=15`，不再逐次等待两秒查询。HTTP 连接中断时不能保证快捷指令继续执行。
- 此前 339 动作模板已用 Cherri v2.4.0 编译并完成虚构凭据签名及输入摘要核对。已在 Revyl iOS 27.0 模拟器从 Safari 下载并通过“文件”打开，以快捷指令编辑器的运行按钮执行。
- 旧 330 动作多级菜单已在 Revyl 的 iOS 27.0 模拟器中使用隔离网关和模拟 Android 返回完成验证：能力、卡槽、配置三级菜单，模拟切换请求及回执显示、三层取消、已启用配置与未插卡提示均通过。iPhone 27.2 与真实 PG 设备交互尚待用户验收；旧 Debug-11 与 PG-Control-13 仅证明此前单命令链路可用。

### 菜单与授权

- 模块返回 `id`、`name` 和 `actions`，客户端只映射已知动作。所有有效的命令凭据都跟随设备当前开关。启用读信、发送或切卡后，既有文件持有者也能够使用。调整开关或重新导出不会撤销旧密钥。只有在信任签名服务时才上传。
- 卡片展示名不作为操作目标。SIM 配置通过 ICCID 区分，重名时只给冲突项附加区分文字。SMS 发送使用卡槽和本次选择时的订阅编号，缺少有效编号时禁用发送，提交时再次核对。不要缓存上次运行的卡片状态。
- 正常切卡含三次 POST（能力、卡槽及配置、切换）。查最新一条两次，发短信三次。查询多条时按加密回执容量自动续查。每轮只有 `pending` 才增加一次 GET。不要为展开本地页面再查询网关。

- 在 Revyl 上，短命令能签名，较长的 Base64 回执却曾导致网页输出为空。将网页插入点改为允许换行的 JavaScript 模板字面量后，长回执可正常解密。插入的内容只能是 Base64。HTML 需明确 UTF-8，否则脚本中的非 ASCII 文本会乱码。Cherri 2.4.0 的号码正则匹配动作曾多弹一次输入框。当前用 replaceText 和单引号原始字符串在确认前校验，避免把正则量词的大括号解析成变量。将带固定前缀的合法号码替换成非空的 `valid` 标记后显式比较，避免空文本误判。号码与 Base64 正文用点号隔开，签名脚本和 Rust 分别校验。
- `chacha20poly1305.min.js` 是随模板离线打包的 @noble/ciphers 2.5.0 选定导出，保留 MIT 许可。更新时在临时目录中用 esbuild 0.25.12 将 `export { chacha20poly1305 } from "@noble/ciphers/chacha.js";` 作为标准输入，以 `--bundle --minify --format=iife --global-name=PGCrypto --target=safari16` 编译，并在文件开头保留包版本和完整许可。日常编译模板无需 npm。

## 实现边界与安全

- Android 打包经过 Cherri 编译的无凭证 XML plist 模板和本地 HTML/JavaScript。导出时只填入当前设备实际的网关 URL、PG 发送 Token、独立命令签名密钥，管理密钥不会写入文件。
- 字典字段读取必须使用字符串插值，例如 `@requestId = "{@parsed['id']}"`。Cherri v2.4.0 直接赋值 `@parsed['id']` 会生成属性读取（`WFPropertyVariableAggrandizement`），不能正确读取 JSON 字典的键；插值则生成字典键读取（`WFDictionaryValueVariableAggrandizement`）。先检查签名页面必填的本地 `outcome`，仅在值为 `ok` 时读取 `id`、`timestamp`、`signature` 等字段。该状态不放进 HTTP 请求。不要将可选的 `error` 字段先转换成文本再用「有任何值」判断：成功结果没有该键，iOS 的空值转换却可能误入错误分支。脚本返回错误时，在发出网络请求前显示提示并退出。
- HTML/JavaScript 源码直接以普通文本写入快捷指令的文本动作，由 Android 导出器对 HTML 做 XML 转义后替换模板变量。此前 iOS 调试中，先 Base64 解码 HTML 再使用「获取文本」会把多信息文本转换为空字符串，后续生成的空网页也就没有命令 ID、时间戳或签名；已去除该解码转换步骤。Debug-11 已通过 iPhone 真机端到端验证。
- 导出的快捷指令利用苹果内置的「获取网页内容」加载 `data:text/html` 页，并使用其中的本地 JavaScript 计算命令签名和处理短信加密。为降低 iOS CFNetwork 对 `data:` URL 的兼容风险，命令先经 Base64 编码插入 HTML 内容，再生成完整 Base64 网页 URL；不再拼接 URL 的 `#` 片段，并显式经过苹果「URL」动作。命令的 `id`、Unix 秒级时间戳、命令正文及签名符合 `core/src/security.rs` 所定义的协议。**Debug-11 已在 iOS 真机验证本地签名网页、JSON 发送与 Android 远程执行。**
- iOS 快捷指令通过原生 `jsonRequest` 以 `WFHTTPBodyType=JSON` 发送命令对象，时间戳明确标记为数值类型。直接引用解析后字典的 `id`、`timestamp`、`command` 和 `signature` 字段，而不是把网页输出作为文件正文发送。此前 iOS 调试显示 PG Server 返回 `message size must be 1..2800 bytes`，对应旧版 File 请求正文可能为空或超出大小上限；Debug-11 已在 iPhone 真机复测通过。
- 旧 `/push` 正常返回 HTTP 202，无正文；新交互模板改用 `/commands/{id}`，检查 JSON 中的 `status=done` 并解析 `result`，否则按同一 ID 查询，超时提示结果未知。不能把 eUICC 卡片受理命令等同于移动网络已经恢复。
- 仅导出时会调用第三方 `https://sign.shortcuty.app/api/v1/sign`，使用 `multipart/form-data` 的 `file` 文件字段上传工作流，检查返回的 `AEA1` 签名容器和可选的输入 SHA-256 摘要。该接口文档也支持原始 `application/octet-stream` 二进制提交，但本轮这种方式出现 HTTP 500，表单提交实际成功；不能据此认定二进制格式已被官方废弃。后续 iPhone 执行命令时仅访问用户配置的 PG Server。
- **风险**：在线签名服务会收到完整的个性化快捷指令，包含 PG 发送 Token 和独立的命令签名密钥。Apple 在分享/导入验证中也可能接收副本。持有文件者能够控制目标客户端已授权的命令。用户导出时必须明确同意，文件不可公开分享。独立密钥可以被 Android 撤销，但 PG 发送 Token 仍保留投递和查询权限，撤销快捷指令密钥不等于撤销 PG 发送 Token。
- `.shortcut` 文件含敏感凭证，不能作为通用 GitHub Release 文件上传。源代码和打包进 APK 的模板中没有任何个人凭证。
- Server 只管理路由、投递、请求关联和结果访问权限；只有目标 PG Client 才验证命令签名并执行，尚不支持的操作必须由客户端明确拒绝。

## 开发经验与排障手册（2026-12-07）

本节记录 Debug-4～17、PG-Control-12～21 和最终 330 动作版的实际教训，供下一次修改本目录的快捷指令时直接查阅。**应区分三类证据**：Cherri/Apple/Revyl 官方文档或上游问题单、我们在指定环境实际复现的行为、尚未验证的推测。不要将“编译成功”“AEA1 已签名”“模拟器通过”“iPhone 真机通过”混为一谈。

### 1. Cherri 典型问题：现象、影响、正确处理

| 问题与对应阶段 | 原因/当时的实现动机 | 错误与功能影响 | 处理方式与证据 |
| --- | --- | --- | --- |
| **字典键被编译成对象属性**（Debug-7、PG-Control-12） | 直接赋值 `@id = @parsed['id']` 写起来最直观；但 Cherri v2.4.0 对部分表达式生成了 `WFPropertyVariableAggrandizement`，不是 `WFDictionaryValueVariableAggrandizement` | JSON 实际有 `id`、`timestamp` 等键，iOS 却读到空值，导致“请求 ID 缺失”、签名/发送失败，或“有任何值”条件误判 | 对确定的字典键采用经验证的 `@id = "{@parsed['id']}"`，检查生成 plist 的 `Aggrandizements`。这是 [Cherri Issue #208](https://github.com/electrikmilk/cherri/issues/208) 报告的同类上游缺陷；在新版本修复前仍应检查产物。 |
| **循环项/嵌套 Repeat 作用域异常**（Debug-15～17、PG-Control-20） | 为减少动作数，曾直接读取 `Repeat Item`、`@feature['name']` / `@module.dictionary` | `modules` 数组存在，但菜单出现空白；PG-Control-20 的 `moduleName/moduleId` 为空，后续“设置字典值”出现 `No Key Provided`，`unsupported` 只是内部标记而非有效键 | 外层命令循环中不依赖隐式 Repeat Item；单独维护从 **1** 开始的索引，用 `getListItem(@modules, @index)` 取项，再强制按 Dictionary（词典）读取明确键。此为本项目复现的解决方案，不能断言所有 iOS/Cherri 嵌套循环都有该 Bug。参见 [Cherri Control Flow](https://cherrilang.org/language/control-flow.html)、[Apple 重复操作](https://support.apple.com/en-ie/guide/shortcuts/apdc11deb2c1/ios)。 |
| **动态字典菜单选择后丢失命令**（PG-Control-20～21） | 采用“显示名称 → 内部命令”的字典，界面名称与命令分离，设计上很简洁；但动态 `getValue(@menu, @chosenLabel)` 与字典写回的动作/类型在运行时不稳定 | 三级菜单可显示，点某个未启用配置后，一度直接返回，无法确认是否发送 `/sim 0 switch` | 最终 **330 动作**改为平行的 `labels` 和 `commands` 两个有序列表，按选择项索引取命令，取消项两边同时追加。参见下方代码和 [Cherri 基础动作](https://cherrilang.org/language/standard/basic.html)。 |
| **条件比较/强制类型**（Debug-14～17） | `getValue()` 返回泛型 `variable`，却直接与文本比较 | Cherri 编译期出现 `Invalid type for conditional`；不同类型的魔法变量在 iOS 中也可能判断异常 | 对要比较的值显式进行 `.text`、`getText()` 或经过实测的文本插值。维护者在 [Issue #222](https://github.com/electrikmilk/cherri/issues/222) 中将强制类型视为预期用法，**不应一概归咎于未修复 Bug**。 |
| **字面量 `{` 被当作插值开头**（Debug-14） | 曾用 `if @resultText beginsWith "{"` 快速判断是不是 JSON | 编译出的 `WFConditionalActionString` 为空，收到有效 JSON 仍误报“PG 查询未完成” | 移除无必要的前缀检查，直接使用 `getDictionary` 解析并校验必需字段。若以后需要匹配花括号，先检查 Cherri 的字符串转义与实际编译参数。 |
| **HTML/Base64 转换后变空**（Debug-4～11） | 为了在 Shortcuts 中执行 HMAC-SHA256（基于 SHA-256 的消息认证码）脚本，先 Base64 解码 HTML，再使用「获取文本」 | Debug-5 的原始 Base64 有 5484 字符，后续文本却长 0；网页也无法产生命令 ID/时间戳/签名。曾出现 `kCFErrorDomainCFNetwork -10` | 将自包含 HTML/JavaScript 原文放进文本动作，Android 个性化时进行 XML 转义；命令编码后注入网页模板，再 Base64 编码整个 `data:text/html` 页面，经显式 URL 动作加载。Debug-6/11 已证实网页脚本本身可以正常执行。 |
| **JSON POST 变成文件正文/数字变字符串**（Debug-11） | 尝试直接把签名网页输出当请求正文发送，且默认依赖编译器推断时间戳类型 | 网关出现 `message size must be 1..2800 bytes`；请求可能为空或不满足结构/大小约束 | 采用 `jsonRequest` 及 `WFHTTPBodyType=JSON`，固定 `type/id/timestamp/command/signature` 五字段，编译后将 `timestamp` 的 `WFItemType` 设为数字 `3`、其他设为文本 `0`。不通过删验证来绕过类型错误。 |
| **可选 `error` 字段误判**（PG-Control-12/13） | 为了在命令签名网页报错时尽早退出，先将不存在的 `error` 字段转文本再用 `if @problem` | 成功 JSON 没有 `error`，但类型转换后可能误入“PG 命令无效”分支 | 不用缺失的可选字段控制正常流程；检查必需的 ID、时间戳和签名，缺失时安全退出。 |
| **签名成功不等于快捷指令可运行** | 有效的 plist 或 `AEA1` 文件头容易让人以为已兼容 | 还可能出现 iOS 导入失败、Samba 缓存旧文件、系统权限问题、实际动作值为空 | 分开记录“plist 结构检查 → 签名返回 → Apple 原生导入 → 真正点击执行 → 网关收到命令 → UI 显示结果”的每一步。 |

### 2. 未来写 Cherri 的约束

1. **只对已知固定键进行字典读取。** [Cherri 基础动作文档](https://cherrilang.org/language/standard/basic.html) 将 `getValue(dictionary, key)` 说明为常量键用途。注意它文档推荐的方括号写法仍须考虑 Issue #208 在不同表达式中的编译差异；不要仅凭源码语法正确就判断底层动作正确。
2. **列表迭代优先显式索引，索引从 1 开始。** 主循环上限由编译器根据最大条数生成，包含能力查询、短信子菜单及每批至少一条的最坏情况。结果完整时立即退出。对这种嵌套结构，使用 `count(..., "Items")`、`getListItem(list, index)`、自定义 `repeatField(item.dictionary, "key")`，避免未经确认的 `Repeat Item` 或把原本就是字典的项重复转词典。
3. **菜单文字与业务命令解耦，但不要使用动态词典键。** `chooseFromList(@labels)` 返回的是所选可见项；通过对应索引取 `commands` 中的内部命令。每次追加显示项时必须同步追加命令，包含 `取消 → stop`、本地页面 `page`、本地提示 `notice`、模块入口 `module`，而不是在菜单中显示命令或 ICCID（Integrated Circuit Card Identifier，集成电路卡识别码）。
4. **明确数据类型。** 对条件判断用文本值；对 HTTP JSON 的数字字段用数字类型；不要依赖 `getDictionary`、`getText`、网页结果和魔法变量的隐式类型转换。
5. **少做没有必要的“格式探测”。** JSON 本身交给词典解析；不要用带 `{` 的前缀比较等脆弱操作判断有效性，也不要将“请求发出”当“Android 已执行”。只轮询同一请求 ID，超时不自动重发高风险命令。
6. **协议边界不变。** Android 返回 `modules/slots/profiles/messages` 业务 JSON；iOS 生成界面、映射选择和签名请求；PG Server 负责传递与结果关联。不为了处理 iOS 菜单而修改 Android 业务 JSON。
7. **修改后的实际判定标准是生成的 Apple 动作。** 对可能受编译器影响的地方检查 `WFWorkflowActions`、`Aggrandizements`、`WFHTTPBodyType`、`WFItemType`；Cherri 升级后重新检查，不机械假设所有旧 Bug 仍在或已消失。

共享的 `choose.cherri` 使用显式索引从平行的 `labels`、`commands` 中取值。`menu.js` 仅为当前执行构造本地页面。设备返回的字段只能作为业务数据，不能把设备返回的文本直接解释为可执行命令。续查只接受有效游标并在本地构造剩余条数的查询。一级菜单只取显示名称，选中后才读取对应模块的 ID 和动作列表。新增模块时，在 `select-module.cherri` 里声明入口，在对应模块中构造菜单和操作，在 `bridge.js` 选择渲染器。保留唯一一份投递、等待及错误处理代码。

### 3. 本地编译、检查、个性化与签名

仓库源码和构建关系：

| 文件 | 职责 |
| --- | --- |
| `../../../core/protocol/wire.json`、`wire.js` | 与其他端共享命令字、参数边界、编码及校验 |
| `pg.cherri.in` | 工作流主循环，区分本地页面、请求和结果 |
| `transport.cherri`、`choose.cherri` | 共享 HTTP 投递与等待、列表选择和取消 |
| `modules.cherri`、`select-module.cherri` | 模块列表与所选模块的能力分发 |
| `sms-menu.cherri`、`sms-input.cherri` | 短信子菜单、输入和发送确认 |
| `hmac.js`、`bridge.js` | 签名与加解密、脚本输入输出和模块分发 |
| `menu.js`、`sim.js`、`sms.js` | 通用菜单及卡槽标签、SIM 与 SMS 独立渲染 |
| `compile-template.py` | 开发期用 Cherri `--skip-sign` 编译，检查重要 Apple 动作结构，再写出无凭证资源 |
| `../../android/app/src/main/assets/pg-control.plist` | Android APK 中打包的**无凭证** XML plist 工作流模板 |
| `../../android/app/src/main/assets/pg-control.html` | Android APK 中打包的**无凭证**签名网页 |
| Android `transport/ShortcutExporter.kt` | 运行时注入用户实际网关及密钥，显示风险确认后调用签名服务；此步骤不在 Cherri 编译器中完成 |

开发期编译入口（在仓库根目录）：

~~~bash
python3 platforms/ios/shortcuts/compile-template.py --cherri /path/to/cherri
~~~

以完整工作流的实际运行路径衡量改动，静态动作数量不等同于执行耗时。编译脚本现已检查：唯一一个 JSON POST 动作及五个字段；时间戳数值类型；嵌套列表索引与词典强制转换；`labels/commands` 的映射结构；占位符恰好各一处。改源码后先执行这个最小静态检查，再考虑打开模拟器。

签名服务使用 [Shortcuty 的官方 V1 API](https://github.com/Shortcuty/Signing-Server-API-Documentation)，推荐在临时工作目录对**仅包含虚构凭证**的测试文件使用：

~~~bash
curl --fail --show-error --silent \
  --form 'file=@PG-Control-Fixture-unsigned.shortcut;filename=PG-Control-Fixture.shortcut' \
  --output PG-Control-Fixture.shortcut \
  'https://sign.shortcuty.app/api/v1/sign'
~~~

- `multipart/form-data`（多部分表单）中名为 `file` 的文件字段在此次测试中可用；官方同时列有 `application/octet-stream`（原始二进制流）格式。我们实测后者一度返回 HTTP 500，**不能推断官方已不支持**。
- 比对输入文件的 SHA-256（256 位安全散列摘要）与服务端可用的 `X-Shortcut-Input-SHA256`，检查签名容器 `AEA1`；但这仍然不能替代 Apple 原生导入。
- **严禁把真实 PG 发送 Token 或命令签名密钥用于公共测试链接、上传到代码仓库或测试报告。** Android 正式导出包含个人凭证，必须经用户在 App 内确认第三方签名风险；调试时使用随机且无权访问生产 PG 的假密钥。
- 正式 Android 导出使用上述 multipart 格式，但不得将测试隧道、虚构密钥或个人路径写入源码。测试产物与生产个性化导出文件不能混用。

### 4. Revyl 云端 iOS 模拟器：本次最有效的实测流程

**目的**：保留当前完整工作流中的请求签名、四阶段查询、菜单选择和回执显示；只把 Android/PG 实际服务替换成返回**同结构**数据的隔离模拟网关。不能另写一个简化 JavaScript 菜单来冒充 Apple Shortcuts 的行为验证。

**省免费额度的正确顺序：先离线准备，再打开一台设备，最后及时停止。**

1. **先核对账号与余额**：`revyl auth status --json`、`revyl billing status --json`、`revyl device list --json`。网页“CLI approved”不等于终端已授权；CLI 应显示已登录。设备版本以当次实际可用目录及设备系统信息为准，不根据宣传文案猜测。
2. **在 Linux 本机准备完整测试文件**：编译无凭证模板，注入仅用于隔离网关的临时 URL、虚构发送令牌和虚构签名密钥，再送第三方签名。测试数据优先取自 Android 真实**只读**响应的字段结构与类型，例如 `/capabilities`、`/sim slots`、`/sim 0 list`；但配置标识与密钥可以使用虚构值。与正式源码保持一致，除必要的临时诊断提示外不删除动作、不跳过发送逻辑。
3. **准备临时公网 HTTPS 分发与模拟回包**：把签名文件通过 HTTPS 提供下载，确保 GET 返回实际 `.shortcut` 文件及 `Content-Type: application/octet-stream`，最好带 `Content-Disposition: attachment`。模拟网关对 `POST /commands/{id}` 校验 HMAC 和时间戳，按真实协议返回 `status=done` 与 JSON 编码的 `result`（包含必填 `outcome`，切换和错误带 `message`）；`/sim ... switch` 只能返回模拟结果，绝不能连接真实 OPPO。
4. **开机前做网络预检**：从公网下载签名文件，对比 SHA-256；实际向模拟网关发送签名正确的 `/capabilities`、`/sim slots`、`/sim 0 list` 和模拟 `switch`，逐一确认请求被接收、结果能读回。隧道必须覆盖整场测试，不能设置比设备会话还短的自动超时。
5. **只启动一台已知可工作的设备**：这次反复验证成功的组合是 **iPhone 18 Pro Max / iOS 27.0**。iPhone Duo / iOS 27.1 曾在文件导入环节受阻；这不证明 27.1 的快捷指令动作不兼容。优先尝试与目标真机更接近的版本，但若文件导入不支持，应明确记录限制并改用已验证设备，不能伪称相同版本测试。
6. **在设备上原生导入**：在 Safari 打开 `.shortcut` HTTPS 地址 → 确认 **Download** → 打开系统 **Files（文件）** → **Downloads（下载）** → 点击文件 → 在 Apple Shortcuts 中点击 **Add Shortcut（添加快捷指令）**。本次 iOS 27.0 走通的是这条路径；`revyl device download-file` 曾连文本文件也失败，不能假设它始终能把文件放在 Files 可见位置。
7. **实际运行 Shortcuts，单步处理权限**：从“所有快捷指令”或编辑器的原生 ▶ 运行按钮启动；先处理 Apple 的 Web Content 权限和临时模拟网关域名权限。通过 Revyl 的 `device hierarchy`（访问性界面层级）、`device tap`、`device report`、模拟网关日志确认阶段。自动化代理可能误入 Settings 或重复运行，应以明确的单步点击取代模糊的长指令；**不需要每一步截图**，界面层级缺少信息时才按需截图。
8. **一轮测试集中验收并关机**：三级菜单与状态、选项映射、模拟 `/sim 0 switch` 到达、结果在 iOS 上显示、三层取消、已启用配置与未插卡分支。每条观察同时记录 UI 状态和网关日志，尤其区分“选择后立即退出”和“网络请求/回执稍后到达”。测试结束显式停止设备，复查活跃会话数与余额，清理本次临时服务器、隧道和虚构凭证。

CLI 常用命令示意（`SESSION_ID` 与 `TEST_URL` 为从当前操作实际获取的值，不能照抄历史会话 ID）：

~~~bash
revyl billing status --json
revyl device list --json

revyl device start \
  --platform ios \
  --device-model "iPhone 18 Pro Max" \
  --os-version "iOS 27.0" \
  --computer=none --session-profile none \
  --no-open --timeout 300 --json

revyl device navigate --session-id "$SESSION_ID" \
  --url "$TEST_URL/PG-Control-Fixture.shortcut"
revyl device hierarchy --session-id "$SESSION_ID" --json
revyl device tap --session-id "$SESSION_ID" --target "SIM / eSIM"
revyl device report --session-id "$SESSION_ID" --json

revyl device stop --session-id "$SESSION_ID"
revyl device list --json
revyl billing status --json
~~~

注意：Revyl 的电脑/浏览器托管能力和独立设备可能有不同的计划限制；`--computer=none` 是本次 Free 账户实际使用的独立模拟器路径。**不要为了导入文件擅自创建需要付费的 macOS 电脑。** 具体参数与免费用量以 [Revyl CLI 官方手册](https://docs.revyl.com/reference/cli) 及当前账户显示为准。

### 5. 失败时按层定位，不要盲目重开模拟器

| 实际现象 | 首先检查 | 不应采取的错误做法 |
| --- | --- | --- |
| Cherri 编译通过但菜单空白、字段空值 | plist 中 `Aggrandizements`、循环项类型、`getListItem` 索引和 `getvalueforkey` 输入 | 直接改 Android 返回字段来迎合 iOS 空值 |
| `No Key Provided` / `unsupported` | 是否将空键传给 `setValue`，是否把内部命令标记错当字典键 | 删除空键检查后宣称修好 |
| 第三层选中后直接返回 | `labels/commands` 是否一一对应；同一时间段的模拟网关是否已经收到 switch；回执是否稍后显示 | 仅看点击后瞬间的界面就判断“命令没有发出” |
| `PG 等待超时` 或 HTTP 502/429 | 先检查模拟网关本机健康、隧道外网连通和 POST 签名请求；隧道是否被超时器杀掉 | 把临时网络断链解释成 iOS 版本 Bug |
| 签名返回 HTTP 500 | 官方当前请求格式、`file` 表单字段、签名服务状态/速率限制、输入文件合法性 | 直接断言原始二进制上传已经不支持，或反复开机试 |
| iOS 下载/导入失败 | Safari 下载确认、Files 中实际位置、文件名/大小/哈希、模拟器型号；Samba 缓存旧文件 | 只检查 `AEA1` 文件头就称 Apple 导入通过 |
| 自动测试突然进入 Settings | 系统权限提示与 Revyl 代理的具体操作记录，改成短的单步动作 | 让代理在 Settings 里任意探索，持续消耗分钟 |
| 切换请求已发却没有结果 | 服务端 `status`、同一请求 ID 的轮询、iOS 结果显示及设备侧回报 | 重新发送切换命令；可能导致重复执行 |

### 6. 已验证与未验证的边界

- **0.4.0 / 392 动作模板**。Android 15 真机导出并完成签名，通过 Revyl 会话专用的 localhost 隧道交给 Safari，在 iOS 27.0 模拟器从“文件”导入。真实网关与 Android 通过能力查询、短信选卡、国际格式号码、正文展示和付费确认后取消。带空格的号码会在输入正文前被拒绝。查询数量 101 会在本地提示 1～100 的限制，查询最近 3 条可见 3 个时间戳和 2 条分隔线。未执行真实发送。

- **0.4.0 / 384 动作模板**。Revyl iOS 27.0 原生导入后与真实 Android 设备联调。能力、SIM 配置、空槽、最新一条和最近三条短信查询成功。用“有任何值”判断正则替换后的空文本会误拒合法号码，超出上限的数量也曾误报超时。请用新版替换该模板。

- **此前分页版模板**。已编译无凭据模板，以虚构数据在本机联调 JavaScript 和 Rust。100 条短信分 9 批返回，合并后有 99 条分隔线。尚未验证这版工作流在 Apple 端的签名、导入及真机交互。下述历史版本的验证结果不适用于新菜单。

- **历史 519 动作模板**。从 Debug APK 提取模板，使用虚构凭据核对 Shortcuty 签名和输入摘要。Revyl iOS 27.0 通过 Safari 下载、文件导入、原生运行。用隔离网关和本机 Rust JNI 验证双卡选第二张卡、号码与正文输入、确认后一次模拟发送、回执显示、单卡跳过选择、按卡最近五条及一次同 ID GET。SIM 卡槽与配置列表可打开，取消后无切卡请求。开发过程中 516 动作模板也已验证全机最新一条。后续 iPhone 与 Android 真机验证过查询和发送确认、取消，未进行实际付费发送。

- **0.3.0 / 339 动作**。使用正式 APK 内的模板、虚构发送 Token 和独立命令密钥。Revyl iOS 27.0 模拟器按上述流程导入。隔离网关核对 HMAC 和请求时间，返回两个模块、两个卡槽和两个配置。实际点击 SIM、已就绪卡槽和未启用配置后，模拟网关收到一次切换请求，iOS 显示模拟成功。另行验证了未支持模块、错误提示和配置页取消，取消后无切换请求。卡槽或配置查询返回 `pending` 时仅收到一次同 ID 的 `GET ?wait=15`。
- **延迟观察**。Revyl 编辑器中，三次选择到隔离网关收到下一条 POST 的间隔约为 4.83、4.41、4.54 秒。另一次选择卡槽到 POST 约 5.05 秒，同一网关立即回 `pending` 后约 0.58 秒收到 GET。前者使用模拟器操作报告和网关两个时钟，含快捷指令动作、网页和测试网络开销，不能直接归因于某一部分。后者为网关同一时钟的两次收包间隔。该模拟流程没有经过 FCM 或 Android。

- **旧 Debug-11 / PG-Control-13**：已在 iPhone 旧单命令链路上验证 HTML 签名、JSON 发送和 Android 远程执行。
- **PG-Control-20**：iPhone 真机出现嵌套循环项为空、`No Key Provided`；后续 PG-Control-21 通过索引读取改善菜单，但尚未彻底解决动态字典命令映射。
- **历史 330 动作版本**：在 Revyl **iOS 27.0** 模拟器中，完整正式动作链 + 隔离模拟网关通过：`/capabilities` → `/sim slots` → `/sim 0 list` → 模拟 `/sim 0 switch`，iOS 确实显示模拟回执；三级取消、已启用配置、未插卡提示亦通过。Android 导出器采用 `multipart/form-data`，OPPO 已安装包含新版模板的应用。
- **仍待验收**：iPhone **iOS 27.2** 导入与执行、实际 PG 设备交互和物理 eSIM 切换后网络恢复。**不能从 27.0 模拟器成功推导 27.2 必然兼容。** 真实网络中结果未知时不能自动重发高风险命令。
- 当前目录是工程源文件/开发手册，不保存任何用户专属的会话 URL、设备令牌、私有域名、SSH 别名或固定临时隧道地址。

### 官方与上游参考（优先于零散社区推测）

- [Apple：使用列表操作与「从列表中选取」](https://support.apple.com/guide/shortcuts/use-list-actions-apd4dcacc115/ios)
- [Apple：处理列表、重复与字典值](https://support.apple.com/en-mo/guide/shortcuts/apd9ba41d21b/ios)
- [Apple：Repeat Actions / Repeat Item](https://support.apple.com/en-ie/guide/shortcuts/apdc11deb2c1/ios)
- [Apple：分享与导入快捷指令的文件/iCloud 路径及验证](https://support.apple.com/en-gb/guide/shortcuts/apdf01f8c054/ios)
- [Cherri：Basic Actions（`getValue` / `getListItem` / `setValue`）](https://cherrilang.org/language/standard/basic.html)
- [Cherri：Control Flow 与嵌套循环](https://cherrilang.org/language/control-flow.html)
- [Cherri 上游 Issue #208：字典键在非插值上下文编译成属性](https://github.com/electrikmilk/cherri/issues/208)
- [Cherri 上游 Issue #222：条件比较前的变量类型转换](https://github.com/electrikmilk/cherri/issues/222)
- [Shortcuty：签名接口的请求格式与响应字段](https://github.com/Shortcuty/Signing-Server-API-Documentation)
- [Revyl：CLI 设备启动、导航、下载、层级、停止与额度查询](https://docs.revyl.com/reference/cli)
- [Revyl：iPhone Duo / iOS 27.1 的设备说明](https://docs.revyl.com/devices/iphone-duo)
