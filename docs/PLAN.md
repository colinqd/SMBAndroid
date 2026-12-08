# 修复 / 优化 / 测试 详细方案与计划

> 基于 [ARCHITECTURE.md](./ARCHITECTURE.md) 的审查结论。
> 阶段原则：**先止血（P0）、再拆结构（P1）、后提质量（P2）**。每个任务可独立提交、独立回滚。

---

## 0. 总览

| 阶段 | 主题 | 任务数 | 预估 | 交付物 |
|---|---|---|---|---|
| Phase 0 | 基线冻结与可重复构建 | 3 | 1.5 天 | 可移植构建 + 基线 APK + 冒烟用例表 |
| Phase 1 | P0 止血 | 4 | 5 天 | 可中断传输、权限最小化、加密失败不丢数据 |
| Phase 2 | 结构重组 | 5 | 8 天 | Fragment + ViewBinding + Repository + 统一契约 |
| Phase 3 | 体验与细节 | 6 | 4 天 | 主题化列表、真实进度、Back 适配 |
| Phase 4 | 测试与 CI | 4 | 4 天 | 单测 / 集成测试 + CI 流水线 |

关键路径：T1.1（传输可中断）→ T1.2（上传流式）→ T2.2（Repository）→ T4.2（集成测试）。
建议节奏：Phase 0 + 1 合并为第一个迭代（约 1.5 周），Phase 2 单独一个迭代，Phase 3 + 4 收尾。

---

## Phase 0：基线冻结与可重复构建（1.5 天）

### T0.1 消除写死的 Python 路径

- **文件**：`app/build.gradle`、`gradle.properties`、`.gitignore`
- **做法**
  1. `buildPython` 优先读环境变量：
     ```gradle
     def buildPython = System.getenv("BUILD_PYTHON") ?: "python"
     python { version "3.8"; buildPython buildPython }
     ```
  2. `gradle.properties` 只加注释说明 `BUILD_PYTHON` 的用途，不写具体路径
  3. 本地开发者在系统环境变量或 `local.properties`（已 gitignore）中配置
- **验收**：不设环境变量时 `gradlew assembleDebug` 可用 PATH 中的 python 构建成功；新机器只改环境变量即可构建
- **风险**：Windows 下 `python` 可能是 Microsoft Store 占位符 → 构建脚本检测失败时给出明确提示

### T0.2 修正文档与环境声明

- **文件**：`ANDROID_STUDIO_GUIDE.md`
- **做法**：将「JDK 8 或 11」改为「JDK 17（AGP 8.13 要求）」；补充 `BUILD_PYTHON` 配置说明；补充 arm64 模拟器说明（当前无 x86 ABI）
- **验收**：新环境按文档一次跑通

### T0.3 基线归档

- **做法**：打 tag `v2.0-baseline`；记录当前 `app-debug.apk` 的 SHA256；把 ARCHITECTURE.md 第 7 节的 18 条发现转成 `docs/ISSUES.md` 清单（带 ID 与优先级）
- **验收**：后续任一变更都可以 diff 回该基线

---

## Phase 1：P0 止血（5 天）

### T1.1 传输改成真正可中断（核心）

**问题**：`cancelCurrentTransfer()` 只置标志位，Python 的阻塞调用无法感知。

**方案 A（推荐）：Python 侧分块传输 + 轮询取消标志**
- **文件**：`connection.py`、`file_browser.py`、`MainActivity.java`
- **做法**
  1. `connection.py` 新增分块实现：
     ```python
     CHUNK = 256 * 1024

     def download_file_chunked(self, share, remote_path, local_path,
                               start_offset=0, cancel_flag=None):
         # 逐片 retrieveFileFromOffset(share, path, buf, offset)
         # 每片后检查 cancel_flag()，为真则抛出 TransferCancelled
     ```
     以 `BytesIO` 作中转、逐片 flush 落盘，就能在片与片之间安全中断
  2. Python 侧增加 `set_cancel_token(callable)`，Java 传入包装 `AtomicBoolean` 的 `PyObject` 回调
  3. 返回值增加 `"cancelled": true` 字段，与「失败」区分开
  4. Java 侧 `cancelCurrentTransfer()` 改为 `cancelFlag.set(true)`；回调中若 `cancelled` 则保留已传字节并落盘记录
  5. 中断后续传的正确性：`local_path` 实际字节数即新 `start_offset`
- **验收**
  - 下载 500 MB 文件时点取消 → **2 秒内**停止写入（观察文件大小增长曲线）
  - 取消后重新续传 → 从正确偏移继续，最终 SHA256 与原文件一致
  - 取消后再连接仍能正常下载，无 Broken Pipe
- **回退**：保留旧 `download_file_resume` 不删，用开关切换

**方案 B（当日可上线的保底）**：取消时 `conn.close()` 让阻塞调用抛异常；代价是连接作废必须重连，且可能丢最后一片。仅在方案 A 受阻时降级使用。

