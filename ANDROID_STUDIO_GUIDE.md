# SMB 文件管理器 - Android

## 版本 2.2

### 项目概述

本项目是一个 Android 原生 SMB 文件管理器，使用 **Chaquopy** 框架在 Android 中运行 Python 代码实现 SMB 协议功能。

### 技术栈
- **Android Studio** - IDE
- **Gradle** - 构建工具
- **Chaquopy** - Python for Android框架
- **Android 原生 UI** - Java 实现
- **pysmb** - SMB协议支持

---

## 版本更新

### v2.2 新特性（当前版本，versionCode 4）

#### 启动解锁与设置
- **冷启动解锁**：首次使用引导设置用户名与密码；之后每次冷启动都必须解锁（旋转等配置变更不重复解锁，进程重启必须重新解锁）
- **设置页改凭据**：连接页「设置」入口，需先校验当前密码；改完立即重新上锁，用新凭据走一次真实解锁
- 解锁密码用 PBKDF2-HMAC-SHA256（120000 次迭代、16 字节随机盐、256 bit）存哈希，不落明文

#### 缺陷修复
- **密码解密失败不再回填密文**：密钥失效时密码框留空并提示重新输入（`ConnectionInfo.usablePassword()`）
- **网络诊断可读化**：原始 JSON 改为逐行中文（目标地址 / 本机地址 / 网段判断 / 主机状态 / 端口状态 / 建议），域名目标不再误报「IP 地址格式无效」
- 移除与业务无关的 `MANAGE_EXTERNAL_STORAGE` 等存储权限，仅保留 `INTERNET` / `ACCESS_NETWORK_STATE`

#### 工程化
- L1 pytest 66 项 + L2 JUnit 76 项 + L3 Espresso 3 项（编译校验），GitHub Actions CI
- `.backup_device/`、调试截图、`uiautomator` 导出等含真实凭据的产物不入库

### v2.1 新特性
- 传输真可取消：Python 侧 256 KB 分块 + 取消令牌，块边界中止
- 上传改流式并带进度；取消后清理远端残留
- 连接闸门 + 独立控制通道，传输期间取消/进度查询不被阻塞
- 断点记录改 JSON + version，字段增删不再整体失效

### v2.0 新特性

#### 安全增强
- **用户信息加密** - 使用 Android Keystore + AES-256-GCM 加密存储密码
- 密钥由系统安全管理，应用卸载后自动销毁
- 向后兼容旧版本数据

#### 下载功能增强
- **断点续传下载** - 支持大文件分次下载
- **自定义下载目录** - 使用 SAF (Storage Access Framework) 选择任意目录
- **下载进度管理** - 支持暂停、继续、删除下载记录

#### 用户体验优化
- 文件操作对话框添加取消按钮
- 断点续传对话框支持删除记录
- 改进错误提示信息

#### Bug 修复
- 修复下载 Broken Pipe 错误
- 修复 SAF 下载无法保存到指定目录问题
- 修复临时文件冲突问题

---

## 环境要求

1. **Android Studio** (最新稳定版)
2. **JDK 17**（AGP 8.13 强制要求；JDK 8/11 已不可用）
3. **Android SDK** (compileSdk 33、minSdk 24)
4. **Android NDK** (Chaquopy 会自动下载)
5. **构建用 Python 3.8–3.12**（Chaquopy 构建期需要，不要求与运行时的 3.8 一致）

### 配置构建用 Python（必需）

`app/build.gradle` 中的 `buildPython` 不再写死本机路径，而是按以下顺序解析：

1. 环境变量 `BUILD_PYTHON`（完整路径或可执行名）
2. `local.properties` 中的 `buildPython=...`（该文件已被 gitignore，适合个人本地配置）
3. PATH 中的 `python`

Windows 下永久配置：

```powershell
[Environment]::SetEnvironmentVariable("BUILD_PYTHON", "C:\Users\<你>\AppData\Local\Programs\Python\Python312\python.exe", "User")
```

只改 `local.properties` 的写法：

```properties
sdk.dir=D\:\\Program Files\\Android\\SDK
buildPython=C\:\\Users\\<你>\\AppData\\Local\\Programs\\Python\\Python312\\python.exe
```

