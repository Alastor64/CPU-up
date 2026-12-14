# 原稿修改对照

基线：`56ceb004d3fec975d5c33a937f12bef32b6453da`。完整逐行差异见 PR 的 Files changed；下表解释各文件修改的原因。

| 原文件 | 原稿的问题 | 修改及保留的结构 |
| --- | --- | --- |
| `Decoder.scala` | 输出声明为 Input；I/load/JALR 只取了 5 位立即数；JAL 缺最低位；未译码字段没有默认值 | 修正方向、位段和默认值，保持原 switch 译码与一级寄存器；增加回滚清除 |
| `Register.scala`、`CDB.scala` | Register 类名写成 RS；广播没有有效标志 | 修正类名，增加 CDB.valid，避免无结果时的旧值重复广播 |
| `Issuer.scala` | 环形缓冲区可用/占用量混用；重命名数组动态索引跨发射级；遗漏当前广播/提交旁路；JALR rd=rs1 使用了新值 | 保留 op/id 缓冲区和逐发射槽的 prods/spaces 传播；限定每级读取范围；修正 x0、旁路、目标地址和停止发射条件；预测信息随指令入缓冲区 |
| `Executer.scala` / Executer | RS 只分配 8 项而配置为 16；非队首出队时移动源索引错误；唤醒结果可能被移动覆盖 | 按配置分配；先形成 woken，再按原顺序选第一条可执行指令，并移动到新的环形位置；仍支持年轻就绪指令先执行 |
| `Executer.scala` / Mult | 部分积命名错误，遗漏低半部加法进位，高/低输出选择反了 | 保留四个 16×16 部分积、四个加法器和两级流水；补进位及低半部非零标志，用于有符号高半部结果修正 |
| `Executer.scala` / Divider、ALU | 用减法结果符号判断无符号大小；移位余数丢最高位；有符号除零及乘法高半部修正错误；立即移位未限 5 位 | 保留 32 级除法与共享资源握手；试减余数用 33 位，按无符号比较；补零除/溢出/符号边界与请求默认值 |
| `Executer.scala` / LSU | 老 store 地址未就绪时可能提前 load；部分转发值未与返回内存数据合并；初次请求的立即应答可能丢失 | 保留从 ROB 顺序搜索并按字节覆盖的转发方式；等待未知老 store；锁存转发字节并合并内存返回；修正请求握手 |
| `Committer.scala` | ROB 重复声明；store 在写完成前离开 ROB；无效 CDB 也可能匹配；输出缺默认值 | 初始修复保留按序单条退休；2026-11-25 按用户要求扩为最多 issueWidth 条按序退休及多路回写。store 到完成应答才出队，作为提交组边界；保留单个预测器更新端口；使用 valid 广播并清除已退休的 ready |
| `Predictor.scala` | 端口名、布尔/数值类型错误；更新历史及保存的预测字段不匹配 | 保留 LHT、PHT、Gshare、chooser 和原配置；训练保存的查询索引，推进当前已提交历史 |
| `Cache.scala` | 同步 SRAM 查询时序不完整；未检查 valid；数据寄存器只有 4 位；部分写缺失丢失其他字节；可能写回未选中的脏路 | 保留原 lookup/refill/writeback 三状态、四路 tag/data SRAM、LRU 与 write-back；补 ready/done、部分写合并、选定 victim 的地址/数据锁存和回写应答 |
| `CPU.scala`、`StudentTop.scala` | LSU/BRU 实例类型错误，缺连线；取指未保留各 bank 返回；AW/W 被当成同时握手；回滚撤销未结束事务；提交把 valid 当寄存器索引 | 保留原模块连接、发射分流和乘除仲裁；保留四个 I-cache bank；增加请求所有者/载荷及独立握手位；提交完整 32 位 MMIO 退出结果；回滚排空旧事务 |
| `Config.scala` / ringIndex | FIRRTL 中的 4 位环形加法内联成 packed Vec 下标后，Verilator 5.020 将表达式扩宽；15+1 读到越界槽位 | 显式保留 4 位索引连线，不增加状态。由整机波形定位；修复后原失败的部分字节转发与 hanoi 均通过 |
| `Generate.scala`、`checks`、`tests` | 没有完整 CPU 生成入口及覆盖关键边界的独立检查 | 增加生成入口、算术/RS 单元测试、自检 RV32IM 程序、独立随机 AXI 从机；课程仿真器和测试判定代码保持原样 |

配置保持四发射、四 ALU、16 项 ROB/RS/发射缓冲区（环形队列留一空槽）、四路 128-set Cache。现有索引宽度与此配置绑定，尚未声称其他配置已验证。

生成时保留 Vec/Bundle，Cache 每路每种元数据只保留一个索引写入口，RS/ROB 的广播更新按物理槽进行。这些改动减少生成器展开的重复连接，保留队列顺序、存储容量和替换策略。

## 2026-11-25：多提交

`Committer.scala` 从 ROB 队首扫描最多 `issueWidth` 个条目，只退休连续就绪前缀，以实际退休数量推进队首。未就绪、halt、误预测分支、第二个分支或 store 边界会停止扫描；store 应答前保持载荷，且仍可向年轻 load 转发。当前配置每周期最多退休 4 条普通指令，最多训练 1 个分支；store 提交后结束本周期提交组。

`CPU.scala` 将寄存器回写及送给 Issuer 的退休旁路扩为 `issueWidth` 路。相同目标寄存器由更年轻的提交槽覆盖；只有退休生产者匹配当前 producer 且本周期没有新的重命名时才清除 producer。预测器、Cache、执行单元及 AXI 数据路径未修改。

`checks/CommitterTests.scala` 覆盖满宽退休、同时入队/出队、槽 15 跨环回绕、CDB 就绪缺口、store 应答与背压、分支端口顺序、每个槽位的误预测截断、halt 与 x0。整机定向测试增加在长延迟 DIV 后积累 WAW/RAW 指令的场景。

## 2026-11-29：I/D-cache 并发读

原读通路有两个相互关联的串行点：一是新一组 I-cache 查询要求 `fetcher_waiting===0.U`，只要总线上还有一笔读，四个 bank 连 lookup 都不能开始；二是 `fetcher_waiting` 只保存一个 `read_owner`，必须等当前 R 返回后才能记录下一笔请求。因此 D-cache miss 不仅占用 AXI，还会阻塞指令查询；不同 I-cache bank 的 miss 也只能逐个发送、逐个等待。修复保留四个 I-cache bank、每 bank/cache 最多一个 miss、四路 Cache、四发射和原有写回通路，不扩大 Cache，也不支持 AXI 乱序响应。

### 具体实现原理

1. **从取指入口移除全局读事务锁。** 新一组取指的启动条件不再包含 `fetcher_waiting===0.U`，也不要求 `read_count===0.U` 或 `!read_pending`。现在只检查 `!fetch_active`、halt/redirect、Issuer/Decoder 空间，以及四个 I-cache bank 自身的 `out_ready`。所以即使 D-cache 或其他 bank 的 AR/R 尚未完成，只要本组四个 bank 可以接收查询，就会同时向四个 Cache 断言 `load_valid` 并启动 lookup。D-cache 的等待不再直接冻结 I-cache。

2. **把“一笔读只有一个 owner”改成四项有序响应归属 FIFO。** `CPU.scala` 的 `CPU` 类直接维护 `read_owners`、`read_discards`、`read_head`、`read_tail` 和 `read_count`，没有新增模块、类或源码文件。每次 AR 握手时，在 `read_tail` 指向的位置写入请求来源：0～3 表示对应 I-cache bank，4 表示 D-cache，然后推进尾指针并增加计数。这样前一笔 R 尚未返回时，后续 AR 仍能继续握手，不必再用一个全局 `fetcher_waiting` 等空。

3. **用信用计数限制 outstanding，并允许连续发 AR。** `read_pending`、`read_addr`、`read_owner` 和 `read_discard` 是 AR 保持寄存器；选中请求时就预留一项额度并置位对应 `read_busy`，AR 背压期间地址和 owner 不变。可用额度判断为 `(read_count + read_pending) < 4 || read_r_fire`，所以“已握手但未返回的 R”与“已选出但尚未握手的 AR”合计最多四笔。当前 AR 握手后可立即装入下一笔；R 与 AR 同周期时，计数保持不变但 head/tail 同时推进，因此不会因为等待额度释放而多空一周期。

4. **不同 bank/cache 独立排队，R 按 FIFO 找回请求者。** `read_busy` 是每个 I-cache bank/D-cache 各一位，只禁止同一个 owner 在前一笔事务未排空时重复发读，不阻塞其他 owner。仲裁先看 D-cache，再看编号最小的未 busy I-cache bank；D-cache 的 `out_neednew` 若已经发出过请求，其 busy 位会阻止它长期占据仲裁。R 到达时，`io.rready` 只要求 FIFO 非空，硬件读取 `read_owners(read_head)`，只给对应 Cache 的 `new_valid` 拉高；所有 Cache 共用当前 `io.rdata`，但只有被选中的 Cache 接收。随后清除该 owner 的 busy 位并推进 head。

5. **bank lookup、miss 等待和组完成相互独立。** 一组取指仍同时查询四个物理 bank。先命中的 bank 用 `fetch_done`/`fetch_data` 保存结果，不必保持 SRAM 输出；miss bank 可以逐周期把不同地址送入上述 outstanding 队列。已返回的 bank 先完成，其他 bank 继续等自己的 R，最终 `all_hits` 才把这四条指令一起交给 Decoder。因此并发发生在“不同 bank 的内存等待相互重叠”以及“I-cache 与 D-cache 的等待相互重叠”，没有改变四发射取指组的提交方式。

6. **重定向不撤销已接受的 AXI 事务，而是标记并排空。** redirect 时给现有 I-cache FIFO 项和待握手 I-cache AR 标记 discard，但继续接收 R、推进 head 并释放 credit/busy；返回数据不会再写入旧路径 I-cache。新路径可在重定向后重新 lookup，但若同一 bank 再次 miss，要受该 bank busy 限制，等旧响应排空后再发 AR。D-cache 的 discard 位不参与 `new_valid` 判断，返回仍完成 refill/writeback，错误路径 LSU 结果继续由 `lsu_discard` 屏蔽。这样既不会复位 FIFO 后丢失 R 的归属，也不会让旧指令数据污染新路径。

这里的“并发”不是单周期发出四个 AR——AXI4-Lite 仍只有一个 AR 通道，每周期最多握手一笔；也不是一个 bank 同时支持多个 miss。它表示最多四笔来自不同 bank/cache 的读可以在内存中同时未返回，无背压时可连续四周期发出，并且 D-cache R 未返回时仍能开始新的 I-cache lookup。

`tests/axi_stress.cpp` 使用有序响应队列模拟最多四笔未返回读，记录最大 outstanding 数和 D-cache 等待期间接受指令读的次数；`AXI_READ_DEPTH=1` 仍用于验证串行从机兼容性。

内联后的 RTL 重新生成并完成 Verilator 构建。普通内存与随机 AXI 背压回归均通过 21/21 程序、6,574 项检查，各程序周期数与内联前一致；单 outstanding 从机通过定向程序的 1,554 项检查。种子 `20261128` 的定向测试观察到最大四笔未返回读及 43 次 I/D 读重叠，确认解除串行等待的行为保留。

## 2026-11-29：参数化四个待返回 load

