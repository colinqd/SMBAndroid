# 缺陷追踪清单（Issue Register）

> 来源：`docs/ARCHITECTURE.md` 第 7 节审查结论。
> 状态图例：`TODO` 待修 / `DOING` 进行中 / `DONE` 已修复并验证 / `WONTFIX` 不修。

## P0 — 功能/合规硬伤

| ID | 标题 | 位置 | 状态 | 验收依据 |
|---|---|---|---|---|
| P0-01 | 传输取消是假取消（阻塞调用不轮询取消标志） | `connection.py:466` 起分块 + 取消令牌 | **DONE** | pytest `test_transfer.py` 11 项 + T-03/T-07 |
| P0-02 | 上传无进度且整文件缓存在 cacheDir（双倍磁盘） | `connection.py:548` 流式 + 300ms 进度轮询 | **DONE** | T-02 |
| P0-03 | `MANAGE_EXTERNAL_STORAGE` / `requestLegacyExternalStorage` 与业务无关 | `AndroidManifest.xml` 已移除 | **DONE** | aapt2 实测仅 INTERNET/ACCESS_NETWORK_STATE |
| P0-04 | 加密失败静默降级会永久丢密码 | `settings.py` + `CryptoHelper.java` 改抛异常 | **DONE** | pytest `test_settings_crypto.py` 18 项 |
| P0-05 | 密钥失效后解密失败，`ConnectionInfo` 把 48 字符密文当密码回填到输入框，用户无从判断、重连必失败 | `ConnectionInfo.java` 新增 `passwordDecryptFailed` + `usablePassword()`；`ConnectionFragment` 置空并提示 | **DONE**（v2.2） | `ConnectionInfoTest` 新增 3 项 + 真机验证密码框为空 |

## P1 — 架构与可维护性

| ID | 标题 | 位置 | 状态 |
|---|---|---|---|
| P1-01 | 单 Activity 1948 行 + 纯代码 UI，`setupUI()` 237 行 | `MainActivity.java` 已瘦身至约 150 行，UI 拆入 3 个 Fragment + 5 个 layout | **DONE**（Phase 2） |
| P1-02 | 零测试（`test`/`androidTest` 源集为空） | 新增 `tests/python/`（57 项）与 `app/src/test/`（52 项） | **DONE**（Phase 1 + 2） |
| P1-03 | 约 15 处裸 `new Thread`，无线程池与生命周期约束 | `SmbRepository` 固定 4 线程池 + Fragment 生命周期守卫 | **DONE**（Phase 2） |
| P1-04 | 跨语言契约用 JSON 字符串且 `[bool,msg]` / `{success..}` 两种格式混用 | 新增 `ResponseParser` 统一为 `Result<T>` | **DONE**（Phase 2，Java 侧已归一，Python 侧保留双格式兼容） |
| P1-05 | 构建不可移植：`buildPython` 写死本机路径 | ~~`app/build.gradle:24`~~ | **DONE**（Phase 0，改为 BUILD_PYTHON/local.properties/PATH 三级解析） |
| P1-06 | `ANDROID_STUDIO_GUIDE.md` 声称 JDK 8/11，与 AGP 8.13 实际要求不符 | `ANDROID_STUDIO_GUIDE.md:47` | **DONE**（Phase 0，改为 JDK 17 并补 BUILD_PYTHON 说明） |

## P2 — 细节缺陷

