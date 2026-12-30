# BudOS 开发与发布约定

## 开始工作

- GitHub 默认分支为 `main`，日常开发默认在 `v1.x`。收到开发、修复、文档或测试任务时，先检查工作区和远端分支，基于最新 `origin/v1.x` 工作。保留已有未提交改动，必要时使用独立工作树。
- `v2.x` 仅为待反馈的产品规划。芽芽电台、家长控制台、会员及相关云服务等方案尚未定稿。用户明确确认启动前，不建开发分支、不实现、不提前接入 `v1.x`。继续讨论或修改原型不代表授权开发。
- 日常提交只推送到 `v1.x`。使用短期分支时，PR 的目标也选 `v1.x`。仅在正式发布时将已验证的版本同步到 `main`。禁止强推、重写已发布历史或移动已有标签。
- 只要求开发或打包时，不对外发布。普通推送、CI 构建成功或生成 APK 均不代表已发布。用户要求发布测试版时只更新测试渠道，要求发布正式版时完成下方全部正式发布步骤。

## D10 发布前检查

1. 更新目标渠道的 `devices/d10-update/test.json` 或 `devices/d10-update/release.json`，填写 `versionName`、`versionCode` 和面向用户的 `changelog`。同步维护 `CHANGELOG.md`，涉及安装、界面或操作变化时更新 README 和相关文档。
2. 测试版使用 `X.Y.Z-test.N`，正式版使用正式版本号，如 `1.2.0`。两个渠道共用包名 `net.appsvc.bud` 和固定签名。每次发布的新 `versionCode` 都要高于两个渠道已发布的最大值。两个渠道同时发布时先分配测试版，再给正式版分配更高的编号。
3. 在 `v1.x` 提交并推送，记录待发布提交的完整 SHA。运行 `make test`，检查对应提交的 [Android 构建](.github/workflows/android.yml)。D10 使用 `DEVICE=d10`，测试版用 `D10_TOUCH_DIAG=1`，正式版用 `D10_TOUCH_DIAG=0`。检查目标渠道的运行结果和 `python3 tests/check_apk.py d10` 校验结果。记录实际验证范围。
4. 取该提交经固定签名的最终 APK，核对包名、版本、渠道、签名证书与升级兼容性，计算文件字节数和 SHA-256。禁止发布临时签名包，禁止把签名文件、密钥或令牌提交到仓库或作为附件发布。

## 发布测试版

从已验证的 `v1.x` 提交发布，仅更新 CDN 的 `apk/bud-os/d_d10.apk` 和 `apk/bud-os/test_d10.json`。不更新正式渠道，不同步 `main`，不打正式标签，不创建 GitHub Release。

## 发布正式版

1. 确认目标提交已通过验证，版本标签尚未使用。重新获取远端引用，确认 `origin/main` 是目标提交的祖先。将 `main` 快进到**已验证的 SHA**，不要顺带发布之后的开发提交。若分支分叉，先在 `v1.x` 整合差异并重新验证。
2. 核对远端 `main` 后，在同一 SHA 上创建并推送附注标签 `v<versionName>`，例如 `v1.2.0`。保留 `v1.x` 继续开发。重试时如标签已存在，核对它指向的提交，任何不一致都先停止并报告。
3. 基于该标签创建 **GitHub Release**，标题使用 `BudOS v<versionName>`。写明主要变化、适用设备、升级注意事项及验证范围。每个正式 Release 同时保留 D10 和通用手机版两个正式安装包，分别命名为 `BudOS-<版本>-d10.apk` 和 `BudOS-<版本>-generic.apk`，附包含两个文件的 `SHA256SUMS`。发布前分别验证实际机型配置、版本号和签名。通用版来自同一提交的 generic 构建，不能用 D10 包改名代替。发布为正式版本并设为 Latest，保留历史正式版本。Actions 临时构建产物不能代替 Release 附件。
4. 将 **GitHub Release 中同一个已签名 D10 APK** 发布到 CDN 的 `apk/bud-os/r_d10.apk`，更新 `apk/bud-os/release_d10.json`。禁止为两个平台分别重打包。正式版单独发布时保留测试渠道原样。
5. 核对 `main`、标签与发布提交一致，验证 GitHub Release 可公开下载，两份附件的 SHA-256 与校验文件一致，已上线 CDN 的各机型与各自清单分别一致。报告版本、提交、标签、Release 链接和 CDN 地址。若部分发布失败，说明已完成和待补步骤，沿用同一提交与产物补齐，避免重复发版。

