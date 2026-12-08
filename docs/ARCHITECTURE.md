# SMB 文件管理器 — 架构与功能审查

> 版本：对应 `versionName 2.0` / `versionCode 2`（分支 `main`）
> 审查范围：`app/src` 全部 Java 与 Python 源码、Gradle 配置、Manifest、资源、Git 历史
> 结论基线：功能完整可用的单模块 Android 应用，主要风险集中在「传输取消」「存储权限」「加密降级」三处

---

## 1. 项目定位

一个 **Android 原生 SMB/CIFS 网络文件管理器**。核心特点是用 **Chaquopy** 把 CPython 嵌进 APK，SMB 协议完全交给 Python 的 `pysmb` 实现；Java 只负责 UI 与 Android 平台能力（权限、SAF、加密、文件打开）。

选型收益：SMB 协议细节（NTLM、目录列举、偏移读取）由成熟库承担，避免手写 SMB2 报文。
选型代价：APK 体积（含 CPython 解释器 + 双 ABI）、跨语言调用开销、Python 侧无法直接访问 Android UI 线程。

---

## 2. 代码规模与职责

| 文件 | 行数 | 职责 | 关键点 |
|---|---|---|---|
| `app/src/main/java/org/smbclient/app/MainActivity.java` | 1948 | 全部 UI + 全部业务编排 | 单 Activity 巨石，`setupUI()` 单方法 237 行 |
| `app/src/main/java/org/smbclient/app/FileListAdapter.java` | 176 | 文件列表 ListView 适配器 | 纯代码构建行布局，颜色写死 |
| `app/src/main/java/org/smbclient/app/CryptoHelper.java` | 132 | Android Keystore + AES-256-GCM | 静态方法，供 Python 反向调用 |
| `app/src/main/python/connection.py` | 448 | SMB 连接管理与全部文件操作 | 所有方法返回 JSON 字符串 |
| `app/src/main/python/file_browser.py` | 276 | 目录浏览状态、剪贴板、路径拼接 | 持有 `current_files` / `clipboard` |
| `app/src/main/python/network_diagnostics.py` | 191 | 网段判断、端口探测、诊断建议 | 纯 socket，无 Android 依赖 |
| `app/src/main/python/settings.py` | 156 | `servers.json` 读写 + 密码字段加解密 | 通过 Chaquopy 调 Java 加密 |

合计约 3.3k 行有效代码。

---

## 3. 技术栈与构建

### 3.1 构建链

- AGP `8.13.0`，Gradle Wrapper `8.13`（腾讯云镜像），`sourceCompatibility/targetCompatibility = Java 11`
- `compileSdk 33` / `minSdk 24` / `targetSdk 33`，`applicationId org.smbclient.app`
- ABI：`armeabi-v7a`、`arm64-v8a`（无 x86，模拟器需 arm 镜像）
- 仓库：阿里云 google/central/gradle-plugin/public + jitpack，`RepositoriesMode.PREFER_SETTINGS`

### 3.2 Python 运行时（Chaquopy）

```gradle
python {
    version "3.8"
    buildPython "C:\\Users\\DHL\\AppData\\Local\\Programs\\Python\\Python310\\python.exe"  // 写死本机路径
    pip { install "pysmb==1.2.9.1" }
}
```

- 构建期需要本机 Python 3.10 作为 pip 宿主，运行期是 3.8 解释器
- `sourceSets.main.python.srcDirs = ['src/main/python']`
- `jniLibs.srcDirs = ['libs']`（当前 `libs` 下无自定义 so，依赖由 Chaquopy 注入）

### 3.3 依赖与产物

- 运行时依赖仅 `appcompat 1.5.1`、`material 1.7.0`、`constraintlayout 2.1.4`；`material` 实际未被使用（UI 全部手写 `LinearLayout`）
- 无网络库、无 ViewModel/LiveData、无协程/RxJava
- debug APK 约 **26.8 MB**（`app/build/intermediates/apk/debug/app-debug.apk`）
- release：`minifyEnabled false`，未配置 signingConfig，需手工签名