上一节是最初的 I/D 并发读实现；本节扩展其中的 D-cache owner 和读 FIFO。`Config.scala` 新增 `loadConcurrency=4`，LSU/CPU slot 数量和 id 宽度均由它派生。临时改为 1 后也完成 RTL 生成、Verilator 构建和同一定向回归，最终提交配置恢复为 4。

### LSU：保存返回上下文，而不是复制 `in_process`

原 LSU 用一份 `cur_rs/waiting/wanted/forwarded` 等待内存，`in_process` 会阻止后续 RS 指令执行。现在 `Executer.scala` 为每个 slot 保存 `load_rs`（ROB id、目的寄存器、load 类型）、原始 `load_addr`、九位 `load_forwarded` 字节标记，以及 valid/issued/discard。需要内存的 load 分配 slot 后不再置位全局 `in_process`，后续独立 load 和 store 可以继续执行；slot 全满只阻止新的内存 load，完全由老 store 转发的 load 仍可直接完成。

LSU 输出请求时附带 `out_id`，CPU 用 `addr_received_id` 确认接收，并用 `addr_id/addr_value` 返回。返回时按 slot 合并转发字节和内存字节，再执行 LB/LBU/LH/LHU/LW 扩展。由于 LSU 只有一个 CDB 口，返回有效的那一拍暂停新 LSU 发射，避免同拍产生两个 CDB。

flush 对未 issued 的请求直接释放 slot；已 issued 项在 LSU 中标记 discard，但必须等 CPU 回应后才释放。旧请求因此不能与新路径复用同一 slot 的新 load 混淆，旧响应也不会产生 CDB。CPU 继续排空已接受事务，LSU 只负责抑制错误路径写回。

### CPU/Cache：重叠 AXI 等待，复用单 Cache 填回通路

CPU 为每个已接收 slot 保存地址、返回数据和 `load_stage`：0 为初次 lookup，1 等待 AXI R，2 等待 replay，3 正在 replay。D-cache hit 可以直接返回；miss 只有在地址和 owner 已安全装入 AR 保持寄存器后，才将该 slot 转为等待 R，并用延后一拍的 `load_cancel` 清除 Cache 的单笔 waiting。延后一拍避免 `out_neednew` 与 `clear_status` 形成组合环，之后 Cache 即可接受其他 load lookup。

读 FIFO owner 编码改为：0～`issueWidth-1` 是 I-cache bank，`issueWidth+i` 是 load slot i，`issueWidth+loadConcurrency` 是 store miss。深度 `readDepth=issueWidth+loadConcurrency`，默认 8；head/tail 显式处理任意深度回绕，不依赖 2 次幂自然溢出。load R 只写入对应 `load_data/load_stage`，store miss 的 R 才直接驱动 D-cache `new_valid`。

等待 replay 的 slot 持有内存字，重新占用现有 D-cache lookup。`Cache.scala` 在 `need_load=false` 且 replay miss 时直接使用 `new_data`，仍经过原来的 victim 选择、tag/data SRAM 分配、LRU 更新和 dirty writeback，不新增第二套 Cache 状态机。lookup/replay 仍串行使用一个 Cache 端口，真正并行的是多笔外部内存等待。

普通/MMIO store 必须等所有已接受 load（包括 discard）完成。否则一个较年轻 load 可能先读到旧内存，在较老 store 修改 Cache 后又 replay 旧字并覆盖新数据。store 本身仍是原来的单 D-cache/AW/W/B 事务；load replay 产生的脏 victim 回写不受这一限制，必须正常完成。

### 覆盖与边界

定向回归新增八个连续独立冷 load，超过四个 slot 以强制复用，并覆盖混合宽度、非零字节偏移和延迟检查；另有长 DIV 阻塞提交、误预测路径 load 和 flush 后正确路径复用 slot。默认 4 的普通、默认 4 项与 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,587 项检查，单 outstanding 从机通过同一定向程序；参数 1 也通过 1,567 项定向检查。种子 `20261128`、内存延迟 100 的压力测试观察到总 outstanding 峰值 8、data outstanding 峰值 4。

该方案不是每周期接受四个 D-cache lookup，也不是单周期发四个 AR。单 Cache lookup/replay、单 AXI AR 通道和单 store 均保留；提升来自最多四个 load 的外部 R 等待可以重叠，以及 LSU 不再被一份 `in_process` 全局占住。

配置的 17 项 benchmark 全部通过，`MAX_CYCLES=100000000`、`LATENCY=10` 的几何平均 IPC 为 0.3656，此前为 0.3643。各用例有升有降，该数值只记录本次实测，不代表所有程序都加速。

## 2026-11-29：Cache 查询流水化

### load-hit 同拍交接与 SRAM 互斥

原 Cache 只有在 `!lstLoad && !lstStore` 时才 ready，因此一个 load hit 返回后要到下一拍才能接收新查询。现在 `Cache.scala` 把查询接收移到旧响应、refill 和 allocation 逻辑之后；空闲或旧操作为 load hit、`out_done=true` 且 `write_data=false` 时，`out_ready` 才允许新查询。新查询对 `lstLoad/lstStore/lstIdx/needTag` 的写入位于旧响应清除之后，所以同拍交接时新状态优先。

store hit/miss、load refill/replay 和 dirty victim 回写都可能写 tag/data SRAM，不满足上述 ready 条件，仍独占当前周期。旧 load hit 只读 SRAM 并更新年龄寄存器，新查询可以安全地驱动下一组 SRAM 读地址；底部元数据写仍使用旧 `lstIdx`。`clear_status` 会压低 ready，redirect/cancel 不同拍接收新查询。

### I-cache 整组完成与下一组查询重叠

`CPU.scala` 新增 `fetch_space/fetch_complete/fetch_start`。旧组满足 `all_hits` 且 Issuer/Decoder 空间足够时，当前拍仍按旧 pc 和旧 `fetch_done/fetch_data` 向 Decoder 输出；若四个 bank 都 ready，同一拍用 `pc+4*issueWidth` 查询下一组。赋值顺序为保存旧命中、完成旧组、启动新组，因此新组的 `fetch_active=true` 和 `fetch_done=false` 优先，旧组数据不会被新组覆盖。

空间不足时 `fetch_complete=false`，已完成组继续保留，不启动下一组。redirect 仍清整组。四个 bank 必须全部命中才交付的边界不变，没有新增取指缓冲或按连续前缀提前译码。

### D-cache active 优先级

Cache ready 流水化后，旧 D-cache load/replay hit 返回与新查询接收可以同拍。CPU 将旧响应处理放到新请求之前：旧响应仍按旧 slot 返回 LSU，新请求随后设置 `load_dcache_active/load_dcache_slot` 并优先，避免旧响应清除新查询的 active。store 命中不开放流水 ready，多 outstanding R/replay 和 store 排空规则不变。

### 验证与未实现范围

普通、默认 4 项与 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,588 项检查，单 outstanding 从机通过 1,568 项定向检查；`loadConcurrency=1` 也通过同一定向检查。新增热循环包含 1000 次迭代、每次 32 个 NOP，覆盖连续命中和分支重定向；独立对照中该循环由 20,238 降为 15,245 周期，返回值一致。

本次只流水化查询，不改变 4B 缓存行、16 项 ROB、Cache 容量/相联度、单端口 SRAM 或整组四发射交付；未实现取指缓冲、连续前缀译码、预取或 store 查询流水化。

配置的 17 项 benchmark 全部通过，`MAX_CYCLES=100000000`、`LATENCY=10` 的几何平均 IPC 从 0.3656 提升到 0.3719，约 1.7%。不同用例仍有升有降，热循环收益不能直接外推到所有程序。

## 2026-11-29：Committed store buffer

### 退休与后台写 D-cache 解耦

`Config.scala` 新增 `storeBufferWidth=4`，CPU 内直接保存原始 byte 地址、未移位 value/mask 以及 head/tail/count，没有新增模块或类。普通非 MMIO store 在 Committer 已到达 ROB 头部且 FIFO 有空位时同拍 push，并立即向 Committer 返回 `store_received`，因此退休不再等待 D-cache hit/miss 或 AXI。满时保持背压；若同拍最老项 pop，则允许 push，head/tail 同时前进且 count 不变。指针显式处理非 2 次幂深度。

FIFO 项在退休后才产生，分支 flush/redirect 不能撤销它。只有 head 可以占用原 D-cache store 通路；从 lookup 到 hit/miss、dirty victim 回写完成前，head 始终留在 FIFO 并参与 forwarding。最终 `out_done` 只 pop 和清 active，不向已退休的 Committer 再 ACK。同拍新普通 store push 的 ACK 独立处理。store 仍结束当前提交组，每周期最多退休一个 store，单 D-cache/AW/W/B 写通路保持不变。

### forwarding 年龄顺序与无空窗交接

CPU 把环形 FIFO 按 head 开始展开成 oldest-to-youngest 逻辑视图，不能用物理下标直接表示年龄。LSU 先逐字节应用 committed buffer，再应用 ROB 中尚未退休的 ready older stores，所以较年轻 buffer 项覆盖较老项，ROB store 又覆盖所有已提交项。in-flight head 在 pop 当拍仍有效；新 push 当拍尚未进入 FIFO，但它仍能从 ready ROB 被 load 看到，因此退休与入队交界处没有 forwarding 空窗。

每个有效 mask 字节按原始地址与 load 区间比较，全部覆盖时直接 CDB，部分覆盖时保存在 load slot 并与内存/replay 返回合并。未 ready 的 ROB store 仍阻塞年轻 load；已提交项地址和数据确定，不增加发射阻塞。

### 与 load/replay、flush 和 MMIO 的顺序

普通 store 可以提前退休并入队，但真正写 D-cache 仍等待全部已接受 load（包括 discard/replay）完成。这样较年轻 load 已取得的旧内存字先完成 replay，较老 committed store 再覆盖，避免旧数据覆盖新 store。已有 load 未排空时，后续 load 仍可执行，并通过上述 forwarding 看到缓冲 store；脏 victim 回写继续走原 AXI 写通路。

MMIO exit 不进入普通 FIFO。只有 store buffer 空、无后台 store、无待完成 load 且写通道空闲时才发出退出写，最终 B 返回才 ACK Committer 并 halt，保证旧 RAM 写入和退出结果的顺序。已提交 FIFO 在分支恢复期间继续排空。

### 验证与边界

定向回归新增超过四项的连续 store、重叠 SB/SH/SW、后续冷/热 load 和退出排空，覆盖满/回绕、年龄覆盖及部分字节合并。普通、默认 4 项与 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,594 项检查，单 outstanding 从机通过 1,574 项定向检查；`storeBufferWidth=1` 也通过同一定向检查，最终恢复 4。`ModuleTests` 和 `CommitterTests` 保持通过。

配置的 17 项 benchmark 全部通过，`MAX_CYCLES=100000000`、`LATENCY=10` 的几何平均 IPC 从 0.3719 到 0.3728；各用例有升有降。该实现解除的是退休对 D-cache/AXI 的等待，并未把后台写带宽扩展为四路，也未取消 store 提交组边界。

## 2026-11-29：Fetch 阶段 BTB

### 表结构与 fetch 元数据流水线