## CDN 与应用内更新

**应用内手动检查、更新说明、APK 下载及升级继续走 CDN。** GitHub Releases 提供正式版本归档和手动下载。保留现有课程语音等素材的 CDN 路径。

手机通用版也采用 CDN 手动更新，使用独立于 D10 的清单和包，按机型校验。正式版清单为 `apk/bud-os/release.json`，APK 为 `apk/bud-os/r.apk`，device 为 `generic`。每次同步上传与 GitHub 相同的通用 APK 和对应清单，验证两端一致。禁止使用 GitHub Releases API 检查更新或让手机复用 D10 的清单。仓库根目录的 `install.sh` 按用户选择下载创维 D10 / D10 Pro 专用包或 Android 通用包。通用版仅安装正式版，不执行专用机的桌面替换、预装应用清理和开机音设置。

D10 路径如下。

| 渠道 | 更新清单 | APK |
| --- | --- | --- |
| 正式 | [release_d10.json](https://cdn.appsvc.net/apk/bud-os/release_d10.json) | [r_d10.apk](https://cdn.appsvc.net/apk/bud-os/r_d10.apk) |
| 测试 | [test_d10.json](https://cdn.appsvc.net/apk/bud-os/test_d10.json) | [d_d10.apk](https://cdn.appsvc.net/apk/bud-os/d_d10.apk) |

- CDN 每个渠道只保留最新包和清单。先上传 APK 并验证 CDN 回读，再更新清单。刷新对应缓存，确认固定地址返回新文件。
- 发布清单以仓库中的渠道 JSON 为基础，补齐 `device`、`package`、`channel`、`available`、`size` 和 `sha256`。保留客户端的清单请求时间戳、按 `versionCode` 判断升级及下载完整性校验。
- 发布后通过公开 CDN 地址重新获取清单和 APK，核对渠道、版本、字节数、SHA-256 和本地签名产物。修复已发布版本时递增版本号，使用新标签。

## 已冻结的 D10 旧版升级入口

仅供仍从 `apk/` 根目录检查更新的旧 D10 使用。两个渠道固定提供 GitHub Release `v1.1.12` 的同一份已签名 D10 正式包（`versionCode=54`，`net.appsvc.bud`）。旧客户端按所选渠道校验清单，必须保留各自的 `channel`。

| 旧渠道 | 清单 | 安装包 | channel |
| --- | --- | --- | --- |
| 正式 | `apk/release.json` | `apk/r.apk` | `release` |
| 测试 | `apk/test.json` | `apk/d.apk` | `test` |

- 后续正式发布、测试发布、缓存刷新和旧包清理都跳过这四个对象。不要覆盖、删除或重定向。日常 APK 与更新清单只维护 `apk/bud-os/` 下的对应渠道。
- 旧入口两份 APK 均为 8,394,947 字节，SHA-256 为 `faf64559e69048d7a2b1d5517a28735e30c28ed977c5043651cd370cca49f36c`，对应提交 `f3e3724227cd3e6a9fdd22e77cf86564dc95b753`。仅在入口损坏时按该版本恢复并回读校验。
- 迁移后客户端从新目录手动检查更新。旧测试用户如需继续使用测试版，请确认渠道选择。新测试包的版本号必须高于 54 才能覆盖迁移包。

## 不依赖个人电脑的 R2 发布

- 使用 Cloudflare 集成的 R2 Objects API 读写 public 桶。不要调用个人 Mac、Remote Desktop Commander、个人电脑上的 gh 或 rclone，不把任何密钥写进仓库。集成不可用时报告具体阻塞。
- 从云端读取对应 GitHub Release 的公开附件及 SHA256SUMS，测试版读取已验证的 Actions 签名产物。校验机型、签名和版本。测试阶段未公开的数据不可临时放入 public。
- 直接以二进制上传。若集成的单次请求容量不足，将已获准发布的 APK 分成每片最多 2 MiB 的块，在 apk/bud-os/ 下用每次发布独有的临时前缀暂存。按序在集成内部合并，核对整包字节数和 SHA-256 后再替换目标 APK。清理本次临时对象，失败时也核对残留。不要部署临时 Worker 或创建额外访问密钥。
- 先回读完整 APK，比对成功再写清单，保留设备、渠道、包名、版本名、版本号、更新说明、可用状态、字节数、SHA-256 和完整 commitId。验证 R2 和 CDN 两端。只操作本次目标渠道，保留其他渠道及语音素材。
