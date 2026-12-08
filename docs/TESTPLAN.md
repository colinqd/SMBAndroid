# 测试计划与用例库

> 配套 [PLAN.md](./PLAN.md) 的 Phase 4。目标：把目前为零的测试覆盖拉到能拦截回归的水平。

---

## 1. 测试分层

| 层 | 名称 | 运行位置 | 工具 | 耗时 | 何时跑 |
|---|---|---|---|---|---|
| L1 | Python 单测 | PC / CI | pytest | < 5 s | 每次提交 |
| L2 | Java 单测 | PC / CI | JUnit4 + Robolectric | < 60 s | 每次提交 |
| L3 | 设备集成 | 真机 / 模拟器 + Samba | Espresso + UIAutomator | 10–20 min | 每日 / 发布前 |
| L4 | 手工回归 | 真机 | 清单 | 1–2 h | 每个迭代 |

---

## 2. 测试环境

### 2.1 设备矩阵

| 项 | 取值 |
|---|---|
| Android 版本 | 7.0（API 24，minSdk）、10（API 29，分区存储分界）、13（API 33，targetSdk） |
| ABI | arm64-v8a（主）、armeabi-v7a（兼容） |
| 屏幕 | 1080p 直屏、带手势导航机型 |
| 备注 | 无 x86 ABI，模拟器需选 arm64 镜像 |

### 2.2 SMB 服务端

推荐用容器统一环境，避免依赖真实 NAS：

```bash
docker run -d --name smbtest -p 445:445 \
  -v /data/smbtest:/share \
  dperson/samba -u "tester;Test@123" -s "share;/share;yes;no;no;tester"
```

三套服务端场景：

| 代号 | 说明 | 用途 |
|---|---|---|
| S1 | 同网段、SMBv2 开启、可读写 | 主路径 |
| S2 | 445 端口被防火墙 DROP | 诊断与报错文案 |
| S3 | 不同 C 段（如 10.x 对本机 192.168.x） | 跨网段提示 |

### 2.3 测试数据

| 文件 | 规格 | 用途 |
|---|---|---|
| `small.txt` | 1 KB 文本 | 基础上传下载 |
| `medium.bin` | 50 MB 随机字节 | 进度与稳定性 |
| `large.bin` | 500 MB 随机字节 | 取消、续传、SHA256 校验 |
| `中文名称 测试.docx` | 含空格与中文 | 路径与 MIME |
| `deep/a/b/c/d/e/` | 6 层目录 | 导航与上级 |
| `readonly.txt` | 服务端只读 | 错误路径 |

---

## 3. L1 — Python 单测用例

> 目录：`app/src/main/python/tests/`；这些模块不依赖 Chaquopy，可直接在 PC 跑。

| ID | 被测 | 用例 | 预期 |
|---|---|---|---|
| PY-01 | `_normalize_path` | `"/"` | `"\\"` |
| PY-02 | `_normalize_path` | `"a/b"` | `"\\a\\b\\"` |
| PY-03 | `_normalize_path` | `"\\\\a\\b"` | 不重复加前缀、不重复加尾部 |
| PY-04 | `_normalize_file_path` | `"/dir/f.txt"` | `"\\dir\\f.txt"`（末尾无 `\\`） |
| PY-05 | `get_full_path` | 根目录 `"/"` + name | `"/name"` |
| PY-06 | `get_full_path` | `"/a/b"` + name | `"/a/b/name"` |
| PY-07 | `_format_size` | 0 / 1023 / 1024 / 1048576 | `0.0 B` / `1023.0 B` / `1.0 KB` / `1.0 MB` |
| PY-08 | `_format_size` | 非数字字符串 | 返回空串且不抛异常 |
| PY-09 | 排序 | 目录/文件/大小写混合 | 目录在前，名称小写升序 |
| PY-10 | `load_path` | `conn_manager` 为 `None` | 返回空列表，不抛异常 |
| PY-11 | `load_path` | 条目缺 `file_size` 属性 | 跳过异常项，其余正常 |
| PY-12 | `paste_from_clipboard` | 剪贴板为空 | `[false, "剪贴板为空"]` |
| PY-13 | `paste_from_clipboard` | 源与目标相同 | `[false, "源和目标相同"]` |
| PY-14 | `paste_from_clipboard` | 跨共享 | `[false, "不支持跨共享操作"]` |
| PY-15 | `paste_from_clipboard` | cut 成功 | 成功后剪贴板被清空 |
| PY-16 | `check_cross_subnet` | 同 `192.168.1.x` | `cross_subnet=false` |
| PY-17 | `check_cross_subnet` | `10.0.0.5` 对 `192.168.1.x` | `cross_subnet=true` 且带 suggestion |
| PY-18 | `check_cross_subnet` | 非法 IP（`abc`） | `cross_subnet=false` + 格式无效提示 |
| PY-19 | `get_local_network_info` | 无网络 | `local_ip` 非空（回退 127.0.0.1），不抛异常 |
| PY-20 | 加密降级 | `CryptoHelper` 抛异常时保存 | 密码原文保留，不写 `password_encrypted=true` |
| PY-21 | 解析失败 | `servers.json` 内容损坏 | 返回 `{}` 且不抛异常 |
| PY-22 | 空密码 | `password=""` | 不调用加密，读回仍为空串 |

