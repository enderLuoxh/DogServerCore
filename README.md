# DogServerCore

大黑狗服务器的 Paper 综合核心插件，面向 Java 与 Geyser 基岩版互通生存服。将玩家功能、经济系统、跨端适配及服务器维护整合到一个可按模块配置的 JAR 中。

**当前版本：2.0.3 · Java 25 · Paper 26.3 build 273 · Gradle 9.2.1**

## 主要功能

| 分类 | 功能 |
| --- | --- |
| 玩家体验 | 个人菜单、每日任务、成就与头衔、统计、兑换码、皮肤同步、生物运输笼与付费连锁挖矿 |
| 经济系统 | 悬赏市场、玩家商店、系统回收、红包、虚拟股市及家园付费飞行 |
| 生存与互通 | 家园/世界传送、随机传送、领地管理、基岩原生表单、工会及商店适配 |
| 运行维护 | 区块维护、服务器备份、掉落物找回、实体清理、红石/TNT 限制、行为审计 |
| 插件集成 | Geyser/Floodgate、Residence、Vault、LuckPerms、PlaceholderAPI、Matrix 7、CraftEngine 等 |

## 技术架构

- **模块化构建**：14 个 Gradle 子项目，业务规则、平台适配、运行时与资源分层；最终输出单个插件 JAR。
- **统一调度**：CoreKernel 使用一个 Paper 主线程心跳，按任务归属管理生命周期，支持四个错峰时隙。
- **跨端 UI**：Java 库存菜单与基岩 Cumulus 原生表单共享业务逻辑。
- **存储与 I/O**：SQLite 区块索引采用 WAL，YAML 批量写入；可后台处理的磁盘操作与主线程游戏逻辑分离。
- **集成验证**：锁定编译依赖，支持离线回归检查和可复现打包。

## 使用

将构建产物放入 Paper 的 plugins 目录，首次启动生成配置。按实际服务器环境启用所需模块及对应依赖；不建议直接复制他人生产配置。

常用入口：/dogcore check、/dogcore reload、/dogachievements、/dogbounty、/daily、/stock、/worldtravel、/serverbackup。完整命令及权限见 [plugin.yml](modules/plugin-resources/src/main/resources/plugin.yml)，功能开关见 [config.yml](modules/plugin-resources/src/main/resources/config.yml)。

涉及地图删除的区块维护默认关闭，启用前请阅读 [区块维护指南](docs/chunk-maintenance.md)。

## 开发与构建

1. 安装 JDK 25。仓库当前构建脚本使用 Windows 路径 D:/Java/25；不同环境需要调整 Java 路径及 Gradle 本地配置。
2. 根据 [依赖锁定清单](gradle/dependencies/) 和 build.gradle 中的 Paper API 清单，准备匹配版本的 runtime/libraries/、deps/plugins/ 及 deps/maven/（Zip4j 2.11.4）。外部服务端库、插件和本地 Maven 缓存未随仓库分发；请从合法来源获取。Residence 缺失时可先运行 .\gradlew.bat prepareResidenceDependency。
3. 依赖和 Gradle Wrapper 已就绪后，从仓库根目录运行：

```powershell
.\gradlew.bat --offline check assemble
```

输出：build-gradle/libs/DogServerCore-2.0.3.jar。

完成上述构建后，可选的成就重载集成回归使用当前 Core JAR 和自行准备的 LiteSignIn JAR：

    pwsh -File tools/development/Test-AchievementReload.ps1 -LiteSignInJar "path/to/LiteSignIn.jar"
（使用隔离临时测试数据，不启动服务器。）

| 目录 | 内容 |
| --- | --- |
| [modules/](modules/) | 模块源码、资源及回归测试 |
| [gradle/](gradle/) | Wrapper、编译依赖锁定清单 |
| [docs/](docs/) | 运维文档 |
| [tools/](tools/) | Linux 离线区块工具及测试 |

第三方许可与署名见 [THIRD-PARTY](modules/plugin-runtime/THIRD-PARTY/)。