构建时 Gradle 会打印一行 `Chaquopy buildPython = ...`，可据此确认解析结果。

> 注：ABI 仅包含 `armeabi-v7a` 与 `arm64-v8a`，模拟器需选 arm64 镜像，x86 模拟器无法安装。

---

## 快速开始

### 1. 打开项目

1. 启动Android Studio
2. 选择 `File` → `Open`
3. 导航到项目目录
4. 点击 `OK`
5. 等待Gradle同步完成（首次可能需要几分钟）

### 2. 配置Chaquopy

Chaquopy需要许可证才能使用所有功能：

#### 免费版（有功能限制）
- 自动应用，无需配置
- APK文件较大
- 有启动提示

#### 完整版（推荐）
1. 访问 https://chaquo.com/chaquopy/
2. 获取许可证密钥
3. 在 `app/build.gradle` 中添加：
```gradle
android {
    defaultConfig {
        python {
            license "你的许可证密钥"
        }
    }
}
```

### 3. 同步依赖

1. 点击Android Studio顶部的 `Sync Project with Gradle Files` 按钮
2. 或选择 `File` → `Sync Project with Gradle Files`
3. 等待所有依赖下载完成

### 4. 编译APK

#### Debug版本（测试用）
1. 选择 `Build` → `Build Bundle(s) / APK(s)` → `Build APK(s)`
2. 或点击工具栏的绿色播放按钮（Run）
3. 编译完成后会显示APK位置通知

#### Release版本（发布用）
1. 选择 `Build` → `Generate Signed Bundle / APK`
2. 选择 `APK`
3. 配置签名密钥
4. 选择 `release` build variant
5. 点击 `Finish`

---

## 项目结构

```
SmbAndroid/
├── gradle/                              # Gradle wrapper
├── app/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/org/smbclient/app/
│   │   │   │   ├── MainActivity.java        # Java主Activity：Python初始化、页面切换、解锁闸门
│   │   │   │   ├── FileListAdapter.java     # 文件列表适配器
│   │   │   │   ├── CryptoHelper.java        # Android Keystore + AES-256-GCM
│   │   │   │   ├── security/                # 应用解锁凭据
│   │   │   │   │   ├── PasswordHasher.java      # PBKDF2 哈希 / 校验 / 输入规则
│   │   │   │   │   └── AppCredentialsStore.java # 只存用户名、盐与哈希
│   │   │   │   ├── smb/                     # 业务层（UI 不直接跨语言调用）
│   │   │   │   │   ├── SmbRepository.java       # 线程池 + 连接闸门 + 控制通道
│   │   │   │   │   ├── ResponseParser.java      # JSON 响应归一为 Result
│   │   │   │   │   ├── SessionState.java        # 目录 / 前进后退栈
│   │   │   │   │   ├── DiagnosticsFormatter.java# 诊断 JSON -> 逐行中文
│   │   │   │   │   └── TransferRecordStore.java # 断点记录（JSON + version）
│   │   │   │   └── ui/                      # Lock / Connection / Browser / Shares / Settings
│   │   │   ├── python/
│   │   │   │   ├── __init__.py
│   │   │   │   ├── connection.py            # SMB连接管理 + 可取消分块传输
│   │   │   │   ├── file_browser.py          # 文件浏览器 / 剪贴板 / 路径拼接
│   │   │   │   ├── network_diagnostics.py   # 网段判定与端口探测
│   │   │   │   └── settings.py              # 设置管理(含加密)
│   │   │   ├── res/                         # layout / values / values-night / xml
│   │   │   └── AndroidManifest.xml
│   │   ├── test/java/org/smbclient/app/     # JVM 单测（76 项）
│   │   └── androidTest/java/org/smbclient/app/ # Espresso 冒烟（3 项，编译校验）
│   ├── build.gradle                         # App模块配置
│   └── proguard-rules.pro
├── tests/python/                        # pytest 用例（66 项）
├── docs/                                # ARCHITECTURE / PLAN / TESTPLAN / ISSUES
├── .github/workflows/android.yml        # CI
├── README.md
├── build.gradle                         # 项目配置
├── settings.gradle                      # 项目设置
└── ANDROID_STUDIO_GUIDE.md             # 本文件
```