验收：`pytest --cov` 行覆盖率 ≥ 70%。

---

## 4. L2 — Java 单测用例

| ID | 被测 | 用例 | 预期 |
|---|---|---|---|
| JV-01 | `getMimeType` | `a.pdf` | `application/pdf` |
| JV-02 | `getMimeType` | `a.unknown` | `application/octet-stream` |
| JV-03 | `getMimeType` | `a.PNG`（大写） | `image/png` |
| JV-04 | `getMimeType` | 无后缀 | 不抛异常，回退 octet-stream |
| JV-05 | `formatSize` | 0 / 1024 / 1048576 | `0 B` / `1.0 KB` / `1.0 MB` |
| JV-06 | transferKey | 根目录 + 文件 | `ip_share_/file` |
| JV-07 | transferKey | 深层目录 | 无双斜杠 |
| JV-08 | `TransferInfo` | 序列化→反序列化 | 字段全等 |
| JV-09 | 旧记录迁移 | `.dat` 反序列化失败 | 不崩溃，重建空 Map |
| JV-10 | SAF 临时名 | 中文文件名 | 结果不含路径分隔符与非法字符 |
| JV-11 | `PyBridge`（新增） | 旧格式 `[true,"ok"]` | 映射为 `Result.ok` |
| JV-12 | `PyBridge`（新增） | 新格式 `{"ok":false,"msg":"x"}` | 映射为 `Result.err("x")` |

---

## 5. L3 — 设备集成用例

> 均在 S1 环境执行；带「回归」标记的是当前已知缺陷的验证点，未修复前应失败。

### 5.1 连接（C）

| ID | 步骤 | 预期 |
|---|---|---|
| C-01 | 填 S1 IP/端口/正确账号 → 连接 | 进入共享列表，无崩溃 |
| C-02 | C-01 但在表单直接填共享名 | 跳过共享列表，直接列根目录 |
| C-03 | 密码错误 | 错误对话框，可返回重试 |
| C-04 | IP 为空点连接 | 提示「请输入服务器IP」，不发请求 |
| C-05 | 对 S2 点「诊断」 | 端口关闭 + 三条建议 |
| C-06 | 对 S3 点「诊断」 | 「跨网段连接」+ 路由/防火墙提示 |
| C-07 | 连接成功后 Spinner 选已存连接 | 字段回填，密码正确解密 |
| C-08 | 保存连接→杀进程→重启→加载 | 配置仍在，密码可用 |
| C-09 | 删除连接 | 列表减少，重启后不出现 |
| C-10 | 连接中旋转屏幕 | 不崩溃，结果回显 |

### 5.2 浏览（B）

