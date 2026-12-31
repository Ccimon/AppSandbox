# AppSandbox — Work Profile 应用沙箱（强制断网 + 临时放行）

基于 Android **工作资料（Work Profile）** 的应用沙箱：把任意 APK 关进一个独立于主空间的系统级沙箱运行，
并可用「黑洞 VPN + always-on lockdown」在 **OS 层强制切断沙箱内所有网络**（内核 iptables 强制，应用无法绕过）。
不需要 root。

- 主空间与沙箱完全隔离：独立 UID / 独立数据目录 / 独立应用列表
- 断网按用户精确隔离：沙箱内全断，主空间不受任何影响（已做 A/B 实测）
- **按应用临时放行（v0.3.0）**：点「放行」给单个应用开 10 分钟联网窗口（倒计时显示），适合
  「App 首次启动需要联网激活、之后只想断网防广告」的场景；到期由 VPN 服务内看门狗自动收回，也可手动点「收回」
- **主空间原地管控（v0.4.0）**：手机上已装的主空间 App 无需重装即可纳入断网管控
  （主空间 VPN + `addAllowedApplication` 精确引流进黑洞，数据与登录不动，其他应用不受影响）
- 一键冻结 / 解冻 / 卸载沙箱内应用；直接选 APK 静默安装进沙箱
- always-on VPN 由系统托管：重启后断网状态自动恢复

## 目录结构

```
AppSandbox/
├── build.py                  # 全离线构建脚本（aapt2→javac→d8→zipalign→apksigner）
├── app/
│   ├── AndroidManifest.xml
│   ├── src/com/zcode/sandbox/
│   │   ├── MainActivity.java       # 主空间：安装引导；沙箱内：自动跳管理页
│   │   ├── ManageActivity.java     # 沙箱管理（断网开关/装APK/冻结/卸载）
│   │   ├── NetBlockerService.java  # 黑洞 VPN（tun 收包即丢弃）
│   │   ├── AdminReceiver.java      # Profile Owner 组件
│   │   ├── InstallStatusReceiver.java
│   │   └── Util.java
│   ├── res/
│   └── out/AppSandbox.apk          # 构建产物（已签名 v1+v2）
└── tools/
    ├── dl/                   # 下载的工具链压缩包（JDK17 / build-tools r34 / platform-35）
    ├── ext/                  # 解压后的工具链（构建时自动生成）
    └── sandbox.keystore      # APK 签名密钥（storepass/keypass: appsandbox）
```

## 构建

工具链全部来自国内可直连的源（清华 TUNA + dl.google.com 直连），无需 Gradle / Android Studio。
新克隆仓库不含工具链（已 gitignore），首次构建先执行 `python fetch_tools.py` 重新下载：

```bash
python fetch_tools.py   # 仅首次：下载 JDK17 + build-tools r34 + platform-35 到 tools/dl/
python build.py         # 产出 app/out/AppSandbox.apk（首次会自动解压工具链）
```

## 安装到 MuMu 模拟器（已验证 ✓）

```bash
adb connect 127.0.0.1:16384     # MuMu 12 (Android 15) 默认端口，版本不同端口可能不同

# 1) 创建沙箱资料（记住返回的 user id，一般是 10）
adb shell pm create-user --profileOf 0 --managed "AppSandbox"

# 2) 安装 APK，并补装进沙箱资料（部分 ROM adb install 不会自动进新资料）
adb install -r app/out/AppSandbox.apk
adb shell pm install-existing --user 10 com.zcode.sandbox

# 3) 授予沙箱内本应用 Profile Owner
adb shell am start-user 10
adb shell dpm set-profile-owner --user 10 com.zcode.sandbox/.AdminReceiver
```

## 安装到真机（未 root，Android 10+）

两条路任选：

**A. 电脑 adb（推荐先试这条）**
1. 手机开启「开发者选项 → USB 调试」，数据线连电脑，`adb devices` 确认
2. 逐条执行上面 MuMu 小节的 1/2/3 步（去掉 connect，id 换成第 1 步实际返回值）
3. 手机上会弹出工作资料建立相关的系统提示，属于正常现象

**B. 手机独自完成（无线调试，Android 11+，免电脑）**
1. 开发者选项 → 无线调试 → 配对（Shelter/Island 的做法，需要应用内置 ADB 客户端 —— **当前版本未实现，需借电脑**；后续版本可加）
2. 当前版本请用电脑执行同上三条命令即可，之后不再需要电脑

## 使用