### 3.4 权限（Manifest）

| 权限 | 用途 | 评价 |
|---|---|---|
| `INTERNET` | SMB over TCP | 必需 |
| `ACCESS_NETWORK_STATE` | 网络状态 | 代码中未实际使用 |
| `WRITE_EXTERNAL_STORAGE` (maxSdk 28) | 旧版下载目录 | 可被 SAF 取代 |
| `READ_EXTERNAL_STORAGE` (maxSdk 32) | 旧版读取 | 可被 SAF 取代 |
| `MANAGE_EXTERNAL_STORAGE` | 全盘文件访问 | **与业务无关，需移除** |

`application` 上还开了 `requestLegacyExternalStorage="true"` 与 `usesCleartextTraffic="true"`（后者对 SMB 明文协议无影响，但无必要）。

---

## 4. 分层架构

```mermaid
graph TD
    A["MainActivity<br/>单 Activity / 手写 UI"] -->|"callAttr + JSON 字符串"| B["Chaquopy 桥"]
    B --> C["FileBrowser<br/>路径 / 剪贴板状态"]
    B --> D["SMBConnectionManager<br/>连接 + 文件操作"]
    C --> D
    D --> E["pysmb SMBConnection<br/>NTLMv2 / TCP 445"]
    D --> F["NetworkDiagnostics"]
    D --> G["Settings<br/>servers.json"]
    G -->|"Python 调 Java 静态方法"| H["CryptoHelper<br/>AndroidKeyStore AES-GCM"]
    A --> H
    A --> I["SAF DocumentsContract<br/>FileProvider / ACTION_VIEW"]
```

### 4.1 跨语言契约

- Java → Python：`py.getModule("connection").callAttr("方法", 参数...)`
- Python → Java：`from org.smbclient.app import CryptoHelper`
- 返回值**统一是 JSON 字符串**，但存在两种格式并存：
  - `[bool, message]`：连接、增删改、剪贴板、上传等绝大多数方法
  - `{"success", "message", "total_bytes", "transferred_bytes"}`：`download_file_resume`
- Java 侧用 `JSONArray` / `JSONObject` 手工解析，模板代码高度重复
- 线程模型：Python 调用一律在 `new Thread` 中执行，结果经 `mainHandler.post` 回主线程

### 4.2 状态归属（重要）

| 状态 | 持有者 | 持久化 |
|---|---|---|
| 当前连接 `/ 共享` | `SMBConnectionManager.conn / current_share` | 否（保存的连接另存） |
| 当前目录 | Python `FileBrowser.current_path` **与** Java `currentPath` 双份 | 否 |
| 后退/前进历史 | Java `backStack` / `forwardStack` | 否（`configChanges` 兜住旋转） |
| 剪贴板 | Python `FileBrowser.clipboard` | 否 |
| 已保存连接 | Python `Settings` → `servers.json` | 是（`getFilesDir`） |
| 断点续传记录 | Java `transferRecords` | 是（`transfer_records.dat`，Java 序列化） |

双份目录状态是目前最容易出错的地方：任何一处路径推算不一致都会造成列表与标题不符。

---

## 5. 功能清单

### 5.1 连接管理

- 表单：服务器 IP、端口（默认 445）、用户名、密码、共享名（可空）
- 连接前自动诊断：网段判断 + 445 端口探测；失败按「跨网段 / 同网段 / 端口关闭」输出不同排错文案
- 共享名为空 → `listShares()` 后进入共享列表页供选择
- 独立「诊断」按钮：本地 IP/主机名/`/24` 前缀、跨网段判定、端口连通性、建议列表，结果可复制
- 已保存连接：保存 / 加载 / 删除 / Spinner 回填，密码加密落盘

### 5.2 浏览与导航

