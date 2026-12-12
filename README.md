# SMBAndroid · SMB 文件管理器

一个 Android 原生 SMB/CIFS 网络文件管理器。SMB2 / SMB2.1 / SMB3.x 由 Java 侧的 [smbj](https://github.com/hierynomus/smbj) 实现；SMB1 由 Python 的 [pysmb](https://pysmb.readthedocs.io/) 实现，通过 [Chaquopy](https://chaquo.com/chaquopy/) 嵌入 APK。Java 负责 UI 与 Android 平台能力（权限、SAF、加密、文件打开）。

## 功能

- **启动解锁**：冷启动必须先输入用户名与密码，首次使用时引导设置；解锁状态只在 Activity 重建（如旋转）时保留，进程重启后必须重新解锁
- **设置页**：修改解锁用户名与密码，需先校验当前密码；改完立即重新上锁，让用户用新凭据走一次真实解锁流程
- **连接页**：下拉框列出已保存连接，首项「＋ 新建连接」与右侧「新建」按钮双入口，选中即回填表单；端口与共享名并排一行，操作按钮归并为「连接 / 诊断」「保存 / 删除」两组，设置入口单独一行
- **协议选择**：自动（优先 SMB2/3，失败回退 SMB1）、仅 SMB2/3、仅 SMB1；选择结果随连接配置一起保存，重启后仍生效
- **连接管理**：IP / 端口 / 账号 / 共享名；连接前自动做网段判定与 445 端口探测，诊断结果以逐行中文呈现（而非原始 JSON）；连接配置可保存、新建、删除
- **断线一键重连**：浏览页操作遇到连接失效（共享被关闭、传输层断开等）时，弹「重新连接」对话框，用最近一次连接的参数一键重连并回到用户所在的目录；重连参数只存活在内存中，主动断开即清除
- **SMB2/3 共享访问**：SMB2/3 协议不支持自动枚举共享，连接时会引导手动输入共享名；SMB 状态码会翻译成中文提示（如账号密码错误、共享不存在、文件被占用）
- **浏览与导航**：目录优先排序、大小与修改时间；后退 / 前进 / 上级 / 主页；左右滑手势；返回键逐级降级；导航原子化——先加载成功再切换路径，失败时停留在原目录并提示，杜绝路径标题与列表内容错位
- **文件操作**：新建目录、重命名、删除、复制 / 剪切 / 粘贴（应用内剪贴板，禁止跨共享）；剪贴板支持多个条目，粘贴时逐项执行并汇总结果
- **多选批量操作**：长按任意条目进入多选模式，点选切换、全选一键翻转，支持批量复制 / 剪切 / 删除 / 重命名；浏览页操作栏改为两行紧凑布局，按钮与字体更小，列表一屏可见更多条目
- **上传**：流式上传，实时进度，可中途取消
- **下载**：断点续传（暂停 / 继续 / 删除记录）；支持应用私有目录或 SAF 自选目录；下载后可交给系统应用打开
- **安全**：
  - 服务器密码经 Android Keystore + AES-256-GCM 加密后落盘；加密不可用时保留明文而不是写坏数据
  - 密钥失效（如换机、卸载重装）时，解密失败的连接会在 UI 侧留空并提示重新输入，绝不把密文回填到密码框
  - 应用解锁密码用 PBKDF2-HMAC-SHA256（120000 次迭代、16 字节随机盐、256 bit）存哈希，不落明文、不可逆

## 环境要求

| 项 | 版本 |
|---|---|
| JDK | **17**（AGP 8.13 强制要求） |
| Android SDK | compileSdk 33 / minSdk 24 / targetSdk 33 |
| Gradle | 8.13（wrapper 已配置腾讯云镜像） |
| 构建用 Python | 3.8 – 3.12（Chaquopy 构建期需要；3.8 可正常编译 `.pyc`） |
| 运行期 Python | 3.8（Chaquopy 内置） |

ABI 仅包含 `armeabi-v7a` 与 `arm64-v8a`，x86 模拟器无法安装。

## 构建

`app/build.gradle` 的 `buildPython` 按以下顺序解析，无需改代码：

1. 环境变量 `BUILD_PYTHON`
2. `local.properties` 中的 `buildPython=...`（已 gitignore）
3. PATH 中的 `python`

```powershell
# Windows
$env:BUILD_PYTHON="C:\Users\<你>\AppData\Local\Programs\Python\Python312\python.exe"
.\gradlew.bat assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

## 测试

```powershell
# L1 Python 单测（77 项，不依赖 Android）
python -m pip install -r tests/python/requirements.txt
python -m pytest tests/python -q

# L2 Java 单测（135 项）
.\gradlew.bat testDebugUnitTest

# L3 仪器测试编译校验（实跑需 arm64 设备）
.\gradlew.bat assembleDebugAndroidTest

# 完整门禁
.\gradlew.bat clean assembleDebug testDebugUnitTest
```

CI：`.github/workflows/android.yml`，每次 push / PR 自动跑上述 L1 + L2 并上传 APK 与测试报告。

## 项目结构

```
app/src/main/java/org/smbclient/app/
  MainActivity.java          宿主：Python 初始化、权限、页面切换、返回键、解锁闸门
  FileListAdapter.java       文件列表适配器（ViewBinding 行布局）
  CryptoHelper.java          Android Keystore + AES-256-GCM
  security/                  应用自有登录凭据
    PasswordHasher.java        PBKDF2-HMAC-SHA256 哈希 / 校验 / 输入规则
    AppCredentialsStore.java   只存盐与哈希的 SharedPreferences 封装
  smb/                       业务层（UI 零跨语言调用）
    SmbRepository.java         收发所有 callAttr，线程池 + 连接闸门
    SmbBackend.java            后端抽象（list / 传输 / 共享 / 取消）
    Smb2Backend.java           SMB2/3 实现（smbj）
    PythonSmbBackend.java      SMB1 实现（pysmb）
    SmbProtocol.java           协议取值与自动回退策略
    SmbPaths.java              UI 路径与 SMB 路径转换
    ConnectionInfo.java        已保存连接的字段与 JSON 映射
    ResponseParser.java        新旧 JSON 响应归一为 Result
    SessionState.java          目录 / 前进后退栈的单一来源
    TransferRecordStore.java   断点记录（JSON + version）
    DiagnosticsFormatter.java  诊断 JSON -> 逐行中文，纯函数便于单测
  ui/
    ConnectionSelection.java  下拉框占位项与选中位置映射（纯函数可单测）
    LockFragment.java          解锁 / 首次设置页
    ConnectionFragment.java    连接页（含设置入口与诊断展示）
    BrowserFragment.java       浏览页（含传输）
    SharesFragment.java        共享列表页
    SettingsFragment.java      设置页（改用户名 / 密码）
app/src/main/python/
  connection.py              SMB 连接 + 文件操作 + 可取消分块传输
  file_browser.py            目录状态、剪贴板、路径拼接
  network_diagnostics.py     网段判定与端口探测（单次探测）
  settings.py                servers.json 读写与密码加解密
```

## 权限

只申请 `INTERNET` 与 `ACCESS_NETWORK_STATE`。文件读写全部通过 SAF 或应用私有目录完成，不申请任何存储权限。

## 仓库卫生

以下内容不进入版本库（见 `.gitignore`）：`local.properties`、`keystore` / 签名材料、`.backup_device/`（真机导出的服务器配置与传输记录）、调试截图与 `uiautomator` 导出、临时提交信息文件。提交前请用 `git check-ignore -v <path>` 复核。

## 文档

- [架构与功能审查](docs/ARCHITECTURE.md)
- [修复 / 优化 / 测试计划](docs/PLAN.md)
- [测试计划与用例库](docs/TESTPLAN.md)
- [缺陷追踪清单](docs/ISSUES.md)
- [Android Studio 使用指南](ANDROID_STUDIO_GUIDE.md)