---

## 功能特性

### 应用安全
- **冷启动解锁** (v2.2)：首次使用引导设置用户名与密码；之后每次冷启动必须解锁，旋转屏幕等配置变更不重复解锁，进程重启必须重新解锁
- **设置页改凭据** (v2.2)：连接页「设置」入口，先校验当前密码，再改用户名和/或密码；保存后立即重新上锁，用新凭据走一次真实解锁
- 解锁密码用 PBKDF2-HMAC-SHA256（120000 次迭代、16 字节随机盐、256 bit）只存哈希，不落明文；用户名与盐、哈希一并保存在私有 SharedPreferences
- **服务器密码加密存储** (v2.0)：Android Keystore AES-256-GCM，密文带 `enc:v1:` 前缀；解密失败时不回填密文，密码框留空并提示重新输入 (v2.2)
- 权限最小化 (v2.2)：仅申请 `INTERNET` / `ACCESS_NETWORK_STATE`

### SMB连接管理
- 支持 SMBv2/SMBv3 协议
- 保存/加载/删除连接配置
- 自动列出可用共享
- **网络诊断可读化** (v2.2)：原始 JSON 渲染为逐行中文（目标地址 / 本机地址 / 本机网段 / 网段判断 / 主机状态 / 端口状态 / 建议），域名为目标时不再误报「IP 地址格式无效」
- 一次诊断只建立一次 TCP 连接（v2.2）

### 文件操作
- 浏览目录和文件
- 上传/下载文件
- **断点续传下载** (v2.0)
- **自定义下载目录** (v2.0)
- **可取消传输** (v2.1)：下载与上传均走 256 KB 分块流式传输，块边界检查取消令牌，取消及时生效；上传取消后清理远端残留
- **独立控制通道** (v2.1)：取消 / 进度查询走单独线程，不被连接闸门阻塞
- 创建/重命名/删除目录和文件
- 复制/剪切/粘贴文件

### 用户界面
- Android 原生 UI，ViewBinding + Fragment 架构
- 手势导航（左右滑动后退/前进）
- 文件列表显示（图标、名称、大小、时间）
- 深色模式（DayNight 主题）

---

## 常见问题

### 1. Gradle同步失败
- 检查网络连接
- 尝试 `File` → `Invalidate Caches / Restart`
- 删除 `.gradle` 文件夹重新同步

### 2. Python依赖下载失败
- 配置镜像源（在 `gradle.properties` 中添加代理）
- 或手动下载whl文件放到 `app/libs`

### 3. Chaquopy相关错误
- 确保使用的是Chaquopy 15.0.1或更高版本
- 检查NDK是否正确配置
- 查看详细日志：`View` → `Tool Windows` → `Gradle Console`

---

## 调试

### 查看Python日志
```bash
adb logcat | grep -i python
```

### 查看完整日志
```bash
adb logcat
```

### 在Android Studio中调试
1. 连接设备或启动模拟器
2. 点击工具栏的调试按钮（虫子图标）
3. 断点可以设置在Java代码中
4. Python代码使用print语句调试

---

## APK输出位置

- **Debug APK**: `app/build/outputs/apk/debug/app-debug.apk`
- **Release APK**: `app/build/outputs/apk/release/app-release.apk`

---

## 性能优化

1. **减小APK大小**
   - 在 `app/build.gradle` 中只保留需要的ABI：
     ```gradle
     ndk {
         abiFilters 'arm64-v8a'  // 只保留64位ARM
     }
     ```

2. **启用代码压缩**
   ```gradle
   buildTypes {
       release {
           minifyEnabled true
           shrinkResources true
       }
   }
   ```

---

## 参考资源

- [Chaquopy官方文档](https://chaquo.com/chaquopy/doc/latest/)
- [pysmb文档](https://pysmb.readthedocs.io/)
- [Android开发者文档](https://developer.android.com/docs)
- [Android Keystore](https://developer.android.com/training/articles/keystore)
