# Matrix 8.0.3 实验分支（暂停上线）

归档版本：DogServerCore 2.0.1-Matrix8Only-803-R3-TEST。仅支持 Matrix 8，保留 Java 家园的 12 项豁免。正式服已回滚 Matrix 7.27.2；请勿合入主分支或作为生产更新。此分支不包含服务器配置、运行产物或背包候选改动。

# DogServerCore

此包仅供 Matrix 8.0.3 本地测试，禁止直接替换当前正式服 Core。使用 JDK 25，准备锁定依赖及 build.gradle 的平台校验清单后，运行 validation/build.ps1 做离线构建与权限回归。服务器启动验证须另行安排。

大黑狗服务器核心插件。仓库采用多模块 Gradle 项目，但部署时只需要一个 JAR。

## 源码在哪

- `modules/plugin-runtime/src/main/java`：插件入口和运行逻辑。
- `modules/plugin-resources/src/main/resources`：`plugin.yml`、默认配置和中文语言文件 `lang/zh_CN.yml`。
- `modules/<模块名>/src/main/java`：各模块的 Java 源码。
- `gradle/dependencies/`：本地编译依赖的文件路径和 SHA-256 校验值。

## 本地打包

1. 准备 JDK 25。当前构建配置使用 `D:/Java/25`；若安装位置不同，需要调整相关 Gradle 配置。
2. 按照 `gradle/dependencies/` 的清单准备 Paper 和插件 API 依赖，放在对应的 `runtime/`、`deps/` 路径。另需在 `deps/maven/` 提供 Zip4j 2.11.4 的本地 Maven 依赖。仓库不包含这些本地依赖，也不需要复制世界、玩家数据或插件运行配置。
3. 在仓库根目录运行 `.\gradlew.bat assemble`，生成 `build-gradle/libs/DogServerCore-2.0.1-Matrix8Only-803-R3-TEST.jar`。

旧版本的对照脚本、测试服日志、历史迁移记录和成品 JAR 不放在当前仓库树里。

Residence 6.0.4.2 仅用于编译。缺少该 JAR 时，在线构建会从 Zrips 官网下载并按依赖锁校验 SHA-256；也可先单独运行 `gradlew prepareResidenceDependency`。已有文件校验失败时不会覆盖。其他依赖仍按清单准备。
