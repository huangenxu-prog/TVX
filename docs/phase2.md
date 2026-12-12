# TVX 第二阶段交接与实测记录

2026-12-12，北京时间。状态为服务端候选，未放行生产。所有媒体在隔离 Linux 环境测试。没有登录生产机，没有修改 Android 代码、签名、域名、布局或 IJK，没有重建 APK。

## 版本与复核

- 起点 [53b2f0d45c7058c950f09e5d4e6597c74c90fd7c](https://github.com/huangenxu-prog/TVX/commit/53b2f0d45c7058c950f09e5d4e6597c74c90fd7c)，前序 0a92659 分发 ARM32，9b7addb 和 8324381 直接切台。
- 服务端 [3724909777791f4ecd28fa606801e3509e2137ec](https://github.com/huangenxu-prog/TVX/commit/3724909777791f4ecd28fa606801e3509e2137ec)，目录准入、解析、直播、离线检查与测试。[GitHub Actions](https://github.com/huangenxu-prog/TVX/actions/runs/48938787742) 通过。最后的文档提交以 main 历史为准。复核命令为 `git log --format='%H %s' 53b2f0d..HEAD` 和 `git diff --stat 53b2f0d..HEAD -- android`。
- 帧率筛选 [6335d3006321768a7d332453095f70ad0be172e0](https://github.com/huangenxu-prog/TVX/commit/6335d3006321768a7d332453095f70ad0be172e0)，[39 项测试通过](https://github.com/huangenxu-prog/TVX/actions/runs/48938932408)。追加真实复测 7 条，4 条 MP4、Tears of Steel、Unified 低码率直播通过，Mux 超帧率如期拒绝。
- 本报告更新旧 pilot 文档中的实现状态。客户端字段仍以 [v1 契约](client-first-contract.md) 为准。

## 选型和授权范围

| 候选 | 实查结果 | 决定 |
| --- | --- | --- |
| [TVBoxOS](https://github.com/q215613905/TVBoxOS/tree/89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0) | GitHub 显示 AGPL-3.0，最近推送 2026-12-04。核对 LivePlayActivity 的 playChannel、切源与项目现有 ARMv7 IJK 构建脚本 | 沿用已锁定播放器。原生二进制对应源码与构建选项待核，见 PLAYER-SOURCE.md |
| [CatVodSpider](https://github.com/bizhangjie/CatVodSpider/tree/0c9346d49d951557942f4dac476a2959d20832da) | 此分支 MIT，2025-10-09，Spider 引用 Android Context，定义 categoryContent、playerContent | 只复用接口语义，不能据此认定任意插件可在 JVM 执行 |
| [mytvbox](https://github.com/honey52160/mytvbox/tree/db787fdcb2a0a131a732aa8eb6de568beef60607) | MIT，2026-09-19，CmsSpider 有目录和播放方法。已有试验脚本还需 JDK、Rhino 和其他 JAR | 保留本机 Spider HTTP 桥。无 javac，未启动 JVM，第三方脚本与 DEX 未上线 |
| [drpy-node fork](https://github.com/Hululu007/drpy-node/tree/295f2b7047e14122d542a7736cb931e81abcf85c) | GPL-3.0，2026-03-23。controllers/api.js 把 extend、ext、flag/play 分别用于模块配置、过滤和播放。依赖 Node、Fastify 和模块环境 | 复用 T4 HTTP。仅接受授权直链，不执行外部解析页。CMS/T4/Spider 的真实商业提供方均未验收 |
| CMS JSON、M3U 和 HLS | CMS 保留完整分页快照和首个直链组。扩展 M3U 只解析频道元数据，HLS 分片交给 FFmpeg 和 IJK | 不自写解码器。直播测试要求直接媒体列表，含 MEDIA-SEQUENCE、无 ENDLIST。多码率 master 须先选定兼容媒体列表 |
| Blender PeerTube | [Big Buck Bunny](https://peach.blender.org/about/) 和 [Sintel](https://durian.blender.org/sharing/) 项目公布 CC BY 3.0。发布者接口以 UUID、标题复核，授权说明保留在详情 | 默认试点只含这两部。© Blender Foundation，原片直链，无修改。其他样本均不随默认片库分发 |

推送日期仅说明仓库活动，不代表维护承诺。许可只对应所列仓库或影片，不能转授第三方内容。央视一套官网页面可访问，未获得可集成的央视、卫视直链授权。没有抓取受控播放器、复制 Cookie 或添加第三方 IPTV 合集。官网 HTTP 200 不计为可播。Google 示例备用桶 BigBuckBunny 与 Akamai CPH 测试入口各返回 403，排除。CCC 公共直播目录本次为空。三个 Wikimedia 中文样本《雪中孤雏》《桃李劫》《风云儿女》均返回 MOV、MPEG-4 Part 2，未作 H.264/AAC 片源发布。

## 实测口径

Linux、Python 3.12、SQLite 3.53.1、FFmpeg 7.1.6。按场景统计，重复使用同一影片，不跨行合计。解码指音视频输出到 framecrc 或 null。没有观察屏幕、扬声器、硬解或遥控器。无模拟器和目标电视接入，各 0 次，成功率不适用。

| 场景 | 成功/样本 | 失败 | 成功率 | 证据与边界 |
| --- | --- | --- | --- | --- |
| 离线自动化，含模拟响应 | 39/39 | 0 | 100% | 原 31 项，新增 8 项，覆盖分页、版本、短效地址、重复地址、健康状态、503 恢复、撤销授权和错线 |
| 合成 MP4/HLS | 2/2 | 0 | 100% | Android 项目原有 45 秒测试片，跳到 12 秒后解码 10 秒，视频 250/249 帧 |
| 合成主线故障 | 1/1 | 0 | 100% | 关停主 HTTP 服务，实际解码失败，带失败 ID 再请求，备用线从 12 秒输出 125 视频帧、217 音频帧。脚本模拟客户端调度 |
| 官方电影目录、搜索、详情、正片、解析 | 每项 2/2 | 0 | 100% | 两个 UUID 的官方详情构成精选目录，搜索在 TVX 本地执行。未全站抓取 |
| 初筛 MP4，60 秒 | 4/4 | 0 | 100% | 两部各 720/480。Sintel 的 1688×720 超宽，已替换，未把超宽线发给电视 |
| 入选 MP4，Range、双流、跳转 | 4/4 | 0 | 100% | Bunny 1280×720/852×480，Sintel 1126×480/低一档 360p。分别跳至 120 秒解码 8 秒，每条 192 视频帧。两组主备 120–125 秒单声道 PCM 摘要分别一致。仅为抽样 |
| 真实分集 | 2/2 | 0 | 100% | 官方 Caminandes 第 2、3 集，UUID 不同，按集取回正确地址，45 秒后各解码 15 秒，360 视频帧。第 1 集未收录，不代表长篇电视剧 |
| 外部 HLS 点播 | 2/2 | 0 | 100% | Unified Tears of Steel 与 Mux 示例各解码 60 秒，另经网关跳至 120 秒后各解码 8 秒。前者出现 TS 时间戳警告，仅测试 |
| 外部实时 HLS | 1/1 | 0 | 100% | Unified Streaming 720p 测试直播，低码率连续 60 秒，两个码率各过 10 秒准入 |
| 连续交替选择 | 4/4 | 0 | 100% | 同一测试直播两档 A→B→A→B，每次 6 秒，150 视频帧、282 音频帧。非两个独立频道 |
| 国内正式电视直播 | 0 条验收 | — | — | 无可用授权样本。家庭频道、国产长剧、综艺均待补 |
| 首轮 180 秒等速及两次长段解码，未开传输重连 | 0/3 | 3 | 0% | 三次 FFmpeg 返回非零，首轮没有留存详细错误，不能断定均为同一原因 |
| Bunny 等速 180 秒复测，允许 HTTP 重连 | 2/2 | 0 | 100% | 两条各 4320 帧。720p 的测试代理连接中断，FFmpeg 从 27573843 字节重连。480p 未记录重连 |
| 480p 从头解到 EOF，允许 HTTP 重连 | 2/2 | 0 | 100% | Bunny 596.458 秒、Sintel 888.042 秒。Sintel 在 114339411 字节处重连。加速解码，不是等速观看 |

长段复测使用 FFmpeg 的 `-reconnect 1 -reconnect_streamed 1 -reconnect_delay_max 3`，等速加 `-re`。此能力未注入客户端。实验代理日志无法证明家庭宽带有相同问题。首轮检查工具未放行当前环境的 httpproxy 传输，8 条检查均在解码前失败。修正后用空库重跑 8 条均过双流解码。后续按电视 30 fps 限制再筛，Mux 样本 10 秒 599 帧，排除。此处的通过率不能解读为可用片源比例。

## 接口、资源与风险

- 以 `python3 server/tvx.py serve` 启动时只公布最近 8 小时成功解码且未到期的记录。导入器直接调用的 Python 原始目录不代表对外结果。`/health` 为可见影视数，`/v1/catalog` 每页 24 条，标题、人工别名和拼音匹配，不自动生成拼音。`/v1/detail` 精确 ID，缺失 404。`/v1/episodes` 只返回可用集号，按数字自然排序。
- `/v1/play` 和 `/v1/live/play` 共用线路去重、失败 ID 排除、优先级、过期过滤、404/503 和四条上限。相同资源同一 URL 的 ID 稳定，换签产生新 ID。动态服务按请求解析，临期 15 秒内再取一次，最多四次上游调用。静态清单过期需下一次同步，不猜测签名参数。T4 更换 URL 仅沿用已核验的 token 记录，不能保证每个新签名都能播放。电视保留两次请求、四次尝试。仅允许四类非凭证请求头。客户端当前仅在第二轮反馈失败 ID，不把任意客户端请求当作全局禁用依据。
- `/v1/live` 保留源内频道顺序，同源同 tvg-id 可给多线。上次成功首帧、CCTV-1 优先、上下切台和台名短显均在原客户端，静态核对，未在此轮操作遥控器。
- 电影合并键包含明确 identity、分类、年份、季和可选 edition。无 identity 保持源内 ID。来源须标记剪辑版本，不能只给片名。多线首选在 120 秒取 5 秒 8 kHz PCM，短片尝试第 12 秒。对比失败拒绝推荐。不同音轨可能误拒，单点一致无法证明整片逐帧相同。
- 定时校验在同步进程串行进行。接口响应和目录导入由适配器错误及 SYNC_OK 区分。checks 保存单线最后到达的 catalog、resolved、accessible 或 decoded 阶段。一次失败即隐藏，三次连续失败标 persistent，再次通过后恢复。撤销授权后必须执行完整配置同步，不能只改文件。六小时周期仍有失效窗口，生产前应测实际刷新开销。
- 小库实测 4 条点播、2 条实验频道。回环四并发，health/catalog/live/play 各 100 次共 400/400，1.229 秒，P50 11.07 ms，P95 21.01 ms，最慢 57.24 ms。独立网关进程预热 RSS 17536 KiB，峰值 19584 KiB，用户/内核 CPU 1.31/1.10 秒。未含 FFmpeg、上游网络和电视。现有 systemd 300/500 MiB 是限制值。无大库容量或长期可用性结论。

- 单独测量 Bunny 720p 十秒检查，FFmpeg 子进程峰值 RSS 71184 KiB，耗时 4.32 秒，用户/内核 CPU 1.16/0.37 秒。该数字不含同步进程和额外时间轴比较。

## 复现与第三阶段操作

在仓库根目录使用 Python 3.12、带 JSON1 的 SQLite 和 FFmpeg 7.1。网关仍只使用标准库，离线检查进程另外需要 ffmpeg。测试自建临时目录，公开样本按需联网。

```bash
python3 -m unittest discover -s server -v
work=$(mktemp -d)
bash android/client/generate_fixtures.sh "$work/media"
python3 server/accept_media.py --fixtures "$work/media"
python3 server/accept_media.py --open-films
export TVX_DB="$work/catalog.sqlite3"
python3 server/sync.py --cache-dir "$work" --verify
python3 server/tvx.py serve --host 127.0.0.1 --port 8766
```

直播实验使用以下两条媒体列表，保存为临时 lab.m3u，再运行 `python3 server/accept_media.py --live-list lab.m3u --seconds 6`。仅在测试环境使用。实际频道需要授权方提供允许在目标地区直连的媒体列表。

```m3u
#EXTM3U
#EXTINF:-1 tvg-id="unified",Unified Test
https://demo.unified-streaming.com/k8s/live/stable/live.isml/live-audio_eng=64000-video=500000.m3u8
#EXTINF:-1 tvg-id="second",Unified Test HD
https://demo.unified-streaming.com/k8s/live/stable/live.isml/live-audio_eng=128000-video=1000000.m3u8
```

其他复核入口为 [Tears of Steel](https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/tears-of-steel-audio_eng=128002-video_eng=1001000.m3u8)、[Mux](https://test-streams.mux.dev/x36xhzz/url_6/193039199_mp4_h264_aac_hq_7.m3u8) 和 [分集试验清单](../sources/caminandes-lab.json)。分集试验在独立库执行 `python3 server/tvx.py ingest episodes sources/caminandes-lab.json` 和 `python3 server/verify.py` 后再启动网关。不得将未复核的测试清单放进正式配置。

1. 第三阶段先确认实际域名、目标主机、授权范围和端口。保存旧 SHA、原服务文件、私有配置，停止 TVX 同步计时器及在途任务，用 SQLite backup 接口保存一致快照，做完整性检查。没有旧安装时记录空状态。不动其他服务。
2. 新目录检出已验 SHA。单独准备 TVX 用户和 /var/lib/tvx 状态目录，服务文件位于 server/systemd。同步端与网关使用同一个 TVX_DB 及 TVX_SOURCES。私有 sources.local.json 包含 sources 数组，每项以唯一 id、authorized=true 和 format 指定 blender、cms、manifest、t4、spider 或 m3u。频道配置使用 location 指向授权本地清单或 HTTPS，按需配置 headers。先用独立数据库和未占用回环端口运行同步、检查及七接口冒烟测试。不要把测试直播混入正式库。
3. 检查正式网络到媒体 CDN 的 Range、分片、TLS、令牌、限速和地区限制。直连方案要求电视能访问 CDN。服务器代验不能覆盖电视的出口 IP。待授权后再切换 /opt/tvx，安装对应 systemd 单元，启动 tvx.service 及 tvx-sync.timer。验证下一次同步也正常。公网仅开放批准的 v1 路径和诊断入口，隔离内部解析服务。
4. 获取生产域名后通过现有 `-PtvxGateway` 构建一次，清空应用数据测试首启免配置。API 23 ARMv7 真机逐项确认首帧、声音、快进、断网恢复、主线中断续播、失败上限、连续上下键、记忆首帧频道与冷启动。至少两路独立授权直播，分别做长播和往返切换，记录丢帧、内存及失败原因。有失败保持候选状态。
5. 回滚时先撤回新入口，停 TVX 的 timer、同步和网关，保留失败现场，切回旧代码、配置及单元。把数据库与 WAL、SHM 作为一组移到备份目录，再从一致快照恢复，核对属主后重启旧服务并用原基线接口复验。首次安装则只撤下 TVX 自有单元与入口。