`Config.scala` 新增 64 项直接映射 `BTB_SETS`，现有 `Predictor` 每项保存 valid、PC tag、32 位目标和条件/JAL 类型，没有新增模块或文件。方向预测查询从 Decoder 输出端前移到 `fetch_pc+4*i`；fetch start 按物理 bank 保存方向及 local/global/chooser 元数据，组交付时恢复逻辑 lane，并用与 Decoder 同拍的寄存器送给 Issuer。提交训练仍使用首次 fetch 保存的历史，不会误用后续分支更新后的表项。

CPU 在组交付时从 B/J 立即数生成静态目标并分配 BTB。错误路径分配不会改变体系结构状态，同一 PC 的 B/J 编码仍决定同一目标；直接映射同索引替换是精度权衡，不是正确性依赖。JALR 目标依赖寄存器，本实现不分配，仍由 Issuer 计算，RAS 留作后续优化。

### 组截断、next PC 与二次重定向抑制

四个 lane 的 `btb_applied` 经 PriorityEncoder 选择最老命中：条件分支要求原方向预测 taken，JAL 无条件采用。fetch start 保存首个命中 lane+1 为有效指令数、BTB target 为 `fetch_next_pc`；未命中保持四条和顺序下一 PC。组完成按保存的有效数驱动 Decoder，完成同拍可用 target 查询下一组。BTB miss 的 taken 条件分支保留 Issuer 后备重定向，not-taken 命中不截断。

预测元数据 bit31 标记 BTB 已应用。Issuer 对标记的条件分支/JAL仍计算 PC 期望、ROB 恢复地址及实际结果，但不再产生 `halt=2/frozen/out_pc_val_changed`，避免目标组刚到达又被同一分支清空。实际误预测仍由 BRU/Committer flush 修复，BTB 只影响推测取指。

### 准确率、性能与后续方案

统计基于正常 `LATENCY=10` 下已提交条件分支，不混入 JAL/JALR。BTB 前共 59,530 个分支、12,025 次误预测，准确率 79.80%；BTB 后 12,006 次误预测，准确率 79.83%，说明收益来自目标重定向而非方向表变准。`qsort` 从 71.12% 到 71.46%，`towers` 从 65.64% 到 65.13%，方向预测仍有独立优化空间。

`qsort` 当前 local 71.82%、gshare 62.43%，chooser 仍选择约 30.92% gshare且两者分歧 36.13%，应优先实验更保守的 chooser/偏向 local，而不是盲目增加全局历史。`towers` 仅 195 个提交分支，local/gshare 都约 62～66%，冷启动和递归目标更重要，下一步 RAS 比扩大 PHT 更合理。`median` 两者约 78～80%，可再做历史长度与选择器敏感度扫描。

普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,595 项检查，单 outstanding 从机通过 1,575 项定向检查；`ModuleTests`、`CommitterTests` 通过。新增 JAL 热循环后，同一定向程序由 71,840 降为 67,570 周期。官方六项 GEOMEAN 从 0.4162 提升到 0.472270，约 13.5%；方向准确率与 BTB 目标收益需分别评估。

## 2026-11-29：Store/Load 调度与 Replay 合并

### 为什么不能只删除全局等待

此前 committed store 必须等全部 `load_valid` 清空才写 D-cache。直接删除该条件会让已写完并 pop 的 store 丢失元数据，年轻 load 随后的旧内存字 replay 可能再次覆盖它。新实现同时修改 replay 数据和 head 生命周期，而不是只调整优先级。

CPU 将 FIFO 展开为共享的 `store_view_*` oldest-to-youngest wires，同时供 LSU forwarding、replay 合并和 head 管理使用。正在写 D-cache或等待年轻 load 的 head 在真正 pop 前始终位于视图中。

### Replay 字节合并

load replay miss 以 `load_data(slot)` 的四个字节为底，按 FIFO 年龄顺序覆盖同一 4B word 内所有有效 store mask 字节，较年轻 store 后写并覆盖较老值。合并结果继续走原 `need_load=false`、victim/LRU/SRAM/dirty-writeback 通路；不同 word 不受影响。LSU 自身的 ROB+buffer forwarding 仍负责体系结构返回值，replay 合并负责 Cache 后续内容也正确。

hazard 以整个 4B replay word 为粒度，而不只比较 load 请求字节，因为 replay 会写全字。即使请求字节不重叠，只要落在同一 replay word，也按有 hazard 处理。

### Head 完成与延迟 pop

D-cache store 启动不再要求 `!load_valid`。store 的 `out_done` 到来时，若 head 与任何有效年轻 load 的 replay word 不重叠，可立即 pop；若重叠，则设置 `store_retire_pending`，写操作已完成但 head 保留。pending head 不重复发 store，继续为年轻 load replay 提供字节，普通 load/replay 可继续执行。

`store_pop=(store_complete||store_retire_pending)&&!store_head_hazard`。最后一个重叠 load 完成后 hazard 消失，head 才 pop，后续 store 才可成为新 head。满 FIFO 的同拍 pop+push/count、flush 保留和 MMIO 全部排空规则不变。这样非重叠 store 不再等待所有 load，而重叠 store 也不会因提前 pop 丢失合并信息。

### 验证与性能

新增两个较老 partial/word store 与四个连续年轻冷 load：两个字需要合并，两个字独立，最后复读重叠字确认 Cache 未回到旧值。普通、默认 4 项和 `AXI_READ_DEPTH=8` 随机背压回归均通过 21/21 程序、6,600 项检查，单 outstanding 从机通过 1,580 项定向检查；`ModuleTests`、`CommitterTests`、macOS及 Docker/Verilator 5.020 构建通过。

官方六项 GEOMEAN 从 0.472270 到 0.4733，整体变化很小，`rsort/vvadd` 周期未变，`median/qsort/towers` 略升。本次主要解除不必要的一致性等待，不声称所有用例都获得明显加速。单 D-cache lookup/replay、单写通路和 FIFO 顺序仍保留。

## 2026-11-29：参数敏感度与 Cache 组数优化

在不改变 Tomasulo、流水结构、模块接口或发射宽度的情况下，对安全配置逐项重新生成 RTL、运行定向正确性和官方六项：

| 实验 | GEOMEAN | 结论 |
| --- | ---: | --- |
| 基线：load=4、BTB=64、PBIT=8、KBIT=4、128 sets | 0.4733 | 对照 |
| load=8 | 0.4732 | 增加待返回数量无收益 |
| BTB=128 | 0.4733 | 容量冲突不是主要瓶颈 |
| KBIT=6 | 0.4728 | 局部历史扩大反略降，PHT代价不值得 |
| PBIT=10 | 0.4740 | 收益极小且定向程序回退，不采用 |
| 256 sets / 4-way | **0.5610** | 约 +18.6%，显著减少组冲突/容量缺失 |
| 512 sets / 4-way | **0.5815** | 更高 IPC，但相对256仅约+3.7%，SRAM再翻倍 |

load=8 初次超时还暴露出 `load_read_owner` 加法位宽问题：3 位结果会把 slot4～7 的 owner 8～11 截成 I-cache 0～3。现用 `issueWidth.U(readOwnerWidth.W)` 显式扩位；这是参数化正确性修复，不改变流水骨架。修复后 load8 功能正确，但性能仍无收益，所以最终恢复4。

最终配置选 `setSIZE=256/setBIT=8`，其余采用 load=4、store=4、BTB=64、PBIT=8、KBIT=4。单个四路 Cache 的数据容量由约2KiB增为4KiB，四个I-cache bank与D-cache合计约10KiB→20KiB；512配置约40KiB。256保留大部分收益，512是纯IPC备选，但两者都必须重新做FakeRAM面积和时序评估，不能仅凭IPC判定课程得分。

最终256配置通过普通、默认4项和8项AXI压力回归21/21程序、6,600项检查，单outstanding从机1,580项检查，以及模块测试和Docker构建。官方六项：median 0.4561、multiply 1.3038、qsort 0.4827、rsort 0.4231、towers 0.6477、vvadd 0.3964。`multiply`高IPC来自热循环、约89.76% taken且方向预测约89.97%、BTB目标命中及较少数据Cache压力；其他用例更受Cache/内存访问影响。

## 2026-11-29：面积环境核验与Cache扩容量评估

已在Docker `cpu2026-local`中核验Yosys 0.63 (`70a11c6bf`)、sv2v 0.0.13、Verilator 5.020、OpenSTA 3.1.0和Python 3.12.3。当前容器可用内存约7.2GiB，低于历史扁平化综合被杀的9.7GiB环境，不能保证全设计综合在20分钟内完成，因此本次没有启动全量Yosys/ABC。

使用`GenerateArea`和`measure_area.py --prepare-only`从真实RTL提取RAM实例；准备阶段约139秒。模型为FakeRAM 0.0419904 µm²/bit，data RAM需同时计入way和byte lane，不能只数宏模块。不同配置估算及36,000 µm²内的标准单元预算如下：

| 配置 | FakeRAM估算 | 允许的标准单元逻辑面积 |
| --- | ---: | ---: |
| 当前256 sets/4-way/4B行 | 11,265.52 µm² | 24,734.48 µm² |
| 512 sets/4-way/4B行 | 22,531.04 µm² | 13,468.96 µm² |
| 真正16B行、64 sets | 7,976.16 µm² | 28,023.84 µm² |
| 真正16B行、128 sets | 15,844.83 µm² | 20,155.17 µm² |

512 sets要求逻辑小于约13.47k µm²，要求最严格，不能在未测逻辑面积时认定可行。16B/64 sets在容量不增加的前提下tag数量降为四分之一，预算最宽松，但会引入多拍填充、字有效位、回写控制和组冲突；16B/128 sets容量翻倍，逻辑预算仍受限制。真正16B行还必须在实现后重新测面积和时序，模型估算不能代替完整综合。

## 2026-11-29：16B行面积估算与相邻字预取实验

曾尝试不增加Cache容量的相邻字预取：普通load miss在有空槽、无同地址在途且最多一个预取时，为addr+4复用load slot/replay。`vvadd` IPC由0.3964升到0.4119，`rsort`由0.4231升到0.4272，`multiply`由1.3038升到1.3127，证明连续访问确实能收益；但`median/qsort`暴露D-cache miss/cancel生命周期异常并出现长时间未结束，不能仅依据局部收益保留。

实验代码和临时调试输出已全部移除，没有保留`adjacentPrefetch`或`load_prefetch`。恢复RTL的SHA-256重新确认为`3928e296dff7bee6e43acb4d580dcb7e74eb36ef3a1000d9d7770212994bd9fc`，与已验证256配置一致；完整普通回归21/21程序、6,600项检查及官方六项GEOMEAN 0.5610再次通过。结论是相邻预取不是无代价优化，后续若重做必须先把预取请求与真实load的cancel/replay状态彻底分离，并重新验证面积和时序。

## 2026-11-30：缩短误预测恢复，并对照 ALU 分配收益

本轮从 `9cd47fc4ff1a136b9b1049bce9ef69b9dbc14c3f`（Backup before RAS experiment）开始；独立实验提交为 `32a01c6`，位于 `codex/early-branch-recovery`。2026-12-01 用户明确要求舍弃 RAS 并提交 `main`，最终主线整合说明见下一节。对应本轮聊天中的第 1 项 ALU 分配与第 5 项缩短误预测恢复。所有实现和检查都放在已有文件中。

### 原来的等待与本轮改法

原来 BRU 已算出预测错误后，还要等分支前面的指令全部退休，Committer 再发 flush，CPU 的 flush 寄存器再推迟一拍。若前面有冷 load 或 DIV，CPU 已经知道走错了，仍继续占用错误路径资源。

