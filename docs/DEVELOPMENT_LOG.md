# TVX 统一研发日志

2026-12-13（北京时间）建立总记录入口。保留原专项文档及 Git 历史，不把提交说明当验收证明。

## 当前交接基准

- 唯一授权研发分支：`rebuild/ytvbox-preview1`；基准及回滚点：`c43834e154c64e64fb350b36728757af0e446c37`。每轮开始核对实际 HEAD。客户端 android/ytvbox/，冻结已认可的布局、详情、播放器及遥控器交互。
- 本轮授权：用户要求所有研发项目强制记录；仅新增文档，无业务代码修改，不主动请求构建、部署或合并 main。
- 此前源码进展（由最新10条 Git 提交说明补录，非逐项重新验收）：
  - 2026-12-13T04:01:43Z UTC | `c43834e154c64e64fb350b36728757af0e446c37` | Fix built-in asset unit test assertion overload
  - 2026-12-13T03:48:46Z UTC | `adef2519090c47deb434484692a83d291a5730a6` | Enable private packaged VOD and live defaults on first launch; local-only asset route and controlled APK embedding acceptance
  - 2026-12-13T03:40:06Z UTC | `76975917c07c524706192e4e9014021e4d853ac8` | Bound aggregate crawler search workers across timeouts and test cancellation-resistant plugins
  - 2026-12-13T03:15:41Z UTC | `3faef5665eb7b8d5bb745045d8c5cdfdfe01f791` | Invoke retired JAR crawler cancellation and destruction on bounded background cleanup; assert real plugin hooks
  - 2026-12-13T03:12:19Z UTC | `ac4828c80a026d470486965b1d63029670f84ba4` | Reject stale secondary source routing after retirement and verify actual controlled JAR-backed playback
  - 2026-12-13T03:08:41Z UTC | `d729adc11fddb1eead623b1a5e9953ca4b27fda6` | Exercise actual test-only DEX crawler download, init, source operations and close/reload on API28
  - 2026-12-13T02:53:24Z UTC | `bea64ab7af581bc08987d65446d541e4f0b8eca9` | Fence retired JAR and spider publications across repository cancellation; verify clear and close lifecycle
  - 2026-12-13T02:45:07Z UTC | `55129aa57fcf3cba755188dc6b38ff5533f452aa` | Resolve unloaded registered secondary owners for history and favorite details without changing source identity
  - 2026-12-13T02:42:02Z UTC | `9db32a8c292a3657532693530181d7c6e0e69525` | Skip empty multi-repository leaves and isolate malformed VOD site rows; extend controlled directory regression
  - 2026-12-13T02:39:29Z UTC | `15be466d6842c39030ce020572736ef1e80a499a` | Preserve independent HTTP sources after terminal secondary JAR failure and retire idle JAR executor threads
