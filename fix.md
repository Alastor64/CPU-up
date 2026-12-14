# CPU 待修复与优化清单

## 2026-12-14 通过 500 MHz 联合检查

同一份 RTL 在课程默认 `opt` 流程下的估算主频为 **540.37 MHz**，六项性能测试的几何平均 IPC 为 **1.11802941**，含 SRAM 总面积为 **28,520.43 µm²**。三项均达标。

在 2 ns 下复查同一份网表，最差建立裕量为 **+149.610 ps**，24,364 个终点均通过。时钟最小脉宽和最小周期检查也通过。最慢路径从 `cpu.cdbs_1_id[5]` 到 `cpu.committer.headOH[6]`，对应网表引脚 `_473977_/QN` 和 `_486486_/D`。

[综合与仿真结果](CPU-chisel/PERFORMANCE.md) · [复现命令](docs/LOCAL_TESTING.md) · RTL [0a8b2d9](https://github.com/suisdavid/CPU/commit/0a8b2d970e77dc16cf9d7ac9451468b816ee3102)

## 历史记录 · 2026-12-14 复核 300 MHz 阶段目标

课程默认 `opt` 的综合后估算主频为 **403.31 MHz**，六项几何平均 IPC 为 **1.11795583**，含 100 个 SRAM 宏的总面积为 **29,014.08 µm²**。三项指标同时满足 300 MHz 阶段要求，主频仍低于最终的 500 MHz 门槛。

500 MHz 下的最慢路径从 ROB 尾指针 `cpu.committer.io_out_r[1]` 到 `cpu.Dcache.lstIdx[7]`，最差建立裕量为 −479.167 ps，24,078 个终点中有 8,163 个违例。在同一份网表上复核 300 MHz，最差建立裕量为 +854.166 ps，24,078 个终点均通过。旧版 44.32 MHz 和省略 `&dch -f` 得到的 381.52 MHz 仅供诊断。详见[完整测量结果](CPU-chisel/PERFORMANCE.md)。

## 历史记录 · 2026-12-14 旧版未启用 ABC 缓冲的诊断

六项性能用例的几何平均 IPC 为 **1.12323**，扁平化诊断映射 `flat-nf` 的总面积为 **30,620.27 µm²**，OpenSTA 估计最高频率为 **44.32 MHz**。**尚未同时达标。** 本次诊断在扁平化和触发器映射后直接运行 ABC 的 `strash` 和 `&nf -D 2000`。面积与时序仅适用于这份诊断网表，课程默认 `opt` 尚未完成 ABC 的 `&dch -f`，因此还没有正式面积和主频。

最慢路径从 `_501776_/QN` 到 `_502723_/D`，2 ns 目标下的建立裕量为 -20.56497 ns。根据映射前后的触发器对应关系，路径从 `cpu.issuer.headOH[14]` 到 `cpu.issuer.op_buffer_15_r2[0]`。其中 `_294156_/Y` 的扇出为 630，单级延迟为 6.0281 ns，已超过 2 ns 的整周期预算。将写数据与重定向控制分离并改用独热操作数选择后，诊断主频降到 42.54 MHz，已舍弃该实验。

在保留版本上，CDB 有效信号到 D-cache 索引的建立裕量也只有 −18.0239 ns。下一步需同时缩短发射重定向和访存请求两条路径。可先检查是否能将旁路唤醒与缓存请求分拍，并测量对连续 load 和分支恢复的周期影响。每次改动后都要重新检查六项 IPC、完整面积和时序。

## 2026-12-13 面积检查

扁平化诊断映射（省略 ABC 的 `&dch -f`）的总面积为 **22,449.81 µm²**，比 36,000 µm² 上限低 **13,550.19 µm²（37.64%）**。默认 `opt` 尚未完成，达标结论待复核。旧版本的整机综合在当前内存条件下被终止，分模块诊断降幅 72.36% 只用于定位面积来源。

- 已核对标量 RTL、网表映射和 SRAM 实例数，已覆盖 6 位标签回绕、分支清除、跨字节转发和除法请求背压。
- 六项性能回归的几何平均 IPC 从父版本记录的 1.13614 降到 0.96904（下降 14.71%）。未运行 OpenSTA，2 ns 仅为映射目标。尚无布局布线数据。完整课程评分还取决于频率和 IPC。
- 本次改动与测试口径见 [REPAIR_NOTES.md](CPU-chisel/REPAIR_NOTES.md)。

## 2026-12-12 预取版

2026-12-12，分支 `codex/ipc-prefetch-20261212`，基线 `39a0eac`。相同六项官方性能测试的几何平均 IPC 从 **0.87541 提高到 1.13614（+29.78%）**，六项用例的周期数都下降。D-cache 仍为 4 KiB，四个 I-cache bank 合计 16 KiB。整机面积上限为 36,000 µm²，尚无完整综合与时序结果。

- 已覆盖预取响应合并、脏行和 store 失效、读通道背压、ROB 满载同拍复用。旧的单槽预取实验已撤回，本版使用独立于 LSU 的预取请求编号。
- 仍待评估时序和整机面积，尤其是重定向到取指、译码到发射队列、ROB 退休到可用空间、LSU 地址直送，以及读地址仲裁路径。
- `perf_qsort` 方向误预测 11,003/37,664，准确率约 70.79%。分支恢复代价降低后，方向预测仍有改进空间。各项 IPC 和测试范围见 [PERFORMANCE.md](CPU-chisel/PERFORMANCE.md)。

## 2026-12-11 第二轮历史状态

2026-12-11 第二轮：基于 `070bc73`，在 `codex/ipc-20261211-next` 保存 D-cache 仲裁调整。六项官方性能几何平均 IPC **0.83070833 → 0.87541023（+5.38%）**。只在现有 `CPU.scala` 修改仲裁条件，未新增寄存状态，D-cache 仍为 4 KiB。IPC 尚未达到 1；整机面积是否 ≤36,000 µm² 及实际时序仍未验证。

- 已调整 D-cache 仲裁以提前启动等待中的 load，并在 store buffer 满时优先释放空间；既有功能回归通过。
- 写回转发与取指调整收益分别仅约 0.008%、0.067%，未保留；两种更长局部历史的预测器配置回退，恢复原配置。
- 下一步仍需解决 load 等待及分支误预测；扩大资源前需完成整机面积/时序核算。此前已经缓解的写回与仲裁等待不应重复当作未实现功能。

## 2026-12-11 第一轮状态

2026-12-11：在 `codex/ipc-20261211` 保存 CDB 同拍退休旁路和 4 项 AXI 写回队列，基于 `2a5e1d1`。本次重测基线与候选，六项官方性能几何平均 IPC **0.76494971 → 0.83070833（+8.60%）**。D-cache 仍为 4 KiB，I-cache 总计 16 KiB，未引入 RAS 或新模块。IPC 尚未达到 1；整机面积 ≤36,000 µm² 和时序仍未验证。

- 统计已经加入正常仿真器：`CPU_STATS=1` 输出 ROB/取指/load/replay/store/write 等重叠观察值；不得直接相加作为互斥停顿占比。
- 已实现 CDB 退休旁路和 4 项按序 AXI 写回队列；所有未完成写回地址均阻挡同字读请求。长 B 延迟、延迟写内存可见性、满队列及回绕已覆盖。
- 保留 4 KiB D-cache；12-bit gshare 实验撤回。最终 RTL SHA-256 为 `fdbc78d3ddce3189b16f293d26dab53ba252bdfbbce8acdb8eab7cf2d58d704a`。
- 下一步候选：load 返回/replay 端口占用、pending writeback 到 load 的转发、qsort 分支误预测。这些仍是待验证方案；RAS 不在当前计划中。

## 2026-12-10 历史验证状态

2026-12-10：在 `codex/ipc-verified-20261210` 保存正确性验证后的局部优化；父提交为 `32831f3`，不合并 main。D-cache 保留 4 KiB，I-cache 总计 16 KiB。当前几何平均 IPC 为 **0.76494971**，相对 main 已记录基线 0.58691037 提升 **30.34%**。IPC 尚未达到 1，**尚未确认整机面积不超过 36,000 µm²**。

load 同拍返回/发射、返回提前、miss/dirty writeback 交接、JALR 最后目标预测及 RS/计数器精简已实现并通过本次测试。默认参数保持不变。**整机面积和时序仍待验证**，不将该检查点描述为最终面积达标设计。详情见 `CPU-chisel/REPAIR_NOTES.md`。


以下编号清单为 2026-12-01 的历史记录；最新实现与验证以本节和 `REPAIR_NOTES.md` 为准。

更新：2026-12-01，分支 `main`。已按用户要求撤回 RAS，保留基于 `9cd47fc` 的提前恢复实现。以下沿用历史编号，与 11 月 30 日聊天中的“1. ALU 分配、5. 缩短误预测恢复”不是同一份编号。具体进展与验证范围见 [progress.md](progress.md)。

## 已处理

- **2. 预测 not-taken 分支不再中断顺序取指**：用户已在 `0d16da1` 修复；`Issuer.scala` 保留 `halt := Mux(rs.dest =/= 0.S, 2.U, 0.U)`。`rob.dest` 仍保存误预测恢复地址，不应交换两个分支。
- **3. I/D-cache 读通路串行等待**：已解除新一组 I-cache 查询对读总线空闲的依赖；读响应归属 FIFO 可连续发送不同 bank/cache 的 miss，当前深度由 `issueWidth+loadConcurrency` 派生（默认 8）。D-cache 优先，AR 背压时保持地址，重定向后的旧 I-cache 返回按序丢弃，D-cache 事务继续完成。读仲裁直接保留在 [CPU.scala](CPU-chisel/CPU.scala) 中，不使用独立模块、类或源码文件。

## 1. 需要补充停顿分类，确定下一步优先级

历史 `LATENCY=10` 的四路提交几何平均 IPC 为 `0.3025`，相对单路提交 `0.2969` 只提高约 1.89%。这是旧版本数据，**不是第 2、3 项修复后的结果**。

建议在用户下一轮测试时统计：提交 0～4 条的分布、ROB 满/空、I/D-cache miss、读请求 outstanding 数、分支重定向、LSU 等待及 store 阻塞提交周期。尚无这些数据，不能给各瓶颈分配百分比，也不能预估本次 IPC 收益。

## 4. 参数化 load 并发与 committed store buffer 已处理

- `Config.scala` 的 `loadConcurrency=4` 控制 LSU/CPU 待返回 slot 数；每个 slot 保存 ROB/目的寄存器、访问类型、地址和 forwarding 字节，内存 load 不再用一份 `in_process` 阻塞后续 RS 执行。
- CPU 让多个 D-cache load miss 的 AXI 等待重叠，R 按 slot 保存后经现有 Cache replay 完成分配、LRU 和脏回写。flush 后旧 slot 排空再复用。
- `storeBufferWidth=4` 实现 committed store FIFO：普通 RAM store 入队即可退休，后台仍按序写 D-cache；满时背压，支持同拍 push/pop 和回绕，flush 不清除已提交项。
- LSU forwarding 先按年龄应用 committed FIFO，再应用 ROB ready stores；部分覆盖由 load slot 与内存返回合并。in-flight head 在 pop 前持续参与 forwarding。
- 后台 store 不再等待全部 load 清空：年轻 load replay 按年龄合并 committed bytes；已完成但与待 replay word 重叠的 head 以 `store_retire_pending` 保留，hazard 消失后才 pop，非重叠 store 可立即完成。MMIO exit 仍等 FIFO、load 和写通道全部排空，最终 B 后才 ACK/halt。
- 单 Cache lookup/replay、单 AXI AR、单 D-cache/AW/W/B 写通路和 store 提交组边界不变。详细原理与验证见 [REPAIR_NOTES.md](CPU-chisel/REPAIR_NOTES.md)。

## 5. Cache 查询流水化已处理，其余缓存行与 ROB 项保留

- 已实现 load-hit 查询流水化：旧 load hit 返回同拍可接收新查询；store、refill/replay 和 dirty writeback 仍独占 SRAM 周期，避免端口冲突。
- I-cache 旧取指组交付 Decoder 同拍可用 `pc+4*issueWidth` 查询下一组，D-cache 旧响应与新 active 设置也有明确优先级。空间不足和 redirect 仍保留/清除旧组。
- 一组取指仍需四个 bank 全部返回才能进入 decoder；没有新增取指缓冲或连续前缀提前译码。后续若实现前缀译码，须保留剩余指令及 PC，防止重复分发。
- 缓存行仍为 4B，未实现 16B 行或相邻字预取。若扩展，需处理逐字填充、有效位、写回和关键字优先。
- ROB 配置 16 项、实际可用 15 项；`ringIndex` 和多处指针固定 4 位。若扩到 32 项，必须一并修正宽度、环绕和所有索引，不能只改 `ROBWidth`。

查询流水化原理和验证见 [REPAIR_NOTES.md](CPU-chisel/REPAIR_NOTES.md)。扩大 ROB/缓存行仍需结合停顿、面积和时序数据评估。

## 6. BTB 与提前误预测恢复已处理，RAS 和乘除法解耦保留

- 64 项直接映射 BTB 已在 fetch 同时查询方向/目标，首个预测 taken 的条件分支或 JAL 会截断当前组并保存 target 为下一 PC；预测元数据随 Decoder 对齐传递，bit31 防止 Issuer 二次重定向。
- BTB miss 条件分支和 JALR 仍由 Issuer 重定向。JALR 尚未使用 RAS；自修改代码和 BTB 同索引替换属于当前精度/功能边界，课程程序不依赖自修改取指。
- 误预测已前移至 BRU 的寄存 CDB 返回时恢复，不再等待分支到达 ROB 队头。仅截断 ROB/RS 的年轻后缀，保留较老指令及已提交 store；rename 从存活且未在同拍退休的 ROB 项重建，预测器仍在按序退休时训练。连续恢复与 ROB 回绕已验证。
- 已接受的年轻 load 和乘除法请求仍须排空，并屏蔽结果；较老请求正常完成。恢复后的第一次取指还会受旧 I-cache miss 排空、整组取指以及正确目标 Cache 命中情况影响。
- 乘除法仍占住发起它的 ALU。可通过独立 MDU 请求队列、结果标识及写回仲裁解耦；是否优先改取决于阻塞统计。
- 当前方向预测总准确率约 79.83%；`qsort` 应优先优化 chooser/local 选择，`towers` 更适合后续 RAS，不能把 BTB 命中率与方向准确率混为一谈。

## 后续验证范围与边界

- 最新提前恢复 RTL 已通过模块、普通/随机 AXI 回归及官方六个 `perf_*` benchmark；256 sets/4-way配置的 GEOMEAN 从基线 0.56101716 升至 0.58691037（+4.62%）。面积综合和时序分析尚未运行，新增恢复判断及 rename 重建需要后续评估关键路径。
- 同组 ALU 分配实验单独为 0.56480961，与提前恢复合并为 0.59062167；相对仅提前恢复只增加 0.63%，因此撤回。原调度仍可能将同组多条指令分给一个 ALU；若后续有不同负载或更高后端供给，再重新评估。
- 下一步候选仍包括：已知地址且不重叠的 load 越过等待数据的较老 store、D-cache replay/脏回写等待、整组取指等待。需分别测收益；本轮未修改这些路径，也未扩大 ROB 或 Cache。
- AXI-Lite 无读 ID，本实现要求按 AR 握手顺序返回 R，与现有仿真内存一致；不支持乱序返回，顺序 R 仍有队头等待。
- 每个 I-cache bank 仍最多一笔 miss；D-cache load 使用参数化 slot，store 保持单事务。单 Cache lookup/replay、单 AR 通道和整组四发射交付不变。
- 后续架构改动仍需写入 `REPAIR_NOTES.md`，并重新生成 RTL、运行正确性和压力回归。