| ID | 标题 | 位置 | 状态 |
|---|---|---|---|
| P2-01 | `socket.time.time()` 死代码；`ping_host` 与 `check_port` 重复 | 合并为 `_probe_tcp`，一次诊断只建连一次 | **DONE**（Phase 3） |
| P2-02 | 列表行背景/文字颜色写死，绕过主题 | 行布局改 `item_file.xml` + `@color/surface` | **DONE**（Phase 2） |
| P2-03 | `updateClipboardUI()` 在主线程同步 `callAttr` | 改走 `SmbRepository.clipboard()` 异步回调 | **DONE**（Phase 2） |
| P2-04 | `onBackPressed()` 已废弃，未适配预测性返回 | 改 `getOnBackPressedDispatcher()` | **DONE**（Phase 2） |
| P2-05 | 断点记录用 `ObjectInputStream`，无版本号 | 改 `TransferRecordStore`（JSON + version=2） | **DONE**（Phase 2） |
| P2-06 | MIME 表手工维护 25 个后缀 | 改 `MimeTypes`（系统 `MimeTypeMap`） | **DONE**（Phase 2） |
| P2-07 | SAF 临时名正则把中文全变下划线 | 改 `BrowserFragment.sanitize()`，只替换非法字符 | **DONE**（Phase 2） |
| P2-08 | 目录状态在 Java 与 Python 双份维护，存在不同步窗口 | 新增 `SessionState` 作为 Java 侧单一来源 | **DONE**（Phase 2） |
| P2-09 | `_lock` 串行化但 UI 不区分「加载中/传输中」，并发静默排队 | `SmbRepository` 闸门 + 控制通道，传输中禁用冲突按钮 | **DONE**（Phase 3） |
| P2-10 | 网络诊断弹窗直接展示 Python 返回的原始 JSON，用户不可读；对域名目标误报「IP 地址格式无效」 | 新增 `DiagnosticsFormatter`（纯函数）+ `DiagnosticsFormatterTest` 10 项 | **DONE**（v2.2） |

## P3 — 本轮新增（v2.2）

| ID | 标题 | 位置 | 状态 | 验收依据 |
|---|---|---|---|---|
| F-01 | 启动软件无任何访问控制，拿到手机即可直接操作所有已保存的服务器 | `MainActivity` 解锁闸门 + `LockFragment` + `security/` 包 | **DONE** | `PasswordHasherTest` 11 项 + 真机冷启动拦截验证 |
| F-02 | 解锁凭据无法修改，改密码只能清数据 | `SettingsFragment`（连接页「设置」入口） | **DONE** | 真机：admin/abcd1234 -> 设置页改 colin/newpass123 -> 自动上锁 -> 新密码解锁成功 |
| S-01 | `servers.json` 中的真实服务器地址、账号、加密密码曾随设备备份落到工作区，有入库风险 | `.gitignore` 追加 `.backup_device/` / `/*.png` / `ui_*.xml` / `commit_msg.tmp` | **DONE** | `git check-ignore -v` 逐条确认；`git grep` 确认源码无真实凭据 |

## P3 — 本轮新增（v2.3）

| ID | 标题 | 位置 | 状态 | 验收依据 |
|---|---|---|---|---|
| F-03 | 连接页没有「新建」入口：新建连接只能手工清空表单，容易沿用上一条连接的残留值 | `fragment_connection.xml` 新增 `btnNewConn`；`ConnectionFragment.startNewConnection()` + `clearForm()` | **DONE** | `ConnectionSelectionTest` 8 项 + 真机：点「新建」后五个字段清空、端口回到 445 |
| U-01 | 连接页控件堆叠：「加载」按钮与下拉框自动回填重复，5 个管理按钮挤成两行，端口/共享名称各占一行，纵向滚动长 | 下拉框首项改为「＋ 新建连接」占位项（`ConnectionSelection`），移除「加载」按钮，端口与共享名称并列为一行两列，按钮归并成「连接/诊断」「保存/删除」两组 | **DONE** | 真机截图核对；`ConnectionSelectionTest` 覆盖占位项与位置映射 |

## P4 — 本轮新增（v2.4 · SMB2/3）

| ID | 标题 | 位置 | 状态 | 验收依据 |
|---|---|---|---|---|
| F-04 | 仅支持 SMB1，无法连接关闭 SMB1 的新服务器 | 新增 `Smb2Backend`（smbj 0.15.0）、`SmbProtocol`、协议下拉框 | **DONE** | 217 真机连接 SMB 2.1 测试服务器：列目录、下载、新建目录通过 |
| F-05 | 已保存连接不持久化协议选择，重启后回退为「自动」 | `connection.py` 的 `save_connection` / `save_connection_json` / `get_connection` 增加 `protocol` | **DONE** | pytest `test_save_connection_json_persists_protocol`；真机保存后重启，回填仍为 SMB2 / SMB3 |
| F-06 | SMB2/3 无法枚举共享时只弹错误，无法继续 | `SharesFragment` 手动输入共享名对话框；`SmbBackend.supportsShareList()` | **DONE** | 真机：SMB2/3 连接后点「主页」弹出输入框，输入 `smbtest` 进入浏览页 |
| F-07 | smbj 状态码直出英文，用户无法判断原因 | `Smb2Backend.statusText()` 中文映射 | **DONE** | `Smb2BackendTest` 新增 2 项状态码用例 |
| F-08 | SMB1 下无效共享名仍会进入浏览页 | `PythonSmbBackend.setShare()` 消费 Python 返回值 | **DONE** | 打开共享失败时停留在原页并提示 |
| U-02 | 打开共享失败后状态已显示「未连接」却仍跳转浏览页 | `ConnectionFragment` 处理 `setShare` 错误 | **DONE** | 真机：错误共享名时不进入浏览页 |