| ID | 步骤 | 预期 |
|---|---|---|
| B-01 | 进入含目录与文件的目录 | 目录在前、名称升序、大小/时间显示 |
| B-02 | 进 6 层目录 → 反复「上级」 | 逐级回退，最后停在根目录不越界 |
| B-03 | 点「主页」 | 回到共享列表 |
| B-04 | 前进/后退各 5 次 | 路径与列表同步，按钮禁用态正确 |
| B-05 | 左右滑屏 | 分别后退/前进，不误触列表滚动 |
| B-06 | 空目录 | 列表为空，不报错 |
| B-07 | 中文/空格/emoji 文件名 | 正常显示与进入 |
| B-08 | 浏览中旋转 | 路径保持，列表重载正确 |
| B-09 | 深层目录连按返回键 | 浏览器 → 共享列表 → 断开 |

### 5.3 文件操作（F）

| ID | 步骤 | 预期 |
|---|---|---|
| F-01 | 新建目录 `testdir` | 列表立即出现 |
| F-02 | 重命名为已存在名称 | 服务端报错并提示，不静默失败 |
| F-03 | 删除非空目录 | 提示错误，目录仍在（pysmb 不递归） |
| F-04 | 复制到另一目录 → 粘贴 | 目标出现副本，源保留 |
| F-05 | 剪切后粘贴 | 源消失、目标出现，剪贴板清空 |
| F-06 | 跨共享复制 | 拒绝并提示「不支持跨共享操作」 |
| F-07 | 对只读文件重命名 | 提示权限错误，文件不变 |

### 5.4 传输（T）

| ID | 步骤 | 预期 |
|---|---|---|
| T-01 | 上传 `small.txt` | 成功，列表刷新 |
| T-02 | 上传 `medium.bin`（50 MB） | 成功，进度可见且到 100% |
| T-03 | 上传 `large.bin`（500 MB）中途取消 | **2 秒内**停止（回归：当前不可用） |
| T-04 | 下载 `small.txt` → 系统应用打开 | 内容正确，MIME 正确 |
| T-05 | 下载 `large.bin`，断网后重进 | 弹「发现未完成记录」，可续传 |
| T-06 | 续传完成后比对 SHA256 | 与服务端一致 |
| T-07 | 下载中点取消 → 重进续传 | 偏移等于中断时文件大小，续传后 SHA256 一致（回归） |
| T-08 | 下载到 SAF 目录（中文名） | 文件出现在目标目录，名称正确 |
| T-09 | SAF 目录已有同名文件 | 覆盖成功，不产生 `file(1).txt` |
| T-10 | 传输中点其他列表操作 | 有明确提示，不静默卡死 |
| T-11 | 传输中旋转/切后台再回 | 任务不中断，进度继续 |

### 5.5 配置与安全（S）

| ID | 步骤 | 预期 |
|---|---|---|
| S-01 | 保存含中文与符号的密码 → 读回 | 完全一致 |
| S-02 | 检查 `filesDir/servers.json` | 密码字段非常文（带 `enc:v1:` 前缀） |
| S-03 | 手工损坏 `servers.json` → 启动 | 不崩溃，提示加载失败，可重新保存 |
| S-04 | 覆盖安装升级 | 旧配置可用（迁移不丢数据） |
| S-05 | `aapt dump permissions` | 仅 INTERNET / ACCESS_NETWORK_STATE |

### 5.6 兼容与 UI（U）

| ID | 步骤 | 预期 |
|---|---|---|
| U-01 | 深色模式 | 列表、对话框、输入框无白块残留 |
| U-02 | 大字体（1.3x） | 按钮文字不裁切、不错位 |
| U-03 | 手势导航返回 | 行为与返回键一致 |
| U-04 | 分屏/多窗口 | 不崩溃，列表可滚动 |
| U-05 | 弱网（限速 100 KB/s） | 超时提示可读，不 ANR |

---

## 6. 性能与稳定性指标

| 指标 | 阈值 | 测法 |
|---|---|---|
| 冷启动到可操作 | < 2.5 s（中端机） | `adb shell am start -W` |
| 1000 项目录首次渲染 | < 800 ms | 手工计时 / Perfetto |
| 传输中主线程卡顿 | 无 > 200 ms 掉帧 | Perfetto / StrictMode |
| 连续传输 3 次 500 MB | 无 OOM、无崩溃 | 手测 + `adb logcat` |
| 后台待机 30 min | 内存回落，无泄漏 | LeakCanary（建议 Phase 3 引入） |