现在在 BRU 结果到达现有寄存 CDB 时，Committer 检查结果对应的 ROB 项确实存活且未完成，立即输出恢复地址；CPU 直接使用该输出重定向。没有把 BRU 的组合运算直接跨过 CDB 接到取指，也没有新增流水模块。

- ROB tail 截断到分支之后，保留分支和全部较老项。较老项在恢复同拍的正常退休、CDB 更新继续生效；年轻 store 不会提交。
- 每项 `recovered` 标记记录已发起恢复的分支；分支仍按序退休并训练预测器，但不再次重定向。较老分支稍后发现错误，可以覆盖较年轻分支先前的恢复。
- RS 按原有队列顺序保留较老项、删除年轻后缀；恢复这一拍暂停新选择，但保留存活项的唤醒。恢复 rename 时从最老到最年轻扫描存活 ROB，最后一个写同一寄存器的生产者获胜；排除同拍退休前缀，避免恢复已死亡的 producer tag。
- 已提交 store buffer 和其后台写回继续存在。较老 load slot 正常保留；年轻未接受 load 释放，年轻已接受 load 必须完成原有内存/replay 生命周期，结果丢弃后才释放 slot。
- 共享乘除法器只返回 ALU 编号，没有指令 ID。不能在撤销年轻 DIV 后立即复用该 ALU，否则旧响应可能被当成新指令的结果。因此保留在途请求直到结果返回，以 `discard` 屏蔽 CDB，再允许 ALU 继续执行。这也保证较老乘除法不会因分支恢复被全部清空。

年龄比较沿用现有 32 位递增指令 ID；未扩大 ROB/RS，也未引入 checkpoint、RAS、额外访存端口或新的 benchmark。恢复仍会受旧 I-cache 请求排空、目标 miss 和整组取指等待限制。

### 独立对照与保留决定

统一使用已有官方六个 `perf_*`、`LATENCY=10`、`MAX_CYCLES=100000000`，每次核对预期输出。IPC 为既有动态指令数除以周期数，GEOMEAN 是六项 IPC 的几何平均。

| 配置 | GEOMEAN | 相对基线 | 决定 |
| --- | ---: | ---: | --- |
| `9cd47fc` 基线 | 0.56101716 | — | 对照 |
| 仅修正同组 ALU 分配 | 0.56480961 | +0.68% | 撤回 |
| 仅提前误预测恢复 | **0.58691037** | **+4.62%** | 保留 |
| 两项合并 | 0.59062167 | +5.28% | 仅比提前恢复多 +0.63%，不保留 ALU 实验 |

ALU 实验用同组逐 lane 的组合轮转指针替代所有 lane 读取同一个旧 `startALU`，确实纠正同组集中分配现象。但整机瓶颈仍主要在别处，按用户要求舍弃小收益修改；最终 `Issuer.scala` 与基线一致。

| 用例 | 基线周期 | 最终周期 | 基线 IPC | 最终 IPC | IPC 增幅 |
| --- | ---: | ---: | ---: | ---: | ---: |
| median | 15,262 | 14,057 | 0.4561 | 0.4952 | +8.57% |
| multiply | 16,661 | 15,089 | 1.3038 | 1.4396 | +10.42% |
| qsort | 289,805 | 272,399 | 0.4827 | 0.5136 | +6.39% |
| rsort | 462,631 | 462,370 | 0.4231 | 0.4233 | +0.06% |
| towers | 8,149 | 8,013 | 0.6477 | 0.6587 | +1.70% |
| vvadd | 11,413 | 11,299 | 0.3964 | 0.4004 | +1.01% |

`rsort/vvadd` 改善很小，说明缩短分支恢复不足以解决其数据访存停顿；本轮距离 IPC=1 仍有明显差距。上述结果没有测量频率。恢复判断、选择性撤销与 rename 重建增加组合逻辑，后续必须结合面积和关键路径评估实际吞吐收益。

### 正确性与复现

- `CommitterTests`：较老未完成指令阻挡退休时提前恢复；同拍新发射被截断；过期年轻分支结果被忽略；已恢复分支正常训练且不重复 redirect；嵌套恢复覆盖 ROB 的全部 16 个起始位置。
- `ModuleTests`：原有算术/乘除法/RS 环绕检查，加上年轻 DIV 被撤销、较老 ADD 保留并唤醒、旧 DIV 响应丢弃、随后新 DIV 正确完成。
- 最终 RTL 的普通、默认 4 项及 `AXI_READ_DEPTH=8` 随机背压回归，各通过 21/21 程序、6,635 项寄存器/内存检查；`AXI_READ_DEPTH=1` 通过 1,615 项定向检查。定向程序新增 35 项，覆盖 WAW rename、较老 store、冷 load、错误路径 DIV/load 及嵌套分支。
- CPU-Simulator 19 个既有正确性用例排除 `pi`、`qsort` 后，17/17 全部通过（`LATENCY=10`、`MAX_CYCLES=100000000`）；与六项性能集分别统计，不将新回归程序用作 IPC benchmark。
- Scala 2.13.12、Chisel 6.4.0、JDK 21、Verilator 5.032；chiseltest 模块构建使用 `MAKEFLAGS='VK_PCH_I_FAST= VK_PCH_I_SLOW='` 避免该版本的预编译头兼容问题。
- 最终生成 RTL SHA-256：`736f58211e643c991b8b30dceb821a86741da00fd750768079ce6a55bddf84fa`。本轮未运行面积综合或时序分析；命令及测试集合见 `docs/LOCAL_TESTING.md`。


## 2026-12-01：舍弃 RAS，将已验证的提前恢复版本提交 main

用户明确要求“舍弃 RAS 更改”。因此本次以主线 `5f0246d6689b6fd693151d5ee323893ca8e405a0` 为父提交，用正常的新提交撤回其 RAS 实验，同时纳入 `32a01c6` 的提前误预测恢复；不改写已有提交历史。最终 CPU 逻辑、检查程序、仿真器和生成 RTL 与已验证的 `32a01c6` 一致；源码仅额外移除 Committer 两行的行末空白，并补全文档与主线使用说明。

### 最终保留的实现，按文件说明

| 文件 | 具体修改 | 作用 |
| --- | --- | --- |
| `CPU-chisel/Committer.scala` | 增加 ROB 每项的 `recovered` 标记与 `recovery_index`；检查 BRU 寄存 CDB 的有效位、指令 ID、ROB 存活范围、未完成状态及误预测位 | 分支结果返回就恢复，不再等待较老指令退休；忽略已撤销分支的旧结果 |
| `CPU-chisel/Committer.scala` | 恢复时 `r := recovery_index + 1`，清除年轻后缀的 ready/recovered；`l` 继续按本拍实际退休条数推进 | 保留分支及较老指令、较老 CDB 更新和正常退休，撤销年轻 ROB 项 |
| `CPU-chisel/Committer.scala` | 已恢复分支退休时不再发 flush，但照常按序更新预测器；新 ROB 项分配时清除 recovered | 防止重复恢复，不让错误路径分支训练方向预测器 |
| `CPU-chisel/CPU.scala` | `flush/flush_val/newaddr` 从寄存器改为直接使用 Committer 输出的组合连线 | 消除 Committer 发出恢复后额外等待的一拍；仍保留 BRU 到 CDB 的寄存级 |
| `CPU-chisel/CPU.scala` | 前端仍清空，后端接收选择性 `squash_valid`；全量 `clear_valid` 只由外部 flush 驱动 | 恢复较老未完成指令的执行，而非把整个 ROB、RS 和 MDU 一起清掉 |
| `CPU-chisel/CPU.scala` | x1～x31 producer 先置空，再按 oldest-to-youngest 扫描存活 ROB 的写寄存器项；跳过同拍退休前缀 | 恢复被错误路径 WAW 覆盖的生产者，避免把已退休指令重新登记为依赖 |
| `CPU-chisel/Executer.scala` | 恢复拍暂停 RS 新选择，继续唤醒存活项；按原队列年龄顺序截断年轻后缀 | 保留较老等待指令，避免恢复同拍又选出被撤销的指令 |
| `CPU-chisel/Executer.scala` | LSU 保留较老 slot，释放年轻未接受 slot，已接受年轻 load 排空后丢弃结果 | 不提前复用 AXI/load slot 身份，防止旧内存返回覆盖正确路径结果 |
| `CPU-chisel/Executer.scala` | ALU 增加 `discard`；被撤销的 MUL/DIV 请求继续排空，结果不广播，之后才能复用该 ALU | 共享 MDU 只返回 ALU 编号，必须防止旧响应被误认成新指令结果 |
| 既有测试文件与 `verilog/generated/student_top.sv` | 扩展 Committer/ALU/整机定向检查，并提交对应生成 RTL | 验证回绕、嵌套恢复、WAW、较老 store 与延迟返回等时序边界 |

已提交 store buffer 及其后台写回始终保留；错误路径的年轻 store 不得提交。没有增加 ROB/Cache 容量、发射宽度、端口、checkpoint 或新的模块文件。ALU 同组分配实验仍因收益小而撤回，`Issuer.scala` 沿用 `9cd47fc` 的调度逻辑。

### 明确撤回的 RAS 内容

- `Config.scala`：撤回 `RAS_DEPTH` 参数。
- `Predictor.scala`：撤回 speculative/committed 返回地址栈、栈指针和 RAS 查询/更新/flush 接口；保留原有 BTB 与方向预测器。
- `CPU.scala`：撤回 RAS return/call 识别、预测目标传递和 RAS 取指重定向。
- `Issuer.scala`、`ROB.scala`：撤回 `predictor_target` 以及 control、predicted_target、control_target、link_dest、ras 等元数据，JAL/JALR 回到已验证的基线处理方式。
- `Committer.scala`：撤回 RAS 专用退休检查与控制流栈更新输出；保留本次条件分支提前恢复。
- `scripts/sim.cpp`：撤回 RAS 专用 `PREFETCH_DEBUG` 临时日志，保留原有可选 `PREDICTOR_STATS`。合并过程中仅为 RAS 添加的 Verilator 信号名适配及 RAS 优先级测试也不进入最终提交。

曾准备保留 RAS 的合并候选，六项 GEOMEAN 为 0.5829；该候选按用户要求舍弃，**不属于本次 main 的最终代码或性能结果**。这不是判定 RAS 本身价值的严格 A/B 实验，本次不对 RAS 收益另作结论。

### 最终性能、验证与复现

最终源码、单元测试、整机回归程序、仿真器及生成 RTL 忽略行末空白后已逐文件与 `32a01c6` 比对一致，因此使用上一节对应这份代码的已完成验证记录：

- 官方六个 `perf_*`，`LATENCY=10`：median 0.4952、multiply 1.4396、qsort 0.5136、rsort 0.4233、towers 0.6587、vvadd 0.4004；GEOMEAN **0.58691037**。相对同配置 `9cd47fc` 的 0.56101716 提升 **4.62%**。
- CPU-Simulator 的 19 个既有正确性用例只排除 `pi`、`qsort`，17/17 通过；不增加或替换这些 benchmark。
- `CommitterTests`、`ModuleTests` 通过；普通、默认 4 项和 8 项 AXI 背压回归各通过 21/21 程序、6,635 项检查；单 outstanding 从机通过 1,615 项定向检查。
- 最终 RTL SHA-256：`736f58211e643c991b8b30dceb821a86741da00fd750768079ce6a55bddf84fa`。舍弃 RAS 后重新核对此哈希，与上述验证使用的 RTL 相同。
- 未做面积综合或时序分析，IPC 仍未达到 1；恢复判断与 rename 重建的组合路径需要后续评估。