- ListView 行：图标（📁/📄）、名称、大小、修改时间；目录优先、名称升序（Python 侧排序）
- 后退 / 前进双栈、主页（回共享列表）、上级目录、刷新
- 左右滑手势前进/后退（`GestureDetector` + `dispatchTouchEvent`）
- 返回键降级链：浏览器 → 共享列表 → 断开连接

### 5.3 文件操作

- 新建目录、重命名、删除（带确认框）
- 复制 / 剪切 / 粘贴：应用内剪贴板，**禁止跨共享**，源与目标相同会拒绝
- 上传：`ACTION_GET_CONTENT` → 拷贝到 `cacheDir/upload_temp_*` → `storeFile` → 删临时文件
- 打开/下载：下载到 `cacheDir/downloads` → `FileProvider` + 手工 MIME 表 → 系统应用打开
- **断点续传下载**：key = `serverIp_share_path/filename`，记录偏移量；支持继续 / 重新下载 / 删除记录；`retrieveFileFromOffset` 追加写
- **自定义下载目录**：`ACTION_OPEN_DOCUMENT_TREE` + `takePersistableUriPermission`，先下到缓存再 `DocumentsContract.createDocument` 复制过去（同名复用 docId 覆盖）

### 5.4 安全

- `CryptoHelper`：`AndroidKeyStore` 生成不可导出 AES-256 密钥，`AES/GCM/NoPadding`，128-bit tag，随机 IV
- 存储格式：`Base64(IV || ciphertext)`，`Base64.NO_WRAP`
- 老数据兼容：`settings.py` 用 `password_encrypted` 标记判断是否需要解密

---

## 6. 关键流程

### 6.1 连接

```mermaid
sequenceDiagram
    participant UI as MainActivity
    participant Py as SMBConnectionManager
    participant Diag as NetworkDiagnostics
    participant SMB as pysmb
    UI->>Py: connect(ip, port, user, pwd, share)
    Py->>Diag: check_cross_subnet(ip)
    Py->>Diag: check_port(ip, 445)
    alt 端口不通
        Py-->>UI: [false, 排错文案]
    else 端口通
        Py->>SMB: SMBConnection(...).connect()
        SMB-->>Py: ok
        Py->>SMB: listShares()
        Py-->>UI: [true, "连接成功"]
    end
    UI->>UI: share 为空 → 共享列表 / 否则 loadPath("/")
```

### 6.2 断点续传下载（缓存目录路径）

1. `downloadWithResume` 计算 `transferKey`，查 `transferRecords`
2. 有记录 → 弹「继续 / 重新下载 / 删除记录」；无记录 → 选保存位置
3. `performDownload` → Python `download_file_resume(..., start_offset)` → `open(local, 'ab' if offset else 'wb')` → `retrieveFileFromOffset`
4. 成功删记录；`cancelTransfer` 为真则把已传字节写回记录；异常则展示 `message`

### 6.3 SAF 目录下载

1. 选目录 → `takePersistableUriPermission` → `startDownloadToUri`
2. 下载到 `cacheDir/download_temp_<ts>_<safeName>`
3. 成功后 `getOrCreateDocumentUri`（先按名字查子项）→ `copyTempFileToUri` → 删临时文件

---

## 7. 审查发现

### P0 — 功能/合规硬伤

1. **传输取消是「假取消」**
   `cancelCurrentTransfer()` 只置 `cancelTransfer = true`（`MainActivity.java:1359`），而 Python `retrieveFileFromOffset` 是阻塞调用，中途不检查该标志。用户必须等整个文件传完或连接报错，才会看到「已暂停」。大文件场景等于不可取消。上传仅在写缓存循环里检查（`MainActivity.java:1128`），SMB 上传阶段同样不可中断。

2. **上传无进度且双倍磁盘占用**
   整个文件先完整复制到 `cacheDir` 再交给 pysmb（`MainActivity.java:1120`），进度条恒为 0，1 GB 文件需要 1 GB 缓存空间。