1. 打开「应用沙箱」（主空间那份）可看引导与沙箱状态
2. 沙箱内管理页：应用列表里会出现带工作角标的「应用沙箱」，打开它：
   - **断网开关**：首次开启需允许两条系统授权（通知 + VPN），之后全自动
   - **放行**（v0.3.0）：给该应用开 10 分钟联网窗口，按钮变青绿倒计时；再点一次或到期自动收回
     —— 用法：App 首次启动联网激活/下载资源 → 放行 10 分钟 → 之后一直断网防广告
   - **安装 APK 到沙箱…**：文件选择器里选中 APK，静默装进沙箱
   - **冻结 / 解冻 / 卸载**：按应用操作；「一键冻结全部」可秒停整个沙箱
   - 「查看已冻结」列出被冻结的应用以便解冻
3. **主空间应用管控**（v0.4.0，主空间那份 App 的首页入口）：
   - 勾选已装应用 → 打开「原地断网总开关」→ 被勾选的应用原地断网（数据不动、登录不动）
   - **放行**（v0.5.0）：被勾选的应用行出现「放行」按钮，点一下开 10 分钟联网窗口（青绿倒计时），
     到期自动收回；用法：已装游戏首次启动要联网 → 放行 10 分钟 → 之后一直断网防广告
   - 开机自启自动恢复管控；进程被系统清理后，重新打开管控页会自动重连
   - 勾选/取消勾选即时生效，其他应用不受影响
4. 装进沙箱的应用只出现在系统的「工作资料」应用列表（桌面工作分页 / 设置的工作标签里）

## 已验证（MuMu，Android 15 / API 35）

| 项目 | 结果 |
|---|---|
| `pm create-user --profileOf 0 --managed`（无 root 建资料） | ✓ 建成功（id 不一定是 10，以命令返回为准） |
| `dpm set-profile-owner --user <id>` | ✓ PO 授权成功 |
| 管理 UI（PO 检测 / 应用列表 / 工作角标） | ✓ |
| 断网 A/B：沙箱内浏览器加载百度 | ✓ 永久空白页（流量进黑洞） |
| 断网 A/B：主空间浏览器加载百度 | ✓ 秒开（隔离精确到用户） |
| 临时放行：放行浏览器后加载百度 | ✓ 秒开完整页面 |
| 临时放行：手动收回后再加载 | ✓ `ERR_NAME_NOT_RESOLVED`（断网恢复） |
| 主空间管控：勾选浏览器+总开关后加载百度 | ✓ `ERR_NAME_NOT_RESOLVED` |
| 主空间放行：点放行后加载百度 | ✓ 秒开完整页面 |
| 主空间放行：收回后加载百度 | ✓ 恢复黑洞（空白/超时） |
| 主空间放行+重启 | ✓ 放行记录与管理开关重启后自动恢复 |
| 系统接管（dumpsys 显示 system 以 reason=VPN 拉起服务） | ✓ 重启后自动恢复 |
| 冻结 / 解冻 / 一键冻结全部 | ✓ `hidden=true`，UI 即时生效 |

## 限制与注意事项

- 沙箱管理器自身（VPN 应用）不受断网影响——它是断网的执行者
- 个别应用会检测工作资料环境（`isManagedProfile`）而拒绝运行，游戏里偶见
- 部分国产 ROM 对工作资料有限制（引导步骤可能略有差异；MIUI 一般可用）
- **主空间管控没有 lockdown 保护**（需要 device owner，与手机账号冲突，做不到）：
  采用前台服务 + 开机自启 + 进页自愈保活，若进程被极端手段强杀会有短暂失效窗口
- 主空间管控只能断网，**不能冻结/隐藏**主空间应用（同样需要 device owner）；要完整管控请装进沙箱
- 「安装 APK 到沙箱」的 SAF 文件选择器流程未在模拟器上全流程点完，逻辑为标准 PackageInstaller 静默安装，真机如有问题优先排查这条
- minSdk 29（Android 10），冻结功能需 Android 11+

## 拆除沙箱

```bash
# 方法一（推荐）：系统设置 → 账户/工作资料 → 删除工作资料；或设置→特殊应用权限→设备管理应用里先停用
# 方法二（adb）：
adb shell pm remove-user 10      # 整个沙箱资料连同其中所有应用和数据一并删除
```

## 后续路线（v2）

- 沙箱内按应用网络白名单（VpnService.Builder addAllowedApplication）
- 「拆除沙箱」一键按钮（wipeData）
- 应用内无线调试引导（免电脑装机）