从仓库根目录复现（环境与完整命令见 `docs/LOCAL_TESTING.md`）：

```bash
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate
make build APPIMAGE= VERILATOR=verilator BUILD=build/local JOBS=2
make perf APPIMAGE= SIM=build/local/sim MAX_CYCLES=100000000 LATENCY=10
python3 tests/regression.py --sim build/local/sim
```

## 2026-12-10：验证并保存 load 重叠与逻辑精简版本

2026-12-10：在 `codex/ipc-verified-20261210` 保存正确性验证后的局部优化；父提交为 `32831f3`，不合并 main。D-cache 保留 4 KiB，I-cache 总计 16 KiB。当前几何平均 IPC 为 **0.76494971**，相对 main 已记录基线 0.58691037 提升 **30.34%**。IPC 尚未达到 1，**尚未确认整机面积不超过 36,000 µm²**。

12 月 7 日未推送的工作区版本已被环境维护清理。本次从原基线恢复修改，并重新运行下面的验证；没有把旧测试记录当作恢复版本的通过依据。没有恢复 RAS，没有新增模块或跟踪文件，没有改变 issueWidth、ALU/RS/ROB 数量及 Cache 容量。

### 修改和行为

1. `Executer.scala`：LSU 在返回一个 load 的同时生成下一个独立 load 的地址。表满时可复用当拍完成的 slot；完全由 store 转发的 load 若遇到返回端口占用，则留在带 `load_local` 标记的表项中，之后只广播一次。外部返回优先于本地结果。
2. 复用原 RS 的 store 地址冲突检查，允许 load 越过地址已知且不重叠、数据未就绪的较老 store。只为 store 离开 RS 到寄存 CDB 更新 ROB 的一拍增加屏障；不再建立重复的 ROB×RS 地址匹配网络。这一拍保守阻塞包含地址不重叠的情况。
3. ALU/BRU 不生成 LSU 专用地址冲突网络；先旋转就绪位、选出最早就绪位置，再读取一次完整 RS 数据。保留原选择顺序、同拍 CDB 唤醒和队列压缩规则。
4. `CPU.scala`：空闲返回端口可直接接收 AXI R；否则在 replay 开始时提前返回。Cache 命中完成优先，其次 replay，最后 AXI R。`load_returned` 防止重复广播；CPU 仍保留 miss 表项直至 replay 安装完成，避免 LSU 提前复用 slot 覆盖待安装数据。
5. `Cache.scala`：发现 miss 的当拍发出请求；已转交 CPU 跟踪的 load miss 在取消等待状态时可接收下一次查询。dirty victim 不能被取消。
6. dirty victim 被现有 AXI 写保持寄存器接收后即可释放 Cache；AW/W/B 继续由原写状态机处理。对该字地址的后续读在 B 返回前阻塞，防止读到旧内存。MMIO 的退休条件保持等待 B。
7. `Issuer.scala`：将已解析 JALR 的最后目标写入现有 BTB；下一条实际 PC 仍须匹配解析后的目标，陈旧预测不能绕过该检查。没有 RAS。
8. `Predictor.scala`：PHT、Gshare、选择计数器及临时值使用 2 位，保持 0–3 饱和更新。
9. `Generate.scala`：增加可选 `--area`，将展开数组的等价表达形式写入 `build/area-input`，默认仿真/提交 RTL 路径不变。该选项用于后续降低综合中间表达式的内存压力，不代表面积达标。

### 当前性能

候选版本于本次重新实测，`LATENCY=10`、`MAX_CYCLES=100000000`，使用原测试输出与 `metrics.json` 指令数。基线数字来自父提交已保存的测试记录，本次未重跑基线。

| 用例 | 基线 cycles | 当前 cycles | 当前 IPC |
| --- | ---: | ---: | ---: |
| perf_median | 14057 | 11660 | 0.5970 |
| perf_multiply | 15089 | 14072 | 1.5436 |
| perf_qsort | 272399 | 218979 | 0.6389 |
| perf_rsort | 462370 | 306161 | 0.6393 |
| perf_towers | 8013 | 6789 | 0.7774 |
| perf_vvadd | 11299 | 6607 | 0.6847 |

几何平均 IPC：**0.76494971**。资源容量未扩张；本版本是可继续迭代的正确性/性能检查点。

### 验证

- 既有正确性用例：17/17 通过，沿用原范围，排除 `correctness_pi`、`correctness_qsort`；六项官方 `perf_*` 输出全部正确。
- 普通整机回归：21 个程序、6,657 项寄存器/内存检查通过。
- 独立随机 AXI 背压：21 个程序、6,657 项检查通过；`AXI_READ_DEPTH=1` 的 1,637 项定向检查通过。
- `ModuleTests`：224 组加减/比较、448 个连续乘法请求、448 个连续除法请求、40 轮 RS 回绕/唤醒及 MDU squash 检查通过。
- `LsuTests`：满槽位同拍返回/分配、外部返回与完全转发结果冲突、已知不重叠/重叠/未知 store 地址、store CDB/ROB 间隙、squash/drain 通过。
- `Generate --area` 生成的展开数组版本另行构建，通过 1,637 项定向检查；这不是完整形式等价检查，也不是面积综合通过。
- 最后重新生成默认 RTL，SHA-256 与已测试版本一致：`da4428473dc449398900dd6148bb5624edafb59631a49cf74d98c1e4beada659`。

工具：Scala 2.13.12、Chisel 6.4.0、firtool 1.62.0、Verilator 5.032；测试执行真实 RTL。修改后的定向程序新增脏 victim 重读/部分字节更新，以及同一 JALR PC 交替目标。

### 面积预算

上限按用户最新要求为 **36,000 µm²**。保持 D-cache 4 KiB，尚不能据此推断总面积达标。

按课程 FakeRAM 的 `0.0419904 µm²/bit` 计算，以下只包含 data+tag SRAM：

| 配置 | SRAM 面积估计（µm²） |
| --- | ---: |
| 当前四个 I-cache bank，总数据容量 16 KiB | 8943.6193 |
| D-cache 4 KiB（当前） | 2321.9012 |
| D-cache 8 KiB（未采用） | 4557.8060 |
| D-cache 16 KiB（未采用） | 8943.6193 |

当前 SRAM 小计约 11,265.5204 µm²；其余还包括元数据触发器、选择器、ROB/RS、预测器及全部组合逻辑。本次没有完整整机综合或时序结果，总面积字段保持未知，不把 8/16 KiB 对照写成已满足预算的方案。

### 复现

```bash
git switch codex/ipc-verified-20261210
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate
make build APPIMAGE= VERILATOR=verilator BUILD=build/verified JOBS=2
python3 tests/regression.py --sim build/verified/sim
python3 scripts/testcase.py --kind perf --sim build/verified/sim --latency 10 --max-cycles 100000000
python3 tests/build_stress.py --out build/stress-verified --jobs 2
python3 tests/regression.py --sim build/stress-verified/sim --stress
AXI_READ_DEPTH=1 python3 tests/regression.py --sim build/stress-verified/sim --stress --seeds 0
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.LsuTests
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.ModuleTests
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate -- --area
```

既有 17 项正确性用例使用 `scripts.testcase.correctness`，筛选 `testcases/correctness_*` 后排除 `correctness_pi`、`correctness_qsort`，参数同上。Verilator 5.032 与 Chiseltest 6.0.0 的模块测试使用 `MAKEFLAGS='VK_PCH_I_FAST= VK_PCH_I_SLOW='` 避开预编译头兼容问题。


## 2026-12-11：CDB 同拍退休与 AXI 写回流水

2026-12-11：在 `codex/ipc-20261211` 保存 CDB 同拍退休旁路和 4 项 AXI 写回队列，基于 `2a5e1d1`。本次重测基线与候选，六项官方性能几何平均 IPC **0.76494971 → 0.83070833（+8.60%）**。D-cache 仍为 4 KiB，I-cache 总计 16 KiB，未引入 RAS 或新模块。IPC 尚未达到 1；整机面积 ≤36,000 µm² 和时序仍未验证。

### 修改与约束

- `Committer.scala`：把原有 CDB 写回 mux 的结果命名为 `completed`，ROB 的就绪前缀直接用该结果退休，省去等待 ready 寄存器更新的一拍。新入队项仍需先进入 ROB 寄存器；`out_robs` 保持寄存状态，沿用 LSU 对 store CDB/ROB 间隙的处理。多提交的 store/分支边界、x0、halt、清空和已恢复标记均保留。新增同时全宽 CDB 完成/入队测试，调整原有测试的退休采样时刻。
- `CPU.scala`：在原模块内把一份写事务寄存器扩为 4 项 FIFO。head 等待最老 B，send 指向下一笔 AW/W，tail 入队；两组计数分别记录全部未完成项和未完成 AW/W 的项。AW/W 可独立握手，只有二者都完成才前移 send，B 按顺序释放 head；支持同拍 push/send/pop 和回绕。
- Cache 把脏 victim 交给 FIFO 即可继续；所有已分配且尚未收到 B 的队列项都参与同字读互锁，包含尚未发送 AW/W 的项。当前正在交接的 victim 也参与互锁。队列不随分支恢复清空，已提交写必须继续完成。
- MMIO exit 只入队一次，仍等 store buffer、load 等旧工作结束；只在它自己的 B 响应完成后 ACK/halt。此前排队的写因 B 顺序约束先行完成。
- `scripts/sim.cpp` 的 `CPU_STATS` 仅从仿真内部状态采样，输出到 stderr，不修改 CPU 端口、输入、评分和正常 stdout。字段按默认 16 项 ROB、4 个 LSU slot 解释。`rob_unready` 检查寄存的 ready，可能包含同拍由 CDB 旁路退休的项，不能直接视为该拍退休停顿；`issued` 包含错误路径。全部统计可重叠，不是互斥停顿分类。
- `tests/axi_stress.cpp` 支持 `AXI_WRITE_DEPTH=1..16`、`AXI_B_DELAY=1..10000`，以及设 `AXI_WRITE_ON_B` 后直到 B 握手才让写入对后续读可见。默认行为仍在 AW/W 配对时写内存；AW/W 独立随机背压和停顿稳定性检查保留。`tests/regression.py` 增加 24 个同组冲突脏字写入并反向重读，覆盖队列排空与读写冲突。

没有扩大 cache、ROB、RS 或改动算术单元，没有新源码文件或 RAS。退休旁路会延长 CDB 到提交/重命名的组合路径，实际频率收益需时序分析。

### 性能与对照

本次重新构建/运行父提交 `2a5e1d1` 的默认 RTL 基线，并分别测试两项优化、组合和预测器实验。官方 testcase 子模块固定为 `29f980727f7d99a1842a58f34091c7579ba3fe85`；程序、预期答案和动态指令计数未修改。全部采用 LATENCY=10、MAX_CYCLES=100000000。

