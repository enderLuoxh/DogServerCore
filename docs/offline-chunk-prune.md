# DogCore 离线区块复核/清理工具（Linux）

这个工具不筛选“玩家没改过”的区块。它只接受另一个已验证的流程提供的候选，并校验停止后的实际存档仍与获批数据一致。不能直接拿游戏内预览 CSV 当成可删清单，也不要利用当前地图现算区块哈希来为未确认的候选补证据。

## 只读和写入

- 只对当前 Paper 26.3 新目录布局工作：服务器根目录下的 home_world/dimensions/minecraft/，且仅接受 survival_world、survival_world_nether、survival_world_the_end。家园服和战域不会被选中。
- 启动脚本必须先干净停服，必须有经核实的地图备份（包括同档索引），且执行期间不要让面板自动重启。工具再独占既有 Paper 会使用的 session.lock。只用于可靠支持 Java POSIX 锁和原子替换的 Linux 本地文件系统；不能用于网络挂载。
- 默认只报告（也要求停服，因为它读取二进制地图文件）。游戏内的索引预览是另外的步骤，可在线运行。
- 用 Minecraft 存档文件的所有者账号运行。写入必须显式提供 --apply 和未存在的 --backup-dir。每次最多接受 4096 个候选；只碰有候选的区域，超过单区域上限 32 MiB、外部或未知编码、分配异常、实体或导航 POI 未解等情况跳过。
- 仅替换 terrain region；entities、poi 与外部区块文件不写。若相同坐标有实体、POI 或外部文件则保留。压缩后的其他区块数据及时间戳保持不变。已删区块下次到访会按服务器当时的生成器重新生成。

```sh
python3 tools/prune_chunks_offline.py /path/to/server verified-plan.json
python3 tools/prune_chunks_offline.py /path/to/server verified-plan.json --apply --backup-dir /path/to/new-unique-backup
```

上面是工程验证命令，不要在首版配置为生产自动任务。备份本身会额外占用磁盘；报告中的回收空间不扣除保留的备份。对备份保留期单独管理。

## 清单格式 v1

```json
{"version":1,"level_dat_sha256":"<64位小写十六进制>","chunks":[{"world":"survival_world","x":-1,"z":2,"sha256":"<64位小写十六进制>"}]}
```

坐标是区块坐标。sha256 指已验证区块的原始 Anvil 记录（4 字节大端记录长度 + 编码字节 + 负载，不含扇区填充）。level_dat_sha256 是完整的停止后 home_world/level.dat 文件的 SHA-256；写入必须提供。只读可省略此字段，但不能因此省略单区块哈希。两种哈希只做快照校验，不能替代改动保护、停留时间和未知状态保护。

## 失败处理

每个区域是独立事务，不承诺整个批次全成功或全无。替换前先把该区域的完整原始文件及含旧/新校验和的 prepared.json 写好、刷新并验证，替换到同一目录内的目标后写 applied。停电时可能出现 prepared 有而 applied 无；先停服并核对当前目标文件是旧哈希还是新哈希，不要自动重跑或盲目回退。需恢复时，使用完整地图备份或确认校验和后按 prepared.json 对应的维度文件还原原始区域，并同步恢复对应档的索引。若地图已恢复营业并有新改动，不要用旧区域覆盖，先保存现况并人工处理。

合成测试：在 Linux、Python 3.9+ 和 Java 11+ 上运行 `python3 tools/test_prune_chunks_offline.py`。不需要任何真实世界存档。