---

## 7. 执行与报告

- 每迭代末：L1 + L2 全量，L3 瘫 C/B/F/T/S 各至少 1 条主路径
- 发布前：L3 全量 + L4 清单全量
- 缺陷分级：阻塞（崩溃/数据丢失）> 严重（功能不可用）> 一般（体验）> 轻微
- 报告字段：用例 ID、结果、设备/版本、SMB 环境代号、日志片段、截图

### 当前应有的预期结果

按现有代码（未修复 P0），以下用例应**失败**，修复后转为通过，可直接作为验收凭据：

- T-03（上传取消 2 秒内生效）
- T-07（下载取消与续传偏移正确）
- S-05（权限最小化）
- S-01 在 Keystore 异常场景下（需 mock）


---

## 8. 已落地的测试基建（Phase 4）

### 8.1 目录与命令

| 层 | 位置 | 命令 | 当前规模 |
|---|---|---|---|
| L1 Python 单测 | 	ests/python/ | python -m pip install -r tests/python/requirements.txt 然后 python -m pytest tests/python -q | 66 项 |
| L2 Java 单测 | pp/src/test/java/ | gradlew testDebugUnitTest | 52 项 |
| L3 仪器测试 | pp/src/androidTest/java/ | gradlew assembleDebugAndroidTest（仅编译）/ connectedDebugAndroidTest（需设备） | 2 项 |
| 构建门禁 | — | gradlew clean assembleDebug testDebugUnitTest | — |

Windows 下执行前需要设置 BUILD_PYTHON（或写在 local.properties）：

`powershell
.\gradlew.bat clean assembleDebug testDebugUnitTest
`

### 8.2 已覆盖的回归点

| 用例 | 层 | 守护的问题 |
|---|---|---|
| 	est_transfer.py（11 项） | L1 | 取消在块边界生效、已写字节保留、进度累加（P0-01） |
| 	est_settings_crypto.py（18 项） | L1 | 加密失败不丢密码、解密失败不回空串、前缀协议（P0-04） |
| 	est_diagnostics.py（19 项） | L1 | 一次诊断只建连一次、同/跨网段分支（P2-01） |
| 	est_file_browser.py（22 项） | L1 | 排序、剪贴板约束、跨共享拒绝 |
| TransferKeysTest（7 项） | L2 | 续传键无双斜杠 |
| TransferRecordStoreTest（8 项） | L2 | 记录 JSON 化后可增字段（P2-05） |
| ResponseParserTest（11 项） | L2 | 新旧两种响应格式归一（P1-04） |
| SessionStateTest（10 项） | L2 | 标题/列表/返回栈永不错位（P2-08） |
| ConnectionScreenSmokeTest（2 项） | L3 | 启动不崩、首屏是连接页 |

### 8.3 CI

.github/workflows/android.yml（push / PR / 手动触发）：

1. JDK 17 + Python 3.8（Chaquopy 构建期需要，3.8 才能正常编译 .pyc）
2. python -m pytest tests/python -q → L1
3. gradle assembleDebug testDebugUnitTest → 构建 + L2
4. gradle assembleDebugAndroidTest → L3 可编译校验（不在 CI 跑真机）
5. 上传 	est-reports 与 pp-debug.apk

> 注意：工程内只有 gradlew.bat（无 unix gradlew），因此 CI 用
> gradle/actions/setup-gradle 安装 8.13 后直接调 gradle。

### 8.4 仍需真机手工执行的部分

下列用例依赖真实 SMB 服务端与设备，未纳入自动化，按第 2 节环境手工回归：

- T-03 / T-07（500 MB 下载取消与续传 SHA256 比对）
- C-01 ~ C-10（真实连接、错误密码、跨网段诊断）
- F-01 ~ F-07（服务端侧的重命名/删除/跨共享）
- T-08 / T-09（SAF 目录写入与同名覆盖）