| 用例 | 基线 cycles | 当前 cycles | 当前 IPC |
| --- | ---: | ---: | ---: |
| perf_median | 11660 | 11489 | 0.6059 |
| perf_multiply | 14072 | 13867 | 1.5665 |
| perf_qsort | 218979 | 193161 | 0.7243 |
| perf_rsort | 306161 | 229746 | 0.8519 |
| perf_towers | 6789 | 6640 | 0.7949 |
| perf_vvadd | 6607 | 6408 | 0.7060 |

| 配置 | 几何平均 IPC |
| --- | ---: |
| 本次重测基线 | 0.76494971 |
| 仅退休旁路 | 0.78152953 |
| 仅四项写回队列 | 0.81055552 |
| 两项合并，最终保留 | 0.83070833 |
| 合并后换 12-bit gshare | 0.79192954 |

gshare 实验使用原有 4096 个 2-bit 计数器，删除局部历史/chooser 表，保留 BTB。初版展开遇到 Verilator 内部错误，改用 64×64 组织后可构建并通过定向及六项性能输出，但六项 cycles 均比组合版更差，因此恢复原 hybrid predictor。它没有进入完整正确性回归，也没有进入最终源码。

从基线到组合，`rsort` 的 `rob_full` 从 213,366 到 137,182，`replay_wait` 从 48,050 到 26,437，`store_busy` 从 69,523 到 34,028，`write_busy` 从 155,376 到 91,035；`load_wait` 仍有 111,815。`qsort` 方向误预测仍为 10,742/37,664。下一步值得分别测试 pending writeback 到 load 的转发、replay 端口占用和方向预测；这些尚未实现，不能预先计入收益。

### 验证

- 既有 correctness：17/17，继续排除 `correctness_pi`、`correctness_qsort`；所有六项 `perf_*` 输出正确。`correctness_tak` 为 1,149,947 周期，高于默认 100 万，使用上述 1 亿上限。
- 普通整机回归：21 个程序、6,681 项检查。
- 独立随机 AXI 背压：写响应深度 1 和 4 各通过 21 个程序、6,681 项检查。
- 长延迟 B：写响应深度 4、B 基础延迟 1000，各通过立即写入和 B 握手才写入两种内存可见性，共两组 21 个程序、6,681 项检查。
- 单读请求从机 `AXI_READ_DEPTH=1`：1,661 项定向检查通过。
- 额外 AXI seed `20261211`、写深度 4、B 延迟 1000、延迟写入：1,661 项通过，实际观察到 `max_outstanding_writes=4`、`max_outstanding_reads=4`，独立 AW/W 握手 138 次。没有仅根据 depth 参数推断覆盖。
- `CommitterTests`：全宽退休和同拍 CDB 完成/入队、40 轮回绕、CDB 缺口、store ACK/背压、分支顺序/恢复、halt/x0 通过。本轮未重新运行未修改的算术/LSU 独立单元测试，以整机回归覆盖交互。
- 最后恢复原预测器并重新生成默认 RTL，其 SHA-256 与全部组合版测试使用的 RTL 一致：`fdbc78d3ddce3189b16f293d26dab53ba252bdfbbce8acdb8eab7cf2d58d704a`。未在本轮验证 scalar area 输入。

Scala 2.13.12、Chisel 6.4.0、firtool 1.62.0、Verilator 5.032。详细原始计数、单项 IPC、对照和验证范围保存在 `measurements/ipc.json` 的 `local_optimization_2026_12_11`。

### 面积边界

预算仍为 36,000 µm²。D-cache 4 KiB 和 I-cache 总 16 KiB 不变，已有 FakeRAM data+tag SRAM 模型小计仍约 11,265.52 µm²。写通道声明状态由 73 bit 增至 291 bit，净增 218 bit；这只是源码寄存状态差，不包含地址比较、选择器、控制逻辑和综合优化。退休旁路没有新增寄存状态，但可能改变组合逻辑与时序。没有完整综合结果，不能将这些局部量折算成已验证的整机面积或宣称通过预算。

### 复现本检查点

```bash
git switch codex/ipc-20261211
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate
make build APPIMAGE= VERILATOR=verilator BUILD=build/local JOBS=2
python3 scripts/testcase.py --kind perf --sim build/local/sim --latency 10 --max-cycles 100000000
python3 tests/regression.py --sim build/local/sim
MAKEFLAGS='VK_PCH_I_FAST= VK_PCH_I_SLOW=' scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.CommitterTests
python3 tests/build_stress.py --verilator verilator --out build/stress-local --jobs 2
python3 tests/regression.py --sim build/stress-local/sim --stress
AXI_WRITE_DEPTH=4 AXI_B_DELAY=1000 AXI_WRITE_ON_B=1 python3 tests/regression.py --sim build/stress-local/sim --stress
AXI_READ_DEPTH=1 python3 tests/regression.py --sim build/stress-local/sim --stress --seeds 0
```

官方 17 项正确性和 `CPU_STATS` 原始日志打印命令见 `docs/LOCAL_TESTING.md`。面积/时序命令保留，尚无完成结果。


## 2026-12-11 第二轮：D-cache 仲裁提前启动 load

2026-12-11 第二轮：基于 `070bc73`，在 `codex/ipc-20261211-next` 保存 D-cache 仲裁调整。六项官方性能几何平均 IPC **0.83070833 → 0.87541023（+5.38%）**。只在现有 `CPU.scala` 修改仲裁条件，未新增寄存状态，D-cache 仍为 4 KiB。IPC 尚未达到 1；整机面积是否 ≤36,000 µm² 及实际时序仍未验证。

### 最终改动

原顺序为 ready replay → committed store → 新 load。只要 store buffer 非空，即使旧 store 已可通过 LSU 的按字节转发供后续 load 使用，新 load 也必须先等后台 Cache store 查询/写入。这样会延后 load 的 Cache 命中结果和 miss 的 AXI 请求发起。

本轮只修改 `CPU.scala` 的 store 分支条件：有等待中的 load 且 store buffer 未满时先接收 load；没有等待的 load，或 store buffer 已满时，仍先处理可执行的 store。ready replay 保持最高优先，full store buffer 的排空优先权保留，以释放退休端的空间。现有 LSU 的未知 store 地址阻挡、ROB/committed-buffer 字节转发、replay 合并、load slot 生命周期和分支恢复均未改动。

没有新增文件、模块、寄存状态或队列项，没有改变 Cache/ROB/RS/预测器容量。最终源码仅包含这一处条件修改和解释注释，另同步生成 RTL；实验实现全部撤回。

### 性能与实验对照

候选是本轮实测；基线使用前一检查点 `070bc73` 的已验证结果，并复核保存的 `build/combined/sim` SHA-256 与其记录一致。本轮没有额外重跑基线六项。相同官方程序、预期输出、动态指令计数和 testcase 子模块 `29f980727f7d99a1842a58f34091c7579ba3fe85`，LATENCY=10、MAX_CYCLES=100000000。

| 用例 | 070bc73 cycles | 当前 cycles | 当前 IPC |
| --- | ---: | ---: | ---: |
| perf_median | 11489 | 11572 | 0.6015 |
| perf_multiply | 13867 | 13867 | 1.5665 |
| perf_qsort | 193161 | 187008 | 0.7481 |
| perf_rsort | 229746 | 205801 | 0.9510 |
| perf_towers | 6640 | 6108 | 0.8641 |
| perf_vvadd | 6408 | 5823 | 0.7769 |

几何平均提升 5.3812%。`median` 周期增加约 0.72%，`multiply` 不变，其余四项改善；不是全部 benchmark 都单调改善。

| 实验（均基于 070bc73） | 几何平均 IPC | 结论 |
| --- | ---: | --- |
| 写回队列最新同字数据转发给 Cache miss | 0.83077102 | 仅 +0.0075%，不保留额外数据选择逻辑 |
| 取指提前占用现有缓冲、按预测组长度等待 | 0.83126814 | 仅 +0.0674%，撤回 |
| PBIT=6、KBIT=6，保持 4096 个 PHT 计数器 | 0.82405817 | 回退，恢复原配置 |
| PBIT=7、KBIT=5，保持 4096 个 PHT 计数器 | 0.83035450 | 回退，恢复原配置 |
| 有空余 store buffer 容量时 load 优先 | 0.87541023 | 最终保留 |
| 无论 store buffer 是否满都 load 优先 | 0.87764919 | 仅比保留策略再高约 0.26%，保留满队列时的 store 排空优先权 |

以上实验均通过定向程序和六项性能输出；只有最终保留策略进行了本轮完整 17 项正确性和随机 AXI 回归。不要将其他实验的性能记录解释为完整功能验证。

可选 `CPU_STATS` 观察中，`rsort` 的 `rob_full` 从 137,182 降到 112,451，`issue_blocked` 从 137,197 降到 112,466；`store_busy` 为 34,038，几乎未变。这支持收益主要来自读写调度重叠和降低 ROB 背压，而不是减少 store 工作量。`replay_wait` 从 26,437 增至 29,281，不能把所有观察计数都解释为同时下降。`qsort` 的方向误预测从 10,742 增至 10,864，但总周期仍下降；这些计数可重叠，不是互斥的停顿归因。

### 验证与边界

- 既定 correctness 17/17 通过，仍排除 `correctness_pi`、`correctness_qsort`；六项 `perf_*` 输出通过。`correctness_tak` 从 1,149,947 降到 964,820 周期。
- 普通整机、默认独立随机 AXI 背压、`AXI_WRITE_DEPTH=4 AXI_B_DELAY=1000 AXI_WRITE_ON_B=1` 三组回归各通过 21 个程序、6,681 项寄存器/内存检查。
- `AXI_READ_DEPTH=1` 从机通过 1,661 项定向检查。
- 额外总线 seed `20261212`，长 B 延迟且在 B 握手才写入内存：1,661 项通过，实际 `max_outstanding_writes=4`、`max_outstanding_reads=4`。
- 本轮没有重跑未修改的 Committer/算术/LSU 独立模块测试，没有验证 scalar area 输入。交互由上述整机回归覆盖。
- 最后恢复 Config、Predictor 和仿真器源码，只保留仲裁条件；重新生成的默认 RTL 与测试用 RTL SHA-256 完全一致：`90f310d011105d0eecd9a66fd99ae2cb9a7e32e0991d6b742f653dc50f3cc302`。`git diff --check` 通过。

工具继续为 Scala 2.13.12、Chisel 6.4.0、firtool 1.62.0、Verilator 5.032。详细数据见 `measurements/ipc.json` 的 `load_arbitration_2026_12_11`；复现使用 `docs/LOCAL_TESTING.md` 中的 `codex/ipc-20261211-next` 分支及相同命令。

总面积和时序仍无新的完整结果。新增寄存状态为 0 bit，Cache data+tag SRAM 的既有模型小计仍约 11,265.52 µm²；组合仲裁逻辑仍可能影响映射面积和关键路径。未据此宣称满足 36,000 µm²，也未把 IPC 增益当作实际频率下的吞吐量增益。下一步仍应针对 load 等待和分支误预测测量具体改动，避免重复保留本轮已证明收益很小的转发或取指方案。

## 2026-12-12 四槽流式预取和流水线交接

2026-12-12，分支 `codex/ipc-prefetch-20261212`，基线 `39a0eac`。相同六项官方性能测试的几何平均 IPC 从 **0.87541 提高到 1.13614（+29.78%）**，六项用例的周期数都下降。D-cache 仍为 4 KiB，四个 I-cache bank 合计 16 KiB。整机面积上限为 36,000 µm²，尚无完整综合与时序结果。

