# CPU 交接进度

## 2026-12-14 通过 500 MHz 联合检查

同一份 RTL 在课程默认 `opt` 流程下的估算主频为 **540.37 MHz**，六项性能测试的几何平均 IPC 为 **1.11802941**，含 SRAM 总面积为 **28,520.43 µm²**。三项均达标。

四发射和 4 KiB D-cache 配置不变。17 个约定正确性用例、6 个性能用例、四组模块测试及 AXI 背压回归均通过。

[综合与仿真结果](CPU-chisel/PERFORMANCE.md) · [复现命令](docs/LOCAL_TESTING.md) · RTL [0a8b2d9](https://github.com/suisdavid/CPU/commit/0a8b2d970e77dc16cf9d7ac9451468b816ee3102)

## 历史记录 · 2026-12-14 复核 300 MHz 阶段目标

课程默认 `opt` 的综合后估算主频为 **403.31 MHz**，六项几何平均 IPC 为 **1.11795583**，含 100 个 SRAM 宏的总面积为 **29,014.08 µm²**。三项指标同时满足 300 MHz 阶段要求，主频仍低于最终的 500 MHz 门槛。

将队头逐字节转发与访存队列选择并行后，17 个约定的正确性用例和全部 6 个性能用例均通过。在同一份网表上复核 300 MHz，最差建立裕量为 +854.166 ps，24,078 个终点均通过。旧版 44.32 MHz 和省略 `&dch -f` 得到的 381.52 MHz 仅供诊断。详见[完整测量结果](CPU-chisel/PERFORMANCE.md)。

## 历史记录 · 2026-12-14 旧版未启用 ABC 缓冲的诊断

分支 `codex/timing-20261213` 基于 `e5bdaa5`。六项性能用例的几何平均 IPC 为 **1.12323**，扁平化诊断映射 `flat-nf` 的总面积为 **30,620.27 µm²**，OpenSTA 估计最高频率为 **44.32 MHz**。**尚未同时达标。** 本次诊断在扁平化和触发器映射后直接运行 ABC 的 `strash` 和 `&nf -D 2000`。面积与时序仅适用于这份诊断网表，课程默认 `opt` 尚未完成 ABC 的 `&dch -f`，因此还没有正式面积和主频。

既定 17 个正确性用例和 6 个性能用例均通过输出比对。正确性集合按既有约定排除 `correctness_pi` 和 `correctness_qsort`，性能集合包含 `perf_qsort`。 [修改说明](CPU-chisel/REPAIR_NOTES.md)、[测量结果](CPU-chisel/PERFORMANCE.md)、[本地复现](docs/LOCAL_TESTING.md)。

## 2026-12-13 面积优化

分支 `codex/area-20261213` 基于 `cdac9c2`。扁平化诊断映射（省略 ABC 的 `&dch -f`）的总面积为 **22,449.81 µm²**，比 36,000 µm² 上限低 **13,550.19 µm²（37.64%）**。默认 `opt` 尚未完成，达标结论待复核。六项性能回归的几何平均 IPC 从父版本记录的 1.13614 降到 0.96904（下降 14.71%）。未运行 OpenSTA，2 ns 仅为映射目标。

- 保留四发射、四提交和 16 项 ROB，采用两个 ALU、每队列 4 项保留站、6 位标签、4 KiB I-cache、1 KiB D-cache 和迭代除法器。
- 通过既定 17 项正确性测试、六项性能输出检查和三个模块测试入口。额外的混合 AXI 压力测试通过 257 个程序、66,022 项检查。
- [复现步骤](docs/LOCAL_TESTING.md)、[修改说明](CPU-chisel/REPAIR_NOTES.md)和[测量记录](CPU-chisel/measurements/ipc.json)中的 `area_2026_12_13` 对应本版。

## 2026-12-12 预取版

2026-12-12，分支 `codex/ipc-prefetch-20261212`，基线 `39a0eac`。相同六项官方性能测试的几何平均 IPC 从 **0.87541 提高到 1.13614（+29.78%）**，六项用例的周期数都下降。D-cache 仍为 4 KiB，四个 I-cache bank 合计 16 KiB。整机面积上限为 36,000 µm²，尚无完整综合与时序结果。

- 已达到六项几何平均 IPC ≥ 1 的目标。`qsort`、`towers` 的单项 IPC 仍低于 1。
- 在既有取指、译码、ROB 和 LSU 中缩短交接。四项预取缓冲与正式读请求共享原八项 AXI 读队列。没有增大 Cache、ROB 或 RS，也没有加入 RAS。
- 既定正确性用例 17/17 通过，按原范围排除 `correctness_pi` 和 `correctness_qsort`。六项性能测试均检查输出，包含 `perf_qsort`。普通回归、随机 AXI 背压、长延迟 B 且写入推迟至 B 握手三组各通过 21 个程序、6,786 项检查。单读请求从机通过 1,766 项定向检查。`CommitterTests`、`LsuTests` 通过。
- [测量记录](CPU-chisel/measurements/ipc.json) 的当日键为 `stream_prefetch_2026_12_12`。[修改说明](CPU-chisel/REPAIR_NOTES.md) 记录了实验选项、实际总线覆盖和面积边界。

## 历史检查点

2026-12-11 第二轮：基于 `070bc73`，在 `codex/ipc-20261211-next` 保存 D-cache 仲裁调整。六项官方性能几何平均 IPC **0.83070833 → 0.87541023（+5.38%）**。只在现有 `CPU.scala` 修改仲裁条件，未新增寄存状态，D-cache 仍为 4 KiB。IPC 尚未达到 1；整机面积是否 ≤36,000 µm² 及实际时序仍未验证。

## 2026-12-11 第二轮：优先启动等待中的 load

- 只修改现有 D-cache 仲裁的一处判断：有空余 store buffer 容量时先启动 load，满时优先排空 store；replay 优先级、转发、回写和恢复逻辑保留。
- 几何平均 IPC 0.87541023；`rsort` 为 205,801 周期，`vvadd` 为 5,823 周期；`median` 有约 0.72% 周期回退。
- 17 项既有正确性、六项性能输出、普通/随机背压/延迟写可见性回归及单读请求从机通过；`tak` 为 964,820 周期。
- 写回到 load 转发、取指调整、6/6 与 7/5 预测器配置未保留；完全 load 优先只比当前策略多约 0.26%，保留满 store buffer 时的排空优先权。
- 源码与重新生成 RTL 摘要匹配；数据在 `CPU-chisel/measurements/ipc.json` 的 `load_arbitration_2026_12_11`。没有新的整机面积或时序结果。

以下为前一检查点记录。

2026-12-11：在 `codex/ipc-20261211` 保存 CDB 同拍退休旁路和 4 项 AXI 写回队列，基于 `2a5e1d1`。本次重测基线与候选，六项官方性能几何平均 IPC **0.76494971 → 0.83070833（+8.60%）**。D-cache 仍为 4 KiB，I-cache 总计 16 KiB，未引入 RAS 或新模块。IPC 尚未达到 1；整机面积 ≤36,000 µm² 和时序仍未验证。

## 2026-12-11：减少退休与写回等待

- CDB 完成的 ROB 就绪前缀可在同拍退休；保持原 ROB、RS、提交宽度和恢复规则。
- 4 项队列保存脏 victim，AW/W 可在前一笔 B 未返回时发送下一笔；所有活跃项参与同地址读互锁，MMIO 只入队一次并在自己的 B 返回后结束。
- 新增可选 `CPU_STATS` 仿真统计；测试覆盖独立 AW/W 背压、写队列填满/回绕及延迟内存可见性。
- 17/17 既有正确性、6/6 性能、各组 21/21 程序及 Committer 单元测试通过；检查点详情在 `CPU-chisel/measurements/ipc.json` 的 `local_optimization_2026_12_11`。
- 12-bit gshare 实验全部六项回退，恢复原 hybrid predictor。
- 下一步优先检查 load 等待/replay 和 qsort 误预测；扩大 Cache/ROB 前仍需完成整机面积与时序核算。

以下为历史检查点，其“当前”均指对应日期。

2026-12-10：在 `codex/ipc-verified-20261210` 保存正确性验证后的局部优化；父提交为 `32831f3`，不合并 main。D-cache 保留 4 KiB，I-cache 总计 16 KiB。当前几何平均 IPC 为 **0.76494971**，相对 main 已记录基线 0.58691037 提升 **30.34%**。IPC 尚未达到 1，**尚未确认整机面积不超过 36,000 µm²**。

## 2026-12-10：在新分支保存已验证版本

- 保留 load 返回/发射重叠、AXI R/replay 提前返回、Cache miss/dirty writeback 交接、JALR 最后目标预测；没有 RAS。
- 精简非 LSU 的访存检查、RS 数据选择和预测器计数器。未增加跟踪文件，保持原主架构及资源容量。
- 17/17 既有正确性、六项性能输出、普通与背压各 21/21 程序、模块与 LSU 定向测试通过。单 outstanding 1,637 项通过。
- 当前参数与结果保存在 `CPU-chisel/measurements/ipc.json` 的 `local_optimization_2026_12_10`；详细边界见 `CPU-chisel/REPAIR_NOTES.md`。
- 下一步是完成整机面积核算，再决定 Cache 容量；当前 4 KiB D-cache 也未被标记为面积达标。

## 历史交接记录

更新日期：2026-12-01。当前分支：`main`。以 `5f0246d` 为父提交撤回 RAS，纳入已验证的 `32a01c6` 提前恢复版本。

## 2026-12-01：按用户要求舍弃 RAS 并整合至 main

- 使用正常的新提交撤回主线 RAS 实验，保留 BTB/方向预测及提前条件分支恢复；不改写历史，不新增文件。RAS 专用仿真日志及合并候选中的适配也撤回。
- 最终源码、测试、仿真器和 RTL 忽略行末空白后与已验证的 `32a01c6` 逐文件一致。最终 GEOMEAN 为 **0.58691037**，不是已舍弃的保留 RAS 候选的 0.5829。
- 保留 17/17 既有正确性用例、模块和普通/背压回归的对应验证记录，详细逐文件实现、撤回范围与复现指令已补入 `CPU-chisel/REPAIR_NOTES.md`。
- `docs/LOCAL_TESTING.md` 的 clone/switch/pull 命令已改为 `main`；面积与时序仍未测量。

## 2026-11-30：提前误预测恢复；撤回 ALU 分配实验

- 本轮对应聊天中的第 1 项（同组 ALU 分配）和第 5 项（缩短误预测恢复），不是下方历史清单的同号事项。只修改现有文件，保留现有模块划分与资源配置。
- ALU 分配修正确实使同组指令分散到不同 ALU，但单独 GEOMEAN 仅由 0.56101716 升到 0.56480961（+0.68%）；在提前恢复基础上也只多 +0.63%。按“小收益舍弃”的要求撤回，`Issuer.scala` 与基线一致。
- 保留分支恢复：BRU 结果进入寄存 CDB 后立即重定向，ROB/RS 仅撤销年轻后缀，保留较老未完成指令；从存活 ROB 重建 rename，并排除同拍退休的前缀。分支仍按序退休和训练预测器，不重复重定向。
- 保留已提交 store；保留较老 load，年轻已接受 load 排空后丢弃。乘除法响应只有 ALU 标识，因此被撤销请求必须排空后才允许该 ALU 复用，防止旧响应完成新指令。
- 官方六项、`LATENCY=10`：median 0.4952、multiply 1.4396、qsort 0.5136、rsort 0.4233、towers 0.6587、vvadd 0.4004，GEOMEAN **0.58691037**，相对同一基线 **+4.62%**。两项合并实验为 0.59062167，但最终不保留 ALU 修改。
- `ModuleTests`、`CommitterTests` 通过；普通、默认 4 项和 8 项 AXI 背压各通过 21/21 程序、6,635 项检查；单 outstanding 从机通过 1,615 项。新增检查覆盖较老 DIV/store 保留、WAW rename 恢复、嵌套分支、ROB 全部 16 个起始位置及错误路径 MDU 旧响应。
- CPU-Simulator 19 个既有正确性测试中排除 `pi`、`qsort` 的 17 项全部通过（`LATENCY=10`、上限 100,000,000 周期）；它们与上述六项性能集分别报告。
- 最终生成 RTL SHA-256：`736f58211e643c991b8b30dceb821a86741da00fd750768079ce6a55bddf84fa`。本轮未运行面积综合或时序分析，IPC 收益不等于已确认的实际频率收益。

## 2026-11-29：面积环境核验与相邻字预取实验

- 已在Docker中核验Yosys 0.63、sv2v 0.0.13、Verilator 5.020和OpenSTA 3.1.0；容器可用内存约7.2GiB，不能保证20分钟内完成全设计综合，因此未启动全量Yosys/ABC。仅执行`GenerateArea`与`measure_area.py --prepare-only`，约139秒。
- 从实际RTL核算way和byte lane后，当前256 sets/4-way/4B行FakeRAM估算为11,265.52 µm²；512 sets为22,531.04 µm²；真正16B行64 sets为7,976.16 µm²，128 sets为15,844.83 µm²。36,000 µm²内对应逻辑预算分别约24,734.48、13,468.96、28,023.84和20,155.17 µm²。
- 512 sets对逻辑面积要求最严格；16B/64 sets预算最宽松但有填充、回写和组冲突复杂度。没有完整标准单元面积时不能宣称任一配置满足面积门槛。
- 尝试不增加Cache容量的相邻字预取：`vvadd` 0.3964→0.4119、`rsort` 0.4231→0.4272、`multiply` 1.3038→1.3127，但`median/qsort`出现D-cache miss/cancel生命周期异常，未通过整组验证。
- 预取与临时调试代码已全部移除，不保留`adjacentPrefetch`或`load_prefetch`。恢复RTL哈希与已验证256配置一致：`3928e296dff7bee6e43acb4d580dcb7e74eb36ef3a1000d9d7770212994bd9fc`。
- 恢复后普通回归21/21程序、6,600项检查通过，官方六项GEOMEAN仍为0.5610。后续若重做，需先分离预取与真实load的cancel/replay状态，并重新综合面积和时序。

## 2026-11-29：参数扫描与 Cache 组数优化

- 未改变 Tomasulo/五级流水、模块接口或发射宽度。load=8修复owner显式扩位后功能正确，但GEOMEAN 0.4732，无收益，恢复4。
- BTB128为0.4733、KBIT6为0.4728、PBIT10为0.4740，均无足够收益且部分配置面积/定向周期变差，恢复BTB64/PBIT8/KBIT4。
- Cache 128→256 sets使官方GEOMEAN从0.4733升至0.5610（约+18.6%）；512 sets为0.5815，但相对256仅再快约3.7%且SRAM再翻倍。
- 最终选`setSIZE=256/setBIT=8`、4-way。单个Cache数据容量约2KiB→4KiB，五个Cache合计约10KiB→20KiB；面积与时序尚未综合验证。
- 最终官方IPC：median 0.4561、multiply 1.3038、qsort 0.4827、rsort 0.4231、towers 0.6477、vvadd 0.3964，GEOMEAN 0.5610。
- 普通、默认4项和8项AXI压力回归均通过21/21程序、6,600项检查，单outstanding从机1,580项；`ModuleTests`、`CommitterTests`和Docker构建通过。
- 最终RTL SHA-256：`3928e296dff7bee6e43acb4d580dcb7e74eb36ef3a1000d9d7770212994bd9fc`。

## 2026-11-29：修复 store/load 调度与 replay 合并

- committed FIFO 展开为共享 `store_view_*`，同时供 LSU forwarding 和 replay 使用。年轻 load replay 以旧内存字为底，按 oldest-to-youngest 合并同一 4B word 的 committed mask 字节。
- store 启动不再要求全部 `load_valid` 清空；`out_done` 时无重叠可立即 pop。有重叠则设置 `store_retire_pending`，head 不重复写且继续提供 replay 字节，直到最后一个重叠 load 完成。
- hazard 以整个 replay word 为粒度；FIFO 顺序、满时同拍 pop+push、flush 保留和 MMIO 排空不变。
- 新增两个较老 store 与四个连续年轻冷 load 的测试，覆盖两个字节合并、两个独立 word 和最终复读。普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,600 项检查，单 outstanding 从机通过 1,580 项定向检查。
- `ModuleTests`、`CommitterTests`、macOS与 Docker/Verilator 5.020 构建通过；跨版本 `PREDICTOR_STATS` 信号名兼容修复也已验证。
- 官方六项 GEOMEAN 从 0.472270 到 0.4733，变化较小，`rsort/vvadd` 不变，`median/qsort/towers` 略升。
- 最终 RTL SHA-256：`f8d9a804aad0cbd78131e9f2491356186f91be703bcdb7ff4a2d62f3a588ca5e`。未运行面积综合或时序分析。

## 2026-11-29：加入 fetch 阶段 BTB

- 默认 IPC benchmark 恢复为官方六个 `perf_*`，`config.mk` 不再写死 correctness 用例；正常/压力仿真增加可选 `PREDICTOR_STATS=1` 条件分支方向统计。
- BTB 前官方六项共 59,530 个条件分支、12,025 次误预测，准确率 79.80%；`qsort=71.12%`、`towers=65.64%`，`rsort/vvadd` 已超过 98%。
- `Predictor` 内新增 64 项直接映射 BTB，保存 tag/target/条件或 JAL 类型。方向查询前移到 fetch，元数据按 bank/Decoder 对齐传递；B/J 在组交付时从立即数分配目标。
- 首个 BTB 预测 taken lane 截断组并产生 `fetch_next_pc`，PriorityEncoder 保证最老 lane 优先；bit31 通知 Issuer 不再二次重定向，miss/JALR 保留后备路径。
- 普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,595 项检查，单 outstanding 从机通过 1,575 项定向检查；`ModuleTests`、`CommitterTests`、RTL 生成和 Verilator 构建通过。
- 新增 JAL 热循环后，同一定向程序从 71,840 降为 67,570 周期。官方六项 GEOMEAN 从 0.4162 提升到 0.472270（约 13.5%），总方向准确率为 79.83%，收益主要来自目标重定向。
- 后续方向优化：`qsort` local 71.82% 明显高于 gshare 62.43%，先调 chooser；`towers` 两者均低且仅 195 个分支，RAS 优先级高于扩大 PHT。
- 最终 RTL SHA-256：`1c0a755a34254c3c1a682a54bc31f4c6ec5dbcd23764b64c62ddf6542dfac9a3`。未运行面积综合或时序分析。

## 2026-11-29：实现 committed store buffer

- `Config.scala` 新增 `storeBufferWidth=4`；CPU 内 FIFO 保存原始地址/value/mask，普通 store push 即向 Committer ACK，不再等待 D-cache/AXI 才退休。支持满时同拍 pop+push 和参数化回绕。
- FIFO 只含已提交 store，flush 不清除；head 在后台 lookup/miss/dirty writeback 完成前持续有效，最终 `out_done` 只 pop，不重复 ACK Committer。
- LSU 先按 oldest-to-youngest 应用 FIFO，再应用 ROB ready stores，逐字节处理重叠、完全/部分 forwarding；push/pop 交界无年龄空窗。
- 后台写 D-cache 仍等待已接受 load/replay 完成；MMIO exit 等 FIFO、load 和写通道排空，B 返回后才 ACK/halt。单写通路和 store 提交组边界保留。
- 普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,594 项检查，单 outstanding 从机通过 1,574 项定向检查；`storeBufferWidth=1` 也通过，最终恢复 4。`ModuleTests`、`CommitterTests`、RTL 生成和 Verilator 构建通过。
- 定向新增超过四项的连续 store、重叠 SB/SH/SW、后续 load 和退出排空。17 项 benchmark 全部通过，GEOMEAN 从 0.3719 到 0.3728，各用例有升有降。
- 最终 `verilog/generated/student_top.sv` SHA-256：`7a19934b81784b7babde080a9b6484eb4f1475681eff318da37d6360eb820e7e`。未运行面积综合或时序分析。

## 2026-11-29：修复 fix.md 第 5 项的查询流水化

- Cache 在空闲或旧 load hit 且无 SRAM 写入时接受新查询；查询接收移到旧响应之后，store/refill/replay/dirty writeback 继续独占 SRAM 周期。
- I-cache 旧组交付 Decoder 同拍可用下一 pc 查询新组，新组 active/done 设置优先；空间背压、redirect 和四 bank 整组交付不变。
- D-cache 旧响应先于新请求处理，新查询的 active/slot 设置优先，避免旧 hit 清除新查询状态。
- 普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,588 项检查，单 outstanding 从机通过 1,568 项定向检查；`loadConcurrency=1` 也通过，最终恢复 4。`ModuleTests`、`CommitterTests`、RTL 生成和 Verilator 构建通过。
- 新增 1000 次、每次 32 个 NOP 的热循环回归；独立对照从 20,238 降为 15,245 周期，验证连续命中吞吐改善。
- 配置的 17 项 benchmark 全部通过，`MAX_CYCLES=100000000`、`LATENCY=10` 的几何平均 IPC 从 0.3656 提升到 0.3719（约 1.7%）；各用例不完全同向。
- 未改变 4B 缓存行、16 项 ROB、Cache 容量/相联度或单端口 SRAM；未实现取指缓冲、前缀译码、预取或 store 查询流水化。
- 最终默认配置的 `verilog/generated/student_top.sv` SHA-256：`38c15e87e4110fbb55b09d572f3549b3334e0588c017cacf685ef4eaa897fd6f`。未运行面积综合或时序分析。

## 2026-11-29：修复 fix.md 第 4 项的 load 并发

- `Config.scala` 新增 `loadConcurrency=4`；LSU 和 CPU 的 slot、id 宽度均参数化，临时改为 1 的构建和定向回归也通过，最终恢复 4。
- LSU 每个 slot 保存 ROB/目的寄存器、load 类型、地址和 forwarding 字节。内存 load 不再用一份 `in_process` 阻止后续 RS 执行；flush 后已接收 slot 等旧响应返回再释放。
- CPU 直接维护 load lookup/R/replay 状态。D-cache miss 安全转交 AR 后退出单笔 Cache waiting，多个 AXI R 等待可以重叠；返回字通过现有 Cache 的 `need_load=false` replay 路径完成分配、LRU 和脏回写。
- 读 FIFO owner 区分 I-cache bank、load slot 和 store miss，深度为 `issueWidth+loadConcurrency`（默认 8），支持非 2 次幂参数回绕。没有新增模块、类或源码文件。
- 普通/MMIO store 等全部已接受 load 完成后才修改 D-cache，防止较年轻 load 的旧数据 replay 覆盖新 store；store 本身未改为 store buffer。
- 普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,587 项检查；单 outstanding 从机通过 1,567 项定向检查。`ModuleTests`、`CommitterTests`、RTL 生成和 Verilator 构建通过。
- 定向新增八连发冷 load、混合宽度/偏移、slot 复用和误预测路径排空。种子 `20261128`、内存延迟 100 时，总 outstanding 峰值 8、data outstanding 峰值 4。
- 配置的 17 项 benchmark 全部通过，`MAX_CYCLES=100000000`、`LATENCY=10` 的几何平均 IPC 为 0.3656；此前为 0.3643，各用例有升有降。
- 最终默认 4 的 `verilog/generated/student_top.sv` SHA-256：`b1c60e9cf0bd07f1e01ccef487c4b1b64946e59b0c03e46684171ada9548fdf8`。未运行面积综合或时序分析。

## 2026-11-28：修复 fix.md 第 3 项

用户已完成第 2 项；本次保留该修改，直接修改 Chisel 并提交 `main`。按要求不运行性能、面积或时序测试。

### 实现

- `CPU.scala` 移除新一组 I-cache 查询对共享读通路空闲的要求：D-cache miss 等待期间可以查 I-cache，命中指令可以继续进入 decoder。
- `CPU` 类直接维护 4 项响应归属 FIFO + 一个预留 FIFO 名额的 AR 保持寄存器。计入 AR 预留后总共最多 4 笔，不是 4+1 笔；没有背压时可连续发送 AR。没有新增模块、类或源码文件。
- 每个 I-cache bank/D-cache 一个 busy 位，从选择请求起直到 R 握手保持，防止 `out_neednew` 持续为高导致重复读。D-cache 优先，再按 I-cache bank 编号仲裁。
- `ARVALID/ARADDR` 在背压和重定向期间保持；重定向不会清空已接受事务。旧 I-cache 的 FIFO 项及尚未握手的 AR 都标记丢弃，返回后释放 busy。新路径可以查询同一 bank，但若 miss，需等待该 bank 的旧事务排空。
- D-cache 返回继续完成 cache 内部工作，错误路径 load 的结果仍由现有 `lsu_discard` 屏蔽；dirty writeback、store、AW/W/B 通路保持原行为。
- 单个 cache 仍只有一个 miss，取指仍按完整四条交给 decoder。后续 LSU/store buffer、Cache 流水化等工作写入 `fix.md`。
- `tests/axi_stress.cpp` 改为按序响应 FIFO，默认允许 4 个 outstanding；`AXI_READ_DEPTH=1` 可检查只接受单请求的从机。R 数据在接收请求时保存，响应期间保持稳定；增加读并发/I-D 重叠的覆盖统计。

### 验证与生成文件

- Scala 2.13.12 / Chisel 6.4.0 编译通过；firtool 1.62.0 完成 RTL 生成；Verilator 构建普通和背压仿真器通过。
- 普通内存回归：21/21 程序、6,574 项寄存器/内存自检通过。
- 默认 4 项队列的随机 AXI 背压回归：21/21 程序、6,574 项自检通过。
- `AXI_READ_DEPTH=1` 单请求从机：定向程序 1,554 项自检通过，确认持续 AR 背压下兼容串行从机。
- 额外以 AXI 随机种子 `20261128` 运行定向程序：返回值正确，最大未返回读请求为 4；观察到 43 次 D-cache 读尚未返回时接受指令读，确认整机连线确实允许重叠。
- 已更新 `verilog/generated/student_top.sv`，生成文件与当前 Chisel 同步。
- `git diff --check` 通过。未重新运行官方 correctness 测试集，未运行官方性能集、IPC 对比、面积综合或时序测试。

### 本地复现（仓库根目录）

```bash
git switch main
git pull --ff-only origin main
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate
make build APPIMAGE=
python3 tests/regression.py --sim build/sim --seeds 20
python3 tests/build_stress.py
python3 tests/regression.py --sim build-stress/sim --seeds 20 --stress
AXI_READ_DEPTH=1 python3 tests/regression.py --sim build-stress/sim --seeds 0 --stress
```

以下为历史交接记录；其中 IPC、官方正确性、RTL 摘要和面积状态均属于旧版本，不代表本次验证。

## 2026-11-26 历史交接

更新日期：2026-11-26。分支：`codex/repair-original-chisel`，PR：<https://github.com/suisdavid/CPU/pull/2>。

用户最新要求：停止继续面积测试，提交全部最终代码、测试脚本和进度，并提供本地 IPC/综合命令。此交接没有启动新的面积任务。上轮执行环境已重置，旧并行任务会话不存在；本次从远端恢复最新源码及会话中尚未提交的脚本。

## 已完成

- 在原代码中修复编译及功能问题，保留原有四发射、RS/ROB、算术单元、预测器和缓存结构。
- 按后续要求只在 `CPU-chisel/Committer.scala` 和 `CPU-chisel/CPU.scala` 改动多提交硬件：每周期最多 `issueWidth=4` 条按序退休，多路回写和提交旁路；同目标寄存器年轻值优先，新重命名不被旧提交清除。
- 保留单 store 事务和单预测器更新端口：store 等待 ACK 且结束提交组；第二个分支等待下周期；误预测、halt、未就绪缺口阻止年轻副作用。
- 生成 RTL 已入库：`verilog/generated/student_top.sv`，SHA-256 `f3843a649f09385b383eb00ea9c63e384618abd9ecba186f049e70a614eb16a1`。硬件提交 `e79d60ae8bbe129d1c078035a72820aa4fc856d0`。
- Scala/Chisel/firtool、Verilator 构建及 Committer 定向单元测试通过。覆盖满宽退休、同时入队、40 轮环绕、槽 15 跨环、CDB 缺口、store 背压、分支排序、各槽误预测、halt、x0、clear。
- 普通 AXI 和独立随机阻塞 AXI 各通过 21 个程序、6,574 项检查。
- 排除 `pi` 后官方正确性 18/18 通过，条件为 `LATENCY=10`、`MAX_CYCLES=100000000`。`qsort=2629393`、`tak=1884271`，仍超过默认 100 万周期，未验证线上隐藏测试。
- 官方性能 6/6 通过，几何平均 IPC 从 `0.2969101015993677` 到 `0.3025303017987908`，提升约 1.8929%。`vvadd` 小幅回退，其余五项改善。未测停顿计数器。

详细记录：[多提交验证](CPU-chisel/VALIDATION_ISSUEWIDTH.md)、[性能](CPU-chisel/PERFORMANCE.md)、[修复说明](CPU-chisel/REPAIR_NOTES.md)。

## 面积：按要求停止，尚无总面积

- 工具：固定课程 Yosys 0.63 commit `70a11c6bf0e8dd669f56c7da3587f78b405138e2`、对应 ABC、ASAP7 RVT TT、FakeRAM、sv2v 0.0.13。
- `tests/GenerateArea.scala` 从同一硬件源码生成 `--preserve-aggregate=none` RTL，再经 sv2v 转换。该输入此前通过 6 项 perf 和 21 程序/6,574 项回归，与提交 RTL 的输出及周期数完全相同；不是形式等价证明。摘要见 [area-input-issuewidth.json](CPU-chisel/measurements/area-input-issuewidth.json)。
- 默认扁平化流程此前被 SIGKILL 终止，疑似内存不足；`diagnose` 的 `opt_hier` 曾报 Adder 端口不匹配。不能声称默认综合通过。
- 最后可观察到的层次化流程：前六阶段完成、20/20 模块 techmap 完成、全局 dfflibmap 完成；ALU、ALU_1 的串行 ABC 完成。切换三任务并行后，Adder 映射导出完成，ALU_2、ALU_3、BRU 正在运行。此后进度未确认，最终网表合并、全设计 mapped 检查和面积汇总均无已确认结果。
- `tests/parallel_area.py` 保留相同 ABC 命令及库，独立导出所选模块后合并；SHA-256、单模块导出边界、全设计检查和独立面积核对均在脚本中。最终端到端流程未完成，不能当成已验证的面积报告。
- `tests/hierarchical_area.py --abc-limit N` 可以在保存 N 个串行 ABC 模块后停下；`parallel_area.py --abc-prefix N` 从该前缀继续。最新串行前缀为 2；本地从头运行建议前缀 0，命令见下文链接。
- 未运行 OpenSTA；2 ns 为 ABC 目标，不是已验证频率。历史 SRAM 模型面积 5,740.255672 µm² 只代表 SRAM 部分，不能当作 CPU 总面积。

已保存的中间快照：[CPU-area-progress.tar.gz](https://chatgpt.com/library?file_id=libfile_a888220a23648191a2565dd3a06417d2&account_id=personal)，最后确认版本 2，158,950,607 字节。它包含准备输入、stage-05、完整 module-19、dfflibmap 和 **ALU（abc-00）** 检查点及校验链；不包含后来完成的 ALU_1/Adder。module-19 SHA-256 为 `8b2623e353be68e2c91caab21b697d5d34a8dad454f91235ee8c6707b4cc9c51`，abc-00 为 `60157711edfa5f44673caa7fcbf87aa8d27a58071690c85db5514349f95badcd`。检查点签名绑定原路径及工具摘要，跨机器本地运行应按文档重新生成，不强行改签名。

## 本地运行及交接范围

完整、可复制的命令：[docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md)。包含 Docker 环境准备、Chisel 生成、IPC、排除 pi 的正确性测试、课程默认综合及可续跑层次化流程。

仓库保存源码、生成的提交 RTL、测试脚本、测量数据和文档。工具二进制、依赖缓存、仿真构建目录和大型综合中间网表不作为 Git 源码提交；必要的中间恢复快照见上方链接。

本次交接仅检查 Python 语法/CLI、文档命令与当前脚本参数、生成 RTL 摘要及 Git 差异，不重新运行 CPU 回归或面积综合。新增的 Docker 扩展镜像未重新构建；完整综合和时序仍需在本地执行。

## 2026-11-26 本地 Docker 构建修复

用户日志显示 GCC 13.3 在链接 OpenSTA 时发生 `lto1` / `jobserver_info::return_token` 内部错误。Dockerfile 现对固定 OpenSTA 源码显式禁用 Release IPO/LTO；其上游 CMakeLists.txt 会强制开启该属性，不能只靠 `-D` 参数关闭。CPU、Yosys/ABC、ASAP7 配置不变。完整 Docker 构建仍需用户本机确认，没有重启面积测试。

验证：使用固定上游的真实 IPO 配置片段、CMake 3.28.3 和本机 GCC 14.2 做三目标最小构建。确认原配置覆盖两个命令行 OFF 设置，修复后 OpenSTA/sta_swig/sta 均无 `-flto` 编译参数，sta 链接亦无 `-flto`，最小程序构建及运行通过。验证使用了 Dockerfile 中同一条 sed 命令；没有声称复现了用户的 GCC 13 崩溃或完成了完整 Docker 镜像构建。
