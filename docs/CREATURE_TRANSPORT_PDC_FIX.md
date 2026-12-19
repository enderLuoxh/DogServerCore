# 运输笼 PDC 校验修复（2026-12-19）

## 已核对的事实

- 正式服两只当天捕获的鸡放生时报 `生物自定义数据未完整恢复`，失败后笼子记录仍是 `ACTIVE`。
- 保存的独立 PDC 及实体快照都只有 `dogservercore:creature_cage_released`（byte 1），是 Core 的放生记号，不是玩家数据。
- 同版本 Paper 26.3 build 273 上，去除生产坐标、世界 UUID 和旧笼号的快照在纯 Paper 中可以正常恢复，原始 PDC 字节一致。因此**尚未确认生产现场具体哪个监听或运行状态造成不一致**，不能归因于 Paper 丢数据或单键排序。

## 修复范围

`CreatureTransportModule.onRelease` 不再比较整段序列化字节，而委托 `CreatureTransportPersistentData`：

1. 解析已保存 PDC；损坏 Base64/NBT 仍失败并走原回滚。
2. 唯独忽略 `creature_cage_released` 内部记号。成功放生后，原流程仍会重新写入该记号和新笼号的恢复标签。
3. 所有其他已保存键按 Paper 的有类型 NBT 值比较，包含嵌套容器和数组。缺键、值变更、类型变化仍失败回滚。
4. 生物生成监听新加的键不属于捕获时的检查点，允许保留；校验从不删除或改写实体 PDC。

原生物数据、捕获限制、领地检查、所有权、冷却、恢复事务及失败时保留笼子的处理不变。没有移除整段 PDC、跳过第三方数据校验或修改玩家记录。

## 验证

在唯一已有的 `D:\project\PaperGeyserSurvival` 启动真实 Paper 26.3 build 273。使用独立生成的测试配置，仅加载 Core、Vault 和临时回归插件，不复制原配置、世界或数据库。测试完成后移除测试鸡并自动停服。

运行：

```powershell
.\tools\Test-CreatureTransportPaper.ps1 -RunPaper
```

最终结果：`CAGE_PAPER_REGRESSION_PASS checks=101`。

覆盖真实 `onCapture` / `onRelease` 事件处理入口（合成 Player 及背包代理）：新抓放生、三次重复抓放、受影响鸡的脱敏完整快照、内部标记在生成时被清理、额外出生键保留、其他 Core 键保真、第三方键缺失/改值/改类型拒绝、嵌套数组、序列化顺序差异、无独立 PDC 的旧记录、损坏 Base64/SNBT 及失败后记录/笼子保留、不发布重复实体。

生成监听干预是回归测试模拟，**不是已复现的生产监听根因**。未使用真实 Java/基岩客户端点击，也未进入正式服测试两个原笼子。

## 候选构建

仓库的标准 Gradle 构建需要未入库的已锁定依赖。本次脚本针对生产/本地同一已审计 Core 包重新编译两个修复类，其余条目保持字节不变；这是窄范围候选包，不冒充 clean Gradle assemble。

- 输入 SHA-256：`E98AFD43C1BDEDAA555B10E6BBD276F0781187D4002B46DCF7C20878C94D02F5`
- 候选：`build-gradle/cage-fix/DogServerCore-2.0.1-cagefix.jar`
- 候选 SHA-256：`72B37BD8B2BFBD7E35593C0FFFC9FF35C1857AEC120B440C78A1BA43AE5A2748`
- 仅变更 `CreatureTransportModule.class`，新增 `CreatureTransportPersistentData.class`，没有删除条目。
- 日志及条目验证：`build-gradle/cage-fix/paper-stdout.log`、`verification.json`。

原本地插件目录中的 Core JAR 仍是输入哈希；没有覆盖、发布到 GitHub 或部署到正式服。正式服更新仍须另行确认。