基线与本版都使用同一测试集提交 `29f980727f7d99a1842a58f34091c7579ba3fe85`，LATENCY=10，MAX_CYCLES=100000000。基线已在本轮重跑。动态指令数来自原始 `metrics.json`，几何平均按每项 IPC 计算。

| 用例 | 动态指令 | 基线周期 | 本版周期 | 本版 IPC | IPC 增幅 |
| --- | ---: | ---: | ---: | ---: | ---: |
| perf_median | 6,961 | 11,572 | 6,916 | 1.0065 | +67.32% |
| perf_multiply | 21,722 | 13,867 | 10,771 | 2.0167 | +28.74% |
| perf_qsort | 139,900 | 187,008 | 145,927 | 0.9587 | +28.15% |
| perf_rsort | 195,719 | 205,801 | 169,533 | 1.1545 | +21.39% |
| perf_towers | 5,278 | 6,108 | 5,892 | 0.8958 | +3.67% |
| perf_vvadd | 4,524 | 5,823 | 4,233 | 1.0687 | +37.56% |

### 实现

1. `CPU.scala` 的预取触发条件是普通 load 需要内存数据，或当前查询匹配已返回的预取字。候选地址是对齐字地址加 8 B，超过 256 MiB RAM 上界就放弃。普通命中且无预取匹配时不触发。每次只保留一个待发提示。D-cache 正式请求优先，其次为取指，最后才是提示。检查同字在途读、store buffer 和所有未收到 B 的写回项，避免重复读或越过写回。
2. 四个预取槽各保存一个字，使用读请求编号 9–12。原八项响应队列和四个 LSU load 槽不扩容。每个预取槽用四位掩码记录等待它的 load。仅当 Cache 未命中时才加入在途请求。返回当拍新加入的 load 也被唤醒。LSU 单返回口空闲时先交付一条，其余走既有 replay。预取本身不会写入 Cache 或提交结果。
3. Cache 命中优先。退休端给出的同字 store、D-cache 正在逐出的同字脏行都会使预取失效。失效禁止后续 load 加入，已接收的 AR 仍按序排空，已经加入的 load 保留关联。旧 store 的字节覆盖、错误路径 load 的丢弃仍由 LSU 处理。读地址口空闲且有现成队列空间时可以直接发 AR，遇到背压就锁存地址与请求编号。只有握手才写入响应队列。
4. `Decoder.scala` 直接把指令、PC 和预测信息送到原 Issuer 队列。重定向时 `Cache.scala` 可以取消原取指查询并同拍接收新 PC。仍丢弃旧取指响应，不打断写回。未改变 BTB 或方向预测器，也没有 RAS。
5. `Committer.scala` 输出本拍 CDB 更新后的 ROB 视图，LSU 可以直接转发刚完成的 store。发射可使用本拍退休腾出的空间，重用槽位时入队写入优先于清除旧 ready。`Executer.scala` 允许新 load 在地址产生当拍请求 D-cache，已排队请求优先。刚完成的槽位可能仍在 CPU 侧 replay，因此同拍复用它时不直送。

### 对照实验

| 方案 | 对照起点 | 几何平均 IPC |
| --- | --- | ---: |
| 原版 | 39a0eac | 0.87541 |
| 两槽，读地址预留后提示 +4 B | 原版 | 0.89302 |
| 两槽，预取同一 8 B 块的另一个字 | 原版 | 0.90902 |
| miss 交接时接下一次查询 | 上一行的两槽配对方案 | 0.90530 |
| 译码直接入队 | 两槽配对 | 0.92885 |
| 重定向当拍开始取指 | 两槽配对加直接译码 | 0.95665 |
| ROB 视图旁路和同拍释放 | 两槽配对 | 0.92243 |
| LSU 地址直送 | 两槽配对 | 0.91901 |
| 直接译码、重定向、ROB 组合 | 两槽配对 | 0.97547 |
| 上述组合再加 LSU 直送 | 组合 | 0.98756 |
| 增加 AR 直送 | 0.98756 版 | 1.00505 |
| 四槽，向前两个字并延续预取 | 0.98756 版 | 1.10853 |
| 两槽，向前两个字并延续预取 | 1.00505 版 | 1.05565 |
| 四槽，向前两个字并延续预取 | 1.00505 版 | **1.13614** |

撤回降低平均 IPC 的 miss 交接实验。最后两项仅有槽数不同，四槽多 137 位声明状态，IPC 高约 7.6%。每组独立生成 RTL，性能数据均核对输出。完整回归结论只针对最后一行。

### 验证

既定正确性用例 17/17 通过，按原范围排除 `correctness_pi` 和 `correctness_qsort`。六项性能测试均检查输出，包含 `perf_qsort`。普通回归、随机 AXI 背压、长延迟 B 且写入推迟至 B 握手三组各通过 21 个程序、6,786 项检查。单读请求从机通过 1,766 项定向检查。`CommitterTests`、`LsuTests` 通过。

- `correctness_tak` 从 964,820 降至 837,775 周期。新增 105 项定向检查，覆盖两条读流、不同宽度 load 共用返回、字节 store、脏行替换和 RAM 末端。
- 额外定向测试都推迟到 B 握手才使写入可见。seed 20261213 实测 4 笔读和 4 笔写同时在途的各自峰值，另观察到一次返回供多个 load 使用、7 次已返回预取失效和 2 次在途预取失效。seed 20261215 实测读队列达到 8 笔，seed 20261214 在单读单写限制下通过。
- 模块测试新增 ROB 满载回绕、退休项和新写入重叠、store 完成旁路、LSU 立即握手及背压场景。用于模块测试的对应源码和测试与本次提交一致。
- 从最终 Chisel 再次生成 RTL，SHA-256 与实测文件均为 `662b53750107f48f03555972e6d5086265d76819e79b4a49917c9227589cc639`。工具为 Scala 2.13.12、Chisel 6.4.0、firtool 1.62.0、Verilator 5.032。复现见 [本地测试](../docs/LOCAL_TESTING.md)。详细周期、RTL 摘要及计数见 [ipc.json](measurements/ipc.json) 的 `stream_prefetch_2026_12_12`。

`CPU_STATS` 中 `rsort` 的 load 等待由 106,864 降到 83,014 拍，发射阻塞由 112,466 降到 84,512 拍。ROB 满载观察值反而增至 168,138，因为满载时也能使用本拍退休的槽位。`qsort` 的方向误预测从 10,864 增到 11,003，但周期减少 41,081。观察值互相重叠，不能直接相加或作为各优化的独立贡献。

### 面积和时序

预取四槽共新增 305 位声明状态，包含每槽 30 位字地址、32 位数据、4 位等待掩码、valid 和 busy，另有 2 位替换指针、30 位提示地址和 1 位提示有效位。去掉译码寄存的指令、PC、预测元数据和计数共 416 位，按声明净减少 111 位。Cache 的 data 和 tag SRAM 既有模型合计约 11,265.52 µm²。以上统计没有计入新增组合逻辑和工艺映射，无法据此确认总面积。重定向查询、组合译码、退休反馈、LSU 及 AR 直送可能拉长关键路径，IPC 增幅不能直接当作实际吞吐增幅。未运行完整面积和时序综合。

## 2026-12-13 面积优化

基于 `cdac9c2`，独立分支 `codex/area-20261213`。

扁平化诊断映射（省略 ABC 的 `&dch -f`）的总面积为 **22,449.81 µm²**，比 36,000 µm² 上限低 **13,550.19 µm²（37.64%）**。默认 `opt` 尚未完成，达标结论待复核。

| 映射组成 | 面积 µm² |
| --- | ---: |
| 组合逻辑 | 14,852.75 |
| 时序逻辑 | 4,673.18 |
| FakeRAM 数据与标签 | 2,923.88 |
| 合计 | 22,449.81 |

Yosys 0.63（`70a11c6bf`，通过 Pyosys 调用）、配套 ABC、五个 ASAP7 RVT TT Liberty 库，ABC 目标周期 2 ns。映射后有 200,627 个标准单元和 100 个存储宏。重读网表通过 `check -assert -mapped`，按实例求和与 `stat -json` 一致。通过 `tests/measure_area.py --mode flat-nodch` 完整复跑，两次面积均为 22,449.81 µm²。面积采用标准单元和存储宏之和，未计入布局布线开销，未运行 OpenSTA。

诊断模式 `flat-nodch` 复跑时，Yosys 执行综合脚本约 360 秒，主进程峰值 RSS 约 2.73 GiB。该内存数值不含 ABC 子进程，不能直接作为 Docker 的内存配额。

### 分模块诊断

以下两列均使用标量 RTL、相同的 ASAP7 RVT TT 库和对应容量的 FakeRAM。将直接子模块声明为仅有端口的黑盒，分别执行 `synth -noabc -flatten`、`dfflibmap` 和 `abc -fast -D 2000`，按实际实例数加权汇总每个模块的直接面积。原版 LSU 的 295 个 `$shiftx` 分批执行 `techmap`，每批最多 28 个，用 `opt_clean` 清除无用单元以控制峰值内存。两列都计入 100 个 FakeRAM 实例。

| 单元 | 原版 µm² | 面积版 µm² | 减少 µm² |
| --- | ---: | ---: | ---: |
| ALU 与各自的保留站 | 21,718.92 | 2,140.49 | 19,578.43 |
| 四个 I-cache bank 和 D-cache | 24,610.58 | 5,723.00 | 18,887.58 |
| LSU 与保留站 | 14,963.95 | 2,134.73 | 12,829.22 |
| 分支预测器 | 13,395.11 | 3,664.70 | 9,730.41 |
| 发射与重命名 | 12,401.91 | 6,227.47 | 6,174.44 |
| 分支执行单元与保留站 | 4,534.03 | 540.26 | 3,993.77 |
| CPU 顶层与控制逻辑 | 8,473.84 | 4,761.76 | 3,712.08 |
| 除法器及内部减法器 | 2,457.60 | 107.21 | 2,350.40 |
| ROB 与提交逻辑 | 5,905.86 | 4,045.38 | 1,860.48 |
| 乘法器、加法器与译码器 | 878.31 | 878.31 | 0.00 |
| 合计 | 109,340.12 | 30,223.31 | 79,116.81 |

分模块合计下降 **72.36%**。快速映射保留了模块边界，部分端口、无效位及重复逻辑在扁平化后可以消除。这组数据只用于判断各项改动的贡献。原版整机综合在约 9.7 GiB 环境中收到 SIGKILL，没有可用于计算默认整机降幅的基线。

缓存的数据和标签宏合计占用 11,265.52 → 2,923.88 µm²，上表缓存面积已包含这些存储宏。新版含 80 个 64×8 数据宏、16 个 64×22 的 I-cache 标签宏和 4 个 64×24 的 D-cache 标签宏。

### 硬件改动

