# 军棋（陆战棋） · 离线纯净原生 Android

> 一款零权限、全离线的原生 Android 军棋。纯 Java + 自定义 View，无 Gradle、无第三方依赖、无网络请求。

**下载 APK**：[GitHub Releases · v1.3](https://github.com/jinkdx/junqi-android/releases/tag/v1.3) · [在线下载页](https://a434d3eb11dfbde11.app.workbuddy.host/?sharecode=JTXIN7GGUG)

| 项 | 值 |
| --- | --- |
| 包名 | `com.pure.junqi` |
| 当前版本 | 1.3（versionCode 4） |
| 最低系统 | Android 5.0（minSdk 21）· targetSdk 34 |
| APK | `junqi-pure.apk` · 86,997 字节 · MD5 `f2ea3e8b511fdf92e2793617ce280a35` |
| 权限 | **零权限** |
| 签名 | v1 + v2 + v3，同签名可直接覆盖安装 |

## 特性

- **严格官方标准布阵**：双方各 25 子布于己方半场、军旗守大本营、地雷限最后两行、炸弹不第一排、行营留空
- 规则细节：大本营禁移动、行营内只走一步、行营内棋子受保护、铁路 / 公路连通校验
- **翻棋（暗棋）+ 明棋**两种模式；人机 5 档 + 双人同屏
- 级别吃子、炸弹同归于尽、地雷、工兵挖雷、扛军旗判胜
- **v1.3 胜负分色提示**：红圈叉＝能打赢，橙圈＋「必败 / 同归」＝打不过并弹二次确认；不泄露任何暗子信息
- **AI 护旗**：暗军旗时按「军旗必在本方大本营」这一公开规则提前布防（不偷看暗子真值），并抑制大子倾巢而出、避免来回踱步
- 悔棋 / 认输 / 提示 / 棋谱导入导出（JQ1）/ 详细军棋教程
- 翻子滑动动画、木质拟声音效

## 源码结构

```text
AndroidManifest.xml        清单（minSdk 21 / targetSdk 34 / 零权限）
src/com/pure/junqi/        全部 Java 源码（纯代码 UI）
res/mipmap-*/              ic_launcher 图标（含自适应前景）
res/values/                strings.xml / styles.xml
assets/kai.ttf             楷体字形子集（棋子文字）
build.sh                   手工构建脚本
.gitignore                 排除 build/ 产物与密钥
```

| 类 | 职责 |
| --- | --- |
| `Board.java` | 官方布阵、行棋与吃子规则、扛旗判胜、只读攻防结果预测 |
| `Engine.java` | 5 档 AI、护旗与老家压力评估、反踱步、暗子不偷看 |
| `BoardView.java` | 12×5 木质棋盘、铁路 / 行营 / 大本营绘制、翻子动画、提示与分色标记 |
| `MainActivity.java` | 对局流程、二次确认、棋谱导入导出、教程、选项抽屉 |
| `Snd.java` | 程序化木质音效 |
| `Crash.java` / `CrashActivity.java` | 崩溃步骤日志与离线诊断页 |

## 从源码构建

本工程**不使用 Gradle**，直接调用 Android SDK 命令行工具手工构建。

### 环境要求

- JDK 11+（`javac --release 11`）
- Android SDK：`build-tools 34.0.0` + `platforms/android-34`
- `zip` / `jar`（JDK 自带）、`keytool`
- 一个签名 keystore

### 步骤

```bash
# 1) 生成调试签名库（一次性）
keytool -genkeypair -v -keystore /tmp/xiangqi.keystore -alias chess \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass '<你的口令>' -keypass '<你的口令>'

# 2) 修改 build.sh 顶部的 SDK 路径、工程路径和 apksigner 口令，使其匹配本机
# 3) 构建
bash build.sh
```

产物为 `junqi-pure.apk`（已 zipalign 对齐、v1+v2+v3 签名）。

> **关于 `build.sh`**：脚本内保留了原开发机的绝对路径（`/root/proj/...`、`/opt/android-sdk`）和一个**本地调试用的示例口令**；`keystore` 文件本身**未随仓库分发**。公开仓库里该口令只是示例值，clone 后请改成自己的路径与口令，**切勿把真实发布密钥的口令写进版本库**。

### 构建链

```text
aapt2 compile --dir res                  -> res.zip
aapt2 link -A assets -I android.jar      -> base.apk
javac --release 11 -cp android.jar       -> *.class
jar cf classes.jar
d8 --min-api 21 --lib android.jar        -> classes.dex
zip -j base.apk classes.dex
zipalign -f 4                            -> aligned.apk
apksigner sign --v1/v2/v3                -> 最终 APK
```

## 版本历史

| 版本 | 要点 |
| --- | --- |
| v1.0 | 首版 |
| v1.1 | 重写为**官方标准布阵**；大本营禁移动、行营内一步、路径连通校验；AI 护旗与反踱步 |
| v1.2 | 修复提示残影被画成实体棋子（看起来「两个营长叠成一个」）；点击即清提示、落点实时校验、非法落点明确提示 |
| v1.3（当前） | 可攻击目标按胜负分色 + 必败二次确认；战斗文案消歧；AI 暗军旗按公开规则提前布防（告急时回防率 0% → 100%） |

> **注意**：v1.1 起重写布阵算法，**v1.0 导出的 JQ1 棋谱与新版不兼容**；新版内部导入导出正常。

见 [Release v1.3](https://github.com/jinkdx/junqi-android/releases/tag/v1.3)。

## 隐私与承诺

- **零权限**：`AndroidManifest.xml` 不申请任何权限
- 无广告、无登录、无统计 SDK、无网络请求、不收集任何信息
- 字体与音效全部随包内置，**完全离线运行**
- 界面为纯代码绘制的自定义 View，无 XML 布局、无第三方依赖

## 许可

本项目采用 [MIT License](LICENSE) 开源，可自由使用、修改与再分发（包括商用），只需保留版权与许可声明。
棋类规则与通用棋谱格式属公有领域常识。
