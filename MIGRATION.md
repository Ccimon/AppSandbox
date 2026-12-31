# 迁移与发布记录（MIGRATION）

> 2027-01-01 · 将 AppSandbox 从 ZCode 会话缓存目录迁出，独立成正式仓库并发布 v0.5.0。

## 一、迁移路径

| 项目 | 路径 |
|---|---|
| 旧位置（ZCode 会话缓存） | `D:\DevelopTool\Github\ZcodeCache\AppSandbox` |
| 新位置（独立项目） | `D:\DevelopTool\Github\AppSandbox` |
| GitHub 仓库 | `https://github.com/Ccimon/AppSandbox`（private） |
| Release 页 | `https://github.com/Ccimon/AppSandbox/releases` |

`ZcodeCache\AppSandbox` 已整体移走（旧路径不再存在），无需再改动 ZcodeCache。

## 二、迁移伴随的改动

| 文件 | 改动 |
|---|---|
| `provision_phone.sh` | 内部 APK 绝对路径指向新位置 `D:/DevelopTool/Github/AppSandbox/AppSandbox_v0.5.0.apk` |
| `README.md` | 构建章节补充 `fetch_tools.py` 首次下载工具链说明 |
| `.gitignore` | 新增：屏蔽 860MB 工具链、构建产物、截图、本地 APK |
| `fetch_tools.py` | 新增：新克隆仓库的一键工具链下载脚本 |

代码（`app/src`、`app/res`、`build.py`）未做任何逻辑改动，移动后 `python build.py` 直接可构建。

## 三、git 跟踪边界

| 进 git（源码/配置） | 不进 git（本地生成，可重建） |
|---|---|
| `app/AndroidManifest.xml`、`app/src/**`、`app/res/**` | `tools/dl/`（工具链压缩包，约 300MB）① |
| `build.py`、`fetch_tools.py`、`provision_phone.sh` | `tools/ext/`（解压后工具链，约 564MB） |
| `README.md`、`MIGRATION.md`、`.gitignore` | `app/out/`（构建中间产物 + 验证截图） |
| `tools/sandbox.keystore`（签名密钥，**保留**以维持升级签名一致） | `AppSandbox_v*.apk`（本地打包物；正式发布在 GitHub Releases） |

① `tools/dl/jdk17.zip` 191MB 超过 GitHub 单文件 100MB 限制，且清华镜像随时可重新下载。

**新克隆恢复构建**：

```bash
git clone https://github.com/Ccimon/AppSandbox.git
cd AppSandbox
python fetch_tools.py     # 下载 JDK17 + build-tools r34 + platform-35 到 tools/dl/
python build.py           # 产出 app/out/AppSandbox.apk
```

## 四、发布流程（每次发版）

1. 改 `app/AndroidManifest.xml` 的 `versionCode`/`versionName` 和 `build.py` 里的 `--version-code/--version-name`（两处必须同步，manifest 显式值优先）
2. `python build.py` → `app/out/AppSandbox.apk`
3. 复制导出 `AppSandbox_vX.Y.Z.apk` 到项目根目录，用手机实测/装包验证
4. 提交并推送代码、打 tag（`vX.Y.Z`）
5. 在 GitHub 建 Release（tag `vX.Y.Z`），上传 `AppSandbox_vX.Y.Z.apk` 作为资产：
   - 网页：仓库 → Releases → Draft a new release
   - 或 API：`POST /repos/Ccimon/AppSandbox/releases` 创建 + `POST uploads.github.com/.../assets?name=AppSandbox_vX.Y.Z.apk` 上传

## 五、迁移后校验

- [x] `python build.py` 在新路径构建成功（v0.5.0，59891 bytes）
- [x] 手机端版本确认 `versionName=0.5.0`（主空间 + 沙箱 user 10 双份）
- [x] GitHub 仓库创建并推送 `main`
- [x] Release `v0.5.0` 发布，APK 资产可下载