## P5 — 本轮新增（v2.5 · 文件管理页优化与连接稳定性）

| ID | 标题 | 位置 | 状态 | 验收依据 |
|---|---|---|---|---|
| F-09 | SMB2/3 连接空闲约 30 秒后被断开，下次操作报「DiskShare has already been closed」，表现为点击次级目录失败 | 根因：smbj 常驻读取线程阻塞在 `read()`，`SoTimeout=30s` 到期即抛 SocketTimeoutException → TransportException → smbj 关闭整个连接；用户浏览目录的间隙远超 30 秒。`Smb2Backend` 将空闲读超时（SoTimeout 300s）与请求超时（30s）分离 | **DONE**（v2.5） | 反编译 smbj 0.15.0 `PacketReader`/`DirectTcpPacketReader` 确认链路；`IdleProbe` 证明服务器不踢空闲连接；217 真机复测：空闲 60s / 90s 后点击次级目录与上级均正常 |
| F-10 | 点击次级目录失败后，路径标题与列表内容错乱：UI 先改路径后加载，加载失败时标题已是新目录而列表仍是旧内容 | `BrowserFragment` 重构为原子导航 `loadAndEnter(path, commit)`：先 `listDirectory`，成功后才提交 `SessionState` / 刷新列表；`navigateUp` / `goBack` / `goForward` 同样先验证再提交；`SessionState` 新增 `peekBack/peekForward` | **DONE** | `SessionStateTest` 新增 peek 用例；真机：进入 sub1 → 上级 → 后退 → 前进全程标题与列表一致 |
| F-11 | SMB1 后端把「列出目录失败」吞成空列表，UI 静默显示空目录 | `file_browser.py` 的 `load_path` 只在成功时更新 `current_path`，新增 `is_last_load_ok()`；`PythonSmbBackend.listDirectory/navigateUp` 检查该标志并返回明确错误 | **DONE** | pytest 新增 4 项失败传播用例 |
| F-12 | 多文件处理需逐个复制 / 剪切 / 删除，剪贴板一次只存一项 | 长按进入多选模式（`FileListAdapter.selectionMode`）：点选切换、全选、批量复制 / 剪切 / 删除 / 重命名；`Smb2Backend` 与 `file_browser.py` 剪贴板升级为多条目（items 数组、同名去重、跨操作重建），粘贴逐项执行并汇总「完成 N 项，失败 M 项」 | **DONE** | `Smb2BackendTest` 新增 6 项、pytest 新增 6 项；真机：长按 → 选 2 个文件 → 复制 → 进入 sub1 → 粘贴成功 |
| U-03 | 文件管理页按钮过大、单行挤不下、纵向空间浪费 | `fragment_browser.xml` 重排为两行紧凑按钮（后退/前进/上级/主页 + 刷新/新建/上传/粘贴/断开），样式从 `.Connection` 系列派生 `.Compact` 系列，新增多选操作栏（默认隐藏） | **DONE** | 真机核对两行布局与多选操作栏显隐 |

## P6 — 本轮新增（v2.6 · 断线一键重连）

| ID | 标题 | 位置 | 状态 | 验收依据 |
|---|---|---|---|---|
| F-13 | 浏览中连接失效（服务器重启、网络波动、空闲被杀）后只能回连接页手动重填表单重连，且回不到之前的目录 | `SmbRepository` 记录 `ActiveConnection` 参数快照（连接成功时写入、`setShare` 更新共享名、主动断开清除，仅存活在内存）+ `reconnect()`；新增 `ConnectionErrors` 保守识别断连类错误；`BrowserFragment` 浏览/刷新失败且属断连时弹「重新连接」对话框，重连成功后回到原目录（未指定共享则走共享选择流程），失败则回连接页 | **DONE** | `ConnectionErrorsTest` 7 项 + `ActiveConnectionTest` 6 项；Java 135 项 / Python 77 项全绿；真机验证待补 |

