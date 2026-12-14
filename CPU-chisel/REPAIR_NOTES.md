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