- 保留四发射、四提交、16 项 ROB、4 个 load 槽、4 项 store buffer 和四槽预取。ALU 从 4 个减至 2 个，每个执行队列的保留站从 16 项减至 4 项，发射缓冲区从 16 项减至 8 项。环形队列保留一个空位，指针宽度从配置导出。
- 每个缓存 bank 从 256 组改成 64 组，仍为四路组相联，每行 4 字节。I-cache 合计 4 KiB，D-cache 1 KiB。每组以 3 位树形 PLRU 代替 8 位年龄计数，先填无效路，脏行仍须写回。
- 局部模式表 PHT 从 4,096 项降至 512 项。局部历史表、Gshare 表和选择器各从 256 项降至 64 项，BTB 从 64 项降至 32 项。
- 仅对实际发射的指令分配连续的 6 位标签。指令标签低 4 位与 ROB 槽号同步。发射时索引含当拍 CDB 旁路的 ROB，检查完整标签和 ready。依赖字段为 7 位有符号数，保留 -1 表示操作数就绪。重定向后从保留分支的后一个标签继续分配。活跃窗口小于 32，比较模 64 差值的最高位即可确定新旧。
- LSU 在每个物理槽计算一次地址差，逐字节生成命中掩码。每个字节先看回绕后的前段，再看后段，在段内选最大匹配下标。只允许早于 load 且已就绪的 store 转发，ROB 中较新的值优先于已提交写缓冲区。这样避免搬移整条 ROB 的宽数据。
- 共享除法器改为 32 次迭代的恢复余数除法，复用一套减法逻辑。最后一次迭代可同时接受下一个请求。独立除法的吞吐降低。原版的分模块直接面积为 1,846.41 µm²，另外 32 个减法器合计 611.19 µm²，表中已合并计算。

### 验证

- 测试集 `29f980727f7d99a1842a58f34091c7579ba3fe85`。正确性 17/17，沿用原范围，排除 `correctness_pi` 和 `correctness_qsort`。`correctness_tak` 为 994,852 周期。六个性能用例均核对答案，包含 `perf_qsort`。几何平均 IPC 为 0.96904，对比父版本记录 1.13614 下降 14.71%。本轮没有重测父版本 IPC。
- 普通回归、独立 AXI 背压和延迟到 B 握手才写入三组各通过 21 个程序、6,786 项检查。单读在途定向回归通过 1,766 项检查。单读在途叠加延迟 B 和推迟写入的 256 个随机程序加 1 个定向程序，共 66,022 项检查通过。
- `ModuleTests`、`CommitterTests`、`LsuTests` 均通过。覆盖标签 63 到 0 时的错误路径清除、保留站与 ROB 回绕、36 组不同地址差与写宽度的逐字节转发、448 个除法与取余结果、持续请求和中途清除。
- Scala 2.13.12、Chisel 6.4.0、firtool 1.62.0、sv2v 0.0.13、Verilator 5.032。通过 `Generate -- --synth` 再生成的 RTL 与仿真和综合输入逐字节相等，SHA-256 为 `b15d110c6c71f563de92b5bf626a8a01637248a7f4b0d79ea15577de208f2556`。命令见[本地复现](../docs/LOCAL_TESTING.md)。

## 2026-12-14 联合验证

基于 `e5bdaa5`，保留四发射、四提交、16 项 ROB、每个执行队列 4 个物理槽位与 6 位标签。三项要求分别为 IPC 大于 1.1、总面积小于 36,000 µm²、估计主频大于 500 MHz。

- 取指缓存保持 4 KiB，数据缓存独立配置为 256 组、4 路、每行 4 字节，共 4 KiB。ALU 增至四个，发射缓冲恢复为 16 项，分支预测表增至 1,024 项。
- 原面积版的诊断网表显示，提交队头最低位的扇出为 2,857。现在额外寄存独热队头，按提交位置旋转选择位来读 ROB，二进制指针继续参与占用量计算。两者使用同一提交数量推进并在全清时一起复位。
- 分支恢复时按物理槽位和相对年龄筛除已退休或被清空的条目。指针回绕后优先选择低下标区间的最新生产者，避免旋转整份 ROB。
- 发射端重定向时清空旧队列，按各槽指令自身的 PC 计算顺序和跳转目标。只有匹配期望 PC 的连续前缀可以发射。组内依赖由前面各槽的写寄存器号并行判断，同一目的寄存器取最近的写入者。
- 将发射队列的读选择也改成独热寄存器。每条 ALU 指令按发射位置轮转分配，目标队列满时暂停该指令和后续指令。LSU 和 BRU 按本组较早请求的数量分配端口。
- 发射读取原始寄存器和带旁路的 ROB。生产者在本拍退休时仍可通过完整标签读到结果，去掉了退休端到整个寄存器文件的第二组组合旁路。
- 每个存活标签只能由一个执行单元完成。提交端用这条不变量并行选取一组 CDB 数据，仍检查 ROB 槽位有效且尚未完成。
- 将预测表按 PC 读成一行，再由三位局部历史选择方向。BTB 的标签、目标和类型共用一组独热选择位。缓存的有效位、脏位和替换状态共用同一组译码，数据和标签 SRAM 的读写时序不变。
- 发射队列先取输入数量和剩余空间的较小值，再对每个槽位写一次。上一版最慢路径从发射队头独热位到指令缓冲区的第二个源操作数，路径上有一个扇出达 1,619 的控制信号。
- 预测表按每四行一组独立读出饱和计数器并计算更新值。每拍仍只有命中的一个计数器写入。

六项性能用例的几何平均 IPC 为 **1.12323**，扁平化诊断映射 `flat-nf` 的总面积为 **30,620.27 µm²**，OpenSTA 估计最高频率为 **44.32 MHz**。**尚未同时达标。** 本次诊断在扁平化和触发器映射后直接运行 ABC 的 `strash` 和 `&nf -D 2000`。面积与时序仅适用于这份诊断网表，课程默认 `opt` 尚未完成 ABC 的 `&dch -f`，因此还没有正式面积和主频。

既定 17 个正确性用例和 6 个性能用例均通过输出比对。正确性集合按既有约定排除 `correctness_pi` 和 `correctness_qsort`，性能集合包含 `perf_qsort`。 `ModuleTests`、`CommitterTests`、`LsuTests` 均通过。附加的寄存器和内存核对覆盖常规 6,786 项、AXI 背压 6,786 项、延迟写响应 6,786 项、单读请求 1,766 项、混合压力 66,022 项。详细结果见 [PERFORMANCE.md](PERFORMANCE.md)。

## 2026-12-14 未采用的发射队列实验

在 `e27227e` 上试过空槽预写和独热操作数选择。环形队列模型穷举了 11,200 组合法指针、输入数量、发射数量和重定向组合，预写没有改变有效条目。整机 17 项正确性、六项性能和全部附加回归的逐项周期数也没有变化。

同一诊断流程下，面积下降约 710 µm²，主频也从 44.32 降至 42.54 MHz。保留版本的面积已经低于诊断门槛，因此只记录实验，源码和生成 RTL 保留 `e27227e`。详见[时序违例和实验记录](PERFORMANCE.md)。

## 2026-12-14 复核课程主频并调整流水

课程默认 `opt` 的综合后估算主频为 **403.31 MHz**，六项几何平均 IPC 为 **1.11795583**，含 100 个 SRAM 宏的总面积为 **29,014.08 µm²**。三项指标同时满足 300 MHz 阶段要求，主频仍低于最终的 500 MHz 门槛。

- LSU 只让操作数已就绪、没有排队请求且确定首字节必须访存的队头 load 直接查缓存。其他请求先进入已有的跟踪槽。低 8 位比较只用于保守阻塞，实际的转发按地址高位、块内偏移和字节掩码精确选择。
- 发射端重定向与预测器训练各经过一拍寄存。丢弃过期取指组，ROB 的误预测恢复仍优先。
- ROB 从已寄存的 BRU 结果与存活窗口中选出最老的未恢复误预测。分支训练数据只拼接一位误预测标志。LSU 用专门的 store 旁路，避开通用 CDB 多路选择。
- 四个发射槽各自计算后继 PC。JALR 在本组结束发射，下一拍核对预测目标。ROB 空位来自寄存的首尾指针，避免当拍提交数反馈到发射。各执行单元并行比较唤醒标签，LSU 对地址尚未就绪的旧 store 保守阻塞。
- 访存从已寄存的操作数生成地址。候选地址与队列选择并行计算，刚唤醒的队头 load 下一拍仍可直接查缓存。
- 将精确逐字节转发限制在队头，与保留站选择并行。只有在 ROB 和已提交的 store 队列都没有可转发的 store 时，非队头 load 才可绕过不重叠的旧请求。

新增 LSU 测试覆盖刚收到 CDB 地址的 load、低位相同的不同地址和跨块部分转发。另有一项测试让队头 load 等待唤醒、年轻 load 命中已提交 store，核对后者只转发一次且不产生内存请求。完整结果与旧口径的差异见 [PERFORMANCE.md](PERFORMANCE.md)。

## 2026-12-14 500 MHz 验证

同一份 RTL 在课程默认 `opt` 流程下的估算主频为 **540.37 MHz**，六项性能测试的几何平均 IPC 为 **1.11802941**，含 SRAM 总面积为 **28,520.43 µm²**。三项均达标。

- 取指时提前计算下一组 PC 和各个 I-cache bank 的地址，用握手信号控制实际请求。JALR 的 BTB 更新先寄存一拍。BRU 把恢复 PC 与分支结果一同寄存，重定向无需再从整个 ROB 中读取目标。
- 发射队列把最老指令固定在前四个槽位。各路并行准备源操作数、目标标签、后继 PC 和资源判断，只有连续满足条件的前缀能发射。同组内有多个写者时，读取最近的前序写者。
- 保留站按年龄紧凑排列。ROB 维护每个槽位的存活位。分支恢复时先选出仍在有效窗口内的最年轻写者，再去掉同拍退休的标签。乘法器先寄存仲裁结果，再算乘积，保持原有返回延迟。
- LSU 在选择请求前计算候选地址，先检查低位冲突，再按完整地址和掩码选择每个字节的最新值。缓存命中、重放和 AXI 返回并行判断可用性，按此顺序选择返回值。已提交的 store 进入缓冲区后，通过寄存信号使相应的预取数据失效。

一次中间改动允许仅凭 CDB 标签匹配就发起早期读取。LSU 交接测试发现，ROB 尚未给出有效地址时会过早放行。最终版本要求同时确认旁路后的就绪位和 CDB 标签，覆盖 12 位有符号偏移的两个端点和跨块转发。

在 2 ns 下复查同一份网表，最差建立裕量为 **+149.610 ps**，24,364 个终点均通过。时钟最小脉宽和最小周期检查也通过。最慢路径从 `cpu.cdbs_1_id[5]` 到 `cpu.committer.headOH[6]`，对应网表引脚 `_473977_/QN` 和 `_486486_/D`。

正确性用例按约定排除 `correctness_pi`、`correctness_qsort`，其余 **17/17** 通过。全部 **6/6** 性能用例通过，包括 `perf_qsort`。四组 Chisel 测试覆盖同组读写依赖、标签回绕、分支恢复、算术、保留站、LSU 转发和 ROB 退休。

普通、AXI 背压和延迟写入三组各通过 21 个程序、6,786 项检查。单读在途且延迟写入的组合通过 257 个程序、66,022 项检查。另用 8 个同组地址交错读写，覆盖窄写、脏行替换、分支错误路径上的 store 和不同的 AXI 响应延迟。普通模式通过 12 个程序、4,342 项检查，背压模式通过 24 个程序、8,698 项检查。附加程序仅用于检查功能。

RTL [0a8b2d9](https://github.com/suisdavid/CPU/commit/0a8b2d970e77dc16cf9d7ac9451468b816ee3102)，详细数据见 [PERFORMANCE.md](PERFORMANCE.md)。