### T1.2 上传改流式 + 真实进度

- **文件**：`MainActivity.java`（`uploadFile`）、`connection.py`
- **做法**
  1. Python 新增 `upload_file_stream(share, remote_path, local_path, progress_cb, cancel_flag)`，用 file-like 包装逐块回调已传字节
  2. Java 不再整文件拷缓存：能拿到真实路径时直接传路径；只能拿到 `content://` 时仍走临时文件，但改为逐块写入并上报进度
  3. 进度 UI 每 500 ms 更新一次，避免高频 `mainHandler.post`
- **验收**：上传 300 MB 文件，进度单调递增至 100%；缓存目录峰值增长 < 10 MB；取消 2 秒内生效

### T1.3 移除无关存储权限

- **文件**：`AndroidManifest.xml`、`MainActivity.java`（`checkPermissions`）、`settings.py`
- **做法**
  1. 删除 `MANAGE_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`、`READ_EXTERNAL_STORAGE`
  2. 删除 `requestLegacyExternalStorage="true"`
  3. `checkPermissions()` 只保留网络相关判断；删除 `Settings.get_config_path()` 的外部存储兜底分支（`getFilesDir` 已足够）
  4. 下载统一走 SAF 或 `getExternalFilesDir(DIRECTORY_DOWNLOADS)`（应用私有目录，无需权限）
- **验收**：`aapt dump permissions` 只剩 `INTERNET` / `ACCESS_NETWORK_STATE`；全流程（保存配置、上传、下载到默认目录、下载到 SAF 目录）无多余权限弹窗
- **注意**：属行为变更，需写入更新日志；配置本就在 `filesDir`，老用户数据不丢

### T1.4 加密失败不丢数据

- **文件**：`settings.py`、`CryptoHelper.java`
- **做法**
  1. `encrypt_value` 用 `None` 表示失败（区分「空串」与「失败」），`_encrypt_connection_data` 仅在非 `None` 时写 `password_encrypted=True`
  2. `decrypt_value` 失败时保留原文并打标 `password_plain_fallback=True`，**禁止**返回 `""`
  3. `CryptoHelper.encrypt` 失败抛异常而不是返回 `""`；`isEncrypted` 改为显式前缀协议 `enc:v1:<base64>`，去掉「长度 > 12」的猜测逻辑
  4. 迁移：读到旧格式（无前缀且 `password_encrypted=true`）时按旧规则解密一次，成功后重写为新前缀
- **验收**
  - 强制 Keystore 异常（mock 抛错）→ 保存后能正常读回原密码
  - 升级后旧 `servers.json` 仍可解密，且文件被自动重写为 `enc:v1:` 前缀
  - 单测覆盖四条路径：空密码 / 加密成功 / 加密失败 / 旧格式迁移

---

## Phase 2：结构重组（8 天）

### T2.1 引入 ViewBinding + 拆 layout

- **新增**：`res/layout/activity_main.xml`、`fragment_connection.xml`、`fragment_browser.xml`、`fragment_shares.xml`、`item_file.xml`
- **做法**：把手写控件层级搬进 XML；启用 `buildFeatures { viewBinding true }`；删除 `MainActivity` 中所有 `createXxx()` 工厂方法（约 150 行）
- **验收**：`setupUI()` 消失；`MainActivity` ≤ 400 行；截图对比一致

### T2.2 抽 `SmbRepository` + 统一跨语言契约

- **新增**：`smb/SmbRepository.java`、`smb/PyBridge.java`、`smb/Result.java`、`smb/FileEntry.java`
- **做法**
  1. Python 侧逐步统一为 `{"ok": bool, "msg": str, "data": any}`；`PyBridge` 内部先兼容新旧两种格式，逐个方法迁移
  2. `SmbRepository` 提供 Java 风格 API：`CompletableFuture<Result<List<FileEntry>>> list(String path)`，内部统一走线程池
  3. 用固定 4 线程的 `ExecutorService` 取代约 15 处 `new Thread`
- **验收**：`MainActivity` 中不再出现 `callAttr` / `JSONArray`；新增后端方法只改 `Repository` 一处

### T2.3 Fragment 化

- **做法**：`ConnectionFragment` / `BrowserFragment` / `SharesFragment`，用 `FragmentManager` + `OnBackPressedDispatcher` 管理返回栈；`configChanges` 只保留 `orientation`，其余交给系统重建
- **验收**：旋转不丢当前路径与表单输入；不引入 Navigation 组件（避免额外依赖）

### T2.4 状态单一来源

- **做法**：目录状态只保留在 `SmbRepository.SessionState`，Python 的 `FileBrowser.current_path` 降级为「执行参数」而非权威状态
- **验收**：标题、列表、后退栈三者永远一致；断连后状态彻底清空

### T2.5 配置持久化现代化