3. **`MANAGE_EXTERNAL_STORAGE` 与业务无关**
   `AndroidManifest.xml:6` 申请全盘访问，上架 Google Play 会被直接驳回；真正的下载路径已由 SAF 解决。`requestLegacyExternalStorage` 同理应移除。

4. **加密失败静默降级会永久丢密码**
   `_encrypt_connection_data` 无论 `encrypt_value` 是否成功都写 `password_encrypted = True`（`settings.py:100`）。一旦 Keystore 异常，明文被标记为密文，下次加载解密返回 `""`，密码不可恢复。`CryptoHelper.isEncrypted()` 用「Base64 解码长度 > 12」猜密文（`CryptoHelper.java:121`）同样不可靠。

### P1 — 架构与可维护性

5. **单 Activity 1948 行 + 纯代码 UI**：`setupUI()` 237 行（`MainActivity.java:230`），连接页/浏览页/共享页三个 Card 塞在一个垂直 `LinearLayout` 里靠 `setVisibility` 切换；无 Fragment、无 layout XML、无 ViewBinding；旋转靠 `configChanges` 硬扛而非状态恢复。
6. **零测试**：`junit` / `espresso` 依赖已声明，但 `app/src` 下只有 `main`（`app-debug-androidTest.apk` 是空壳）。
7. **后台任务裸 `new Thread`**：约 15 处 `new Thread(...).start()`，无线程池、无生命周期约束；Activity 销毁后回调仍会 `mainHandler.post` 到已失效视图。
8. **JSON 字符串契约 + 两套格式**：`[bool,msg]` 与 `{success,...}` 混用，Java 侧重复 `try { JSONArray } catch` 模板，新增 Python 方法必须在 Java 复刻一遍解析。
9. **构建不可移植**：`buildPython` 写死 `C:\Users\DHL\...`（`app/build.gradle:24`）；`ANDROID_STUDIO_GUIDE.md` 仍写「JDK 8 或 11」，而 AGP 8.13 实际要求 JDK 17。

### P2 — 细节缺陷

10. `network_diagnostics.py:15` 的 `socket.time.time()` 是死代码（`socket` 无 `time` 属性，靠 `hasattr` 兜住）；`ping_host()` 实为 445 端口 TCP 探测，与 `check_port()` 重复。
11. `FileListAdapter` 行背景写死 `Color.WHITE`、文字写死 `#333333`（`FileListAdapter.java:58`），绕过 `colors.xml`，深色模式必然割裂。
12. `updateClipboardUI()` 在主线程同步 `callAttr("has_clipboard")`（`MainActivity.java:1610`），跨语言调用阻塞 UI。
13. `onBackPressed()` 已废弃，未适配 `OnBackPressedDispatcher` / 预测性返回。
14. 断点记录用 `ObjectInputStream` 反序列化（`MainActivity.java:1695`），类结构一改全量失效，且无版本号。
15. MIME 表手工维护 25 个后缀，可用 `MimeTypeMap` 取代。
16. SAF 临时名 `replaceAll("[^a-zA-Z0-9._-]", "_")`（`MainActivity.java:1783`）会把中文名全变下划线，排查困难。
17. `MainActivity.onBackPressed()` 中 `goBack()` 与 `loadPath()` 都会改 `currentPath`，与 Python `FileBrowser.current_path` 存在不同步窗口。
18. `SMBConnectionManager._lock` 串行化所有操作，但 UI 层不区分「列表加载中」「传输中」，并发操作会静默排队而非提示。

---

## 8. 演进方向（摘要）

1. 先把传输改成可中断的分块实现，并移除多余存储权限
2. 拆 UI 结构（Fragment + XML/ViewBinding），业务下沉到 `SmbRepository`
3. 统一跨语言契约（`{ok, msg, data}` + 单层 `PyBridge`）
4. 补单元测试与可移植构建

详细任务、验收标准与排期见 [PLAN.md](./PLAN.md)。