- 基准 CI：片源准备 [49064513311](https://github.com/huangenxu-prog/TVX/actions/runs/49064513311) 成功；集成线路回退 [49064513329](https://github.com/huangenxu-prog/TVX/actions/runs/49064513329) 核查时运行中。未核实当前 APK 产物或实际用户片源播放，模拟器验收不等于电视真机验收。
- 待完成：按已授权任务继续验证内置用户授权源、真实解析与播放、跨仓推荐/聚合搜索、多线路回退、ARM32 APK 及真机。未重新核验全部历史改动和部署，不能冒称完成。
- 后续每轮追加：北京时间、用户授权、基准及完整源码 SHA、修改范围、已完成与待完成、实际测试/CI 链接、构建版本与产物、部署状态、回滚点。记录未提交不得报告该轮研发完成。

## 2026-12-13 12:05:13.000 +08:00 — 内置配置及直播交接

- 授权：用户要求直接内置授权的公开片源，正常构建，无二次封装；冻结 UI、播放器及遥控器交互。
- 基准及回滚点：`69f12c29d6081dac5438efcedb2ff7a9fca66209`；候选源码完整 SHA：`b67d858e7da1dc70e3a0e7a155c14139ed221ae8`；仅修改授权分支，接管方 ChatGPT。
- 实际改动：独立直播配置不再因空/错误 lives 字段被跳过；代理地址使用实际本地端口；统一历史直播入口；CI 用标准 Gradle assets 构建受控测试 APK，取消二次注入脚本，安装包记录实际是否存在五份内置资源；新增默认直播实际播放回归。
- 上一轮 CI：[49064513329](https://github.com/huangenxu-prog/TVX/actions/runs/49064513329)，状态 in_progress / pending。候选尚未验收，无新 APK 或部署。
- 遗留：原始四份配置含第三方聚合与直播地址，未确认全部合法接入权限，不冒称已内置或实播；先验证直接打包及默认直播路径。正式片源、重型仓库动态调度、真实 Android 6 真机仍待完成。
- 当前交接：源码候选 b67d858e7da1dc70e3a0e7a155c14139ed221ae8，若前轮仍运行则不抢占构建，待前轮通过后以该日志提交作为合入目标。

## 2026-12-13 13:09:44.000 +08:00 — 内置片源资源打包修复

- 用户明确授权提供的配置用于 TVX 及公开仓库；不提交凭据，不执行第三方访问控制绕过。冻结 UI、播放器、遥控器交互。
- 基准及回滚点：`eb4e7dc080673aa02b633e59b4cdb11083e32bd2`；完整源码 SHA：`f028941820036895653ddfdee262520aeddbf683`；接管方 ChatGPT；仅授权分支。
- 第49轮 [49069677880](https://github.com/huangenxu-prog/TVX/actions/runs/49069677880)：unit 成功，Android 主 APK 编译成功，受控资源 APK 检查失败（缺 assets/__tvx_builtin__/tv8.json），运行测试跳过。资源目录改用 tvx_builtin，统一运行时及 CI 路径。根因推测为 Android 忽略下划线开头的资产目录，待新构建确认。
- 读取用户四份原始文件并按公开配置重新生成五份 assets，排除含 Cookie/Token 字段或疑似鉴权参数的记录。保留数量：点播 184/196，TV8 16，自用 22，直播非空行 1913/2010。保留数量不代表有效或版权已验证；未主动访问第三方服务。详细筛选计数：{"vod.sites":{"original":196,"retained":184},"vod.lives":{"original":14,"retained":14},"vod.parses":{"original":15,"retained":15},"vod.rules":{"original":6,"retained":6},"vod.doh":{"original":7,"retained":7},"vod.flags":{"original":33,"retained":33},"vod.ijk":{"original":2,"retained":2},"vod.ads":{"original":1,"retained":1},"tv8.storeHouse":{"original":16,"retained":16},"tv8.urls":{"original":16,"retained":16},"warehouse.urls":{"original":22,"retained":22},"live":{"original":2010,"retained":1913}}。
- 构建及实际自动初始化验收待新 CI；不部署；真实 Android 6 真机及第三方片源有效性仍待核实；不冒称可交付。
- 当前交接：上述源码提交及本日志为新候选基准；检查后续 CI 和实际 APK assets。

## 2026-12-13 13:18:09.000 +08:00 — 恢复用户原始配置

- 授权：用户明确要求撤销基于 Cookie/Token/URL 参数名称的业务过滤，恢复原始记录；项目负责人决定业务范围，技术实现不擅自删减；不绕过第三方访问控制。
- 基准及回滚点：`a2a0d85c312f92f73139436f56d7582c1f0aff3a`；源码完整 SHA：`0edb9b71b4d111c8f678af7030afb4b3a459117b`；接管方 ChatGPT；仅 rebuild/ytvbox-preview1。
- 实际改动：从四份原始文件重新读取全部行，恢复原始点播 196 站、TV8 16 组、补充仓库 22 条及直播 2010 非空行（恢复此前删除的 12 个点播站点和 97 行直播配置）。Cookie/Token 字段指向本机 URL；配置中的正常 URL 参数按原文保留。不修改 UI、播放器、业务功能或代理权限。文件读取接口可能统一换行，不声称原始字节哈希一致。
- 验收：原始结构及数量核对通过，未实测外部片源；第50轮 [49070225774](https://github.com/huangenxu-prog/TVX/actions/runs/49070225774) 核查时 unit/Android 成功，运行验收未完成。候选等待该轮结果，不中断现有 CI。无部署；新 APK 尚未构建。
- 当前交接：以本次候选及日志作为下一合入目标，核实第50轮结果后继续；用户原始片源实际可用性和 Android 6 真机待验收。