- **做法**：`transfer_records.dat` 改为 JSON（`transfer_records.json`）并带 `version` 字段；`servers.json` 同样加 `version`
- **验收**：字段增删不导致整份记录失效；旧 `.dat` 首次启动自动迁移

---

## Phase 3：体验与细节（4 天）

### T3.1 主题化列表项

- **做法**：`colors.xml` 补 `surface` / `on_surface`；`FileListAdapter` 改用 `ContextCompat.getColor` 与主题属性；新增 `values-night/colors.xml`
- **验收**：深色模式无白块，文字对比度达标

### T3.2 MIME 用系统映射

- **做法**：`getMimeType()` 改为 `MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)`，未知回退 `application/octet-stream`
- **验收**：删除 25 行 switch；apk / webp / mkv 等类型可正确打开

### T3.3 主线程零跨语言调用

- **做法**：`updateClipboardUI()` 改用本地缓存的布尔值（操作成功时更新），不再 `callAttr`
- **验收**：StrictMode 下无告警

### T3.4 Back / 手势适配

- **做法**：删除 `onBackPressed()`，改 `getOnBackPressedDispatcher().addCallback(...)`；手势导航与返回键行为一致
- **验收**：Android 13+ 预测性返回正常，无废弃 API 警告

### T3.5 诊断模块去重

- **做法**：删除 `ping_host` 中重复的端口探测与 `socket.time` 死代码；`full_diagnostics` 复用 `check_port`
- **验收**：诊断输出字段不变；单测覆盖跨网段判定

### T3.6 并发闸门

- **做法**：`SmbRepository` 用 `Semaphore(1)` 保护连接级操作；传输中禁用上传/删除按钮并提示「正在传输」
- **验收**：传输中点击其他操作不会静默卡死

---

## Phase 4：测试与 CI（4 天）

### T4.1 建立测试源集

- 新建 `app/src/test/java/...` 与 `app/src/androidTest/java/...`；`build.gradle` 补 `testOptions { unitTests.returnDefaultValues = true }`
- 用例清单见 [TESTPLAN.md](./TESTPLAN.md)

### T4.2 Python 侧测试（无需设备）

- 新增 `app/src/main/python/tests/test_paths.py`、`test_settings.py`、`test_diagnostics.py`
- PC 上执行 `python -m pytest app/src/main/python/tests`（纯逻辑模块不依赖 Chaquopy）
- 验收：覆盖路径规范化、排序、剪贴板约束、加密降级、跨网段判定，行覆盖率 ≥ 70%

### T4.3 Java 单测

- JUnit + Robolectric 覆盖 MIME 回退、`formatSize`、transferKey 生成、`TransferInfo` 序列化
- 验收：`gradlew testDebugUnitTest` 全绿

### T4.4 CI

- 新增 `.github/workflows/android.yml`：JDK 17 + `actions/setup-python@v5`（注入 `BUILD_PYTHON`）+ `gradlew assembleDebug testDebugUnitTest` + `pytest`
- 验收：PR 上自动跑通，APK 与测试报告作为制品上传

---

## 测试矩阵（摘要）

| 类型 | 范围 | 工具 | 频率 |
|---|---|---|---|
| 单元（Python） | 路径、排序、剪贴板、诊断、加密降级 | pytest | 每次提交 |
| 单元（Java） | MIME、formatSize、transferKey、序列化 | JUnit | 每次提交 |
| 集成（设备） | 连接→列举→上传→下载→续传→取消 | Espresso + 本地 Samba | 每日 |
| 手工回归 | 跨网段、权限、深色模式、旋转、大文件 | 清单 | 每个迭代 |

详细用例与判定标准见 [TESTPLAN.md](./TESTPLAN.md)。

---

## 风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| pysmb 分块读粒度不满足中断要求 | T1.1 延期 | 先用方案 B（关连接）保底，分块逐步接入 |
| 去掉全盘权限后老用户下载路径失效 | 用户投诉 | 启动时检测旧路径可写性，不可写则引导重选 SAF 目录，保留一个版本过渡 |
| ViewBinding 改造 diff 过大 | 回归风险高 | 先迁 layout、再删工厂方法，拆两个 PR；每步截图对比 |
| Python 3.8 语法限制 | 部分写法受限 | 代码保持 3.8 兼容；CI 用 3.8 跑 pytest |
| 无真实 SMB 服务器 | 集成覆盖不足 | CI 用 Samba 容器（`dperson/samba`）起本地共享 |

---

## 验收总标准

1. 干净环境（仅设 `BUILD_PYTHON`）下 `gradlew assembleDebug testDebugUnitTest` 通过
2. `MANAGE_EXTERNAL_STORAGE` 已移除，权限最小化
3. 500 MB 文件下载可 2 秒内取消、可续传、SHA256 一致
4. Keystore 异常时密码不丢失
5. `MainActivity` ≤ 400 行，UI 无手写控件树
6. 单测与集成测试在 CI 自动执行，覆盖率门槛 70%（Python）/ 60%（Java）