**已知边界**：SMB1（pysmb）后端的断连错误与业务错误文案不可区分（均为「目录不存在或服务器返回错误」），重连对话框目前只覆盖 SMB2/3 场景；SMB1 断连仍走原报错行为。

---

## 已知构建告警（非缺陷，记录在案）

| 告警 | 原因 | 处理 |
|---|---|---|
| `Failed to compile to .pyc format: buildPython version 3.12.10 is incompatible` | 构建机 Python 3.12 ≠ 运行期 3.8，Chaquopy 跳过预编译 | 可接受（首次启动略慢）；或改用 Python 3.8 作 `BUILD_PYTHON` |
| `Building wheel for pysmb failed: [WinError 5] ...\chaquopy` | 构建机本地缓存目录无写权限，回退到 setup.py install | 可忽略，安装仍成功 |
| `android.defaults.buildfeatures.buildconfig` 已弃用 | `gradle.properties` 旧开关 | **已解决**（Phase 3，改为 `android.buildFeatures.buildConfig = true`） |

---

## 进度汇总

- Phase 0：3 / 3 完成（T0.1 可移植构建、T0.2 文档修正、T0.3 基线归档）
- Phase 1：4 / 4 完成（T1.1 可中断下载、T1.2 流式上传+进度、T1.3 权限最小化、T1.4 加密不丢数据）
- 测试基建（Python）：`tests/python/` 共 67 项 pytest 用例，`python -m pytest tests/python` 全部通过
- Phase 2：5 / 5 完成（T2.1 ViewBinding+layout、T2.2 Repository+统一契约、T2.3 Fragment 化、T2.4 状态单源、T2.5 记录 JSON 化）
- 测试基建（Java）：`app/src/test/` 共 115 项 JUnit 用例，`gradlew testDebugUnitTest` 全部通过
- Phase 3：6 / 6 完成（T3.1 主题化、T3.2 MimeTypeMap、T3.3 主线程零 callAttr、T3.4 Back 适配、T3.5 诊断去重、T3.6 并发闸门）
- Phase 4：4 / 4 完成（T4.1 测试源集、T4.2 Python 66 项、T4.3 Java 52 项、T4.4 GitHub Actions CI）
- v2.2：4 / 4 完成（诊断结果可读化、密码解密失败修复、敏感文件不入库、启动解锁 + 设置页改账号）；门禁 `clean assembleDebug testDebugUnitTest assembleDebugAndroidTest` 一次通过，Java 76 项 / Python 66 项全绿
- v2.4：6 / 6 完成（SMB2/3 后端、协议持久化、手动共享名、状态码中文化、SMB1 共享名校验、共享打开失败不跳转）；Java 115 项 / Python 67 项全绿；217 真机对接 SMB 2.1 测试服务器验证通过
- v2.5：5 / 5 完成（空闲断连修复、原子导航、SMB1 错误传播、多选批量操作与多条目剪贴板、紧凑布局）；Java 122 项 / Python 77 项全绿；217 真机全流程验证通过：空闲 60s/90s 后次级目录与上级导航稳定，长按多选 → 批量复制 → 粘贴 → 批量删除（含确认对话框）全程正常，服务器残留已清理
- v2.6：断线一键重连（ActiveConnection 快照 + ConnectionErrors 分类 + 重连对话框回原目录）；Java 135 项 / Python 77 项全绿；真机验证待补（断线模拟 → 重连 → 回原目录）
- 仪器测试：`app/src/androidTest/` 3 项锁屏冒烟用例，已通过 `assembleDebugAndroidTest` 编译校验

## 残留事项

- 仪器测试需 arm64 设备/模拟器才能实际运行（APK 无 x86_64 ABI）
- T-03/T-07 等真机手工用例见 `docs/TESTPLAN.md` 第 8.4 节
- `android.enableJetifier` / `android.nonTransitiveRClass` 属历史开关，迁移到 AGP 9 前需重新评估
- `ConnectionScreenSmokeTest` 中的测试密码为固定假值夹具，不涉及真实凭据；后续可抽为常量集中管理
