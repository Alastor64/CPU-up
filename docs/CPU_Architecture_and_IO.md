# RV32IM · 从一条指令看懂 CPU 的接线

**源码导读与端口索引**　[suisdavid/CPU · 优化版 0a8b2d9](https://github.com/suisdavid/CPU/tree/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel)　·　[main 快照 214aec0](https://github.com/suisdavid/CPU/tree/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel)

[版本区别](#versions) · [全局接线](#overview) · [取指](#front) · [发射与执行](#backend) · [Cache](#cache) · [总线读](#read) · [load](#load) · [store](#store) · [恢复](#recover) · [端口速查](#ports)

用法　从 `CPU.scala` 找信号的驱动者，再点开接收模块看它在什么条件下真正使用该值。文中场景按源码推演，采用自然对齐的 RV32IM 访问。示意拍次假设相关端口可用，省略其余流水级和等待拍，未运行波形仿真。

<a id="versions"></a>

## 0　先认版本

在 `Issuer` 看到单独的 `val btb_applied`，可以先按左列阅读。右列是 Code Walkthrough 中跑出 1.11803 IPC 的 RTL。下文数字和端口索引默认按右列。

| 问题 | main · 214aec0 | 优化版 · 0a8b2d9 |
|---|---|---|
| I / D 的数据容量 | 16 / 4 KiB。[main · Config.scala L46](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/Config.scala#L46) | 各 4 KiB。[Config.scala L61](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Config.scala#L61) |
| 方向预测与跳转 | 64 项 BTB，B、JAL 可提前跳，JALR 在 Issuer 重定向。[main · Issuer.scala L348](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/Issuer.scala#L348) | 32 项 BTB，还记录 JALR 最近一次解析出的目标。[CPU.scala L379](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L379) |
| 发射和保留站 | 环形发射缓冲，RS 16 个物理槽，Issuer 直接看 CDB。[main · CPU.scala L157](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L157) | 紧凑队列，RS 4 个物理槽，Issuer 看 completed。[CPU.scala L205](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L205) |
| 谁产生整机 flush | Committer 判断提前恢复。[main · CPU.scala L140](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L140) | BRU 给出寄存的误判、tag 和纠错 PC，Committer 并行截 ROB。[CPU.scala L181](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L181) |
| D-cache 争用 | replay、可写的已提交 store、新 load 依次优先。[main · CPU.scala L413](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L413) | replay 优先，写缓冲未满时倾向新读。[CPU.scala L474](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L474) |
| 普通 load miss 何时给 LSU 值 | 重放后等 D-cache 完成。[main · CPU.scala L399](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L399) | 可在 R 返回或 replay 启动时提前给值。[CPU.scala L554](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L554) |
| 外读与写回 | AR 先寄存，来源 0–8。脏字写回应答 B 后才释放 Cache。[main · CPU.scala L532](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L532) | AR 可直送，增设 4 个独立预取槽、4 项写回队列。[CPU.scala L639](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L639) |

<a id="overview"></a>

## 1　从 CPU.scala 读整机

Chisel 的 `Module(new ...)` 在展开时生成实际硬件实例。`for` 描述多份并行逻辑，`:=` 建立驱动关系。对同一信号的多次连接中，最后一条满足条件的连接优先。`Reg` 在时钟沿更新，因此同拍读到旧值。`Wire` 表示组合逻辑，可由本拍的输入直接生成输出。

例如 `CPU` 先把每个 Cache 的 `load_valid` 设为假，稍后分别由取指与 D 侧仲裁覆盖。硬件中只有最终选择出来的那个电平。见 [CPU.scala L251](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L251)、[CPU.scala L404](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L404)、[CPU.scala L479](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L479)。

```mermaid
flowchart TD
    F["取指 PC 与组控制"] --> I["4 个 I-cache bank"]
    F --> P["Predictor 与 BTB"]
    P -->|"目标与预测方向"| F
    I -->|"按 PC 重排"| D["Decoder"]
    D -->|"Op 与 PC"| Q["Issuer"]
    P -.->|"随组保存的预测信息"| Q
    Q -->|"RS 按目的单元分派"| X["4 个 ALU、LSU、BRU"]
    Q -->|"按序分配 ROB 项"| C["Committer 内的 ROB"]
    X -->|"6 路结果寄存"| B["CDB"]
    B -->|"唤醒"| X
    B -->|"完成"| C
    C -->|"退休写 value"| R["CPU.regs"]
    Q -->|"更新 prod"| R
    R --> Q
    C -->|"完成值与空间"| Q
```

图中省略访存、共享算术和恢复边。`StudentTop` 只实例化一个 CPU 并转接引脚，课程 Memory 写在仿真框架中。`CPU` 实例化五个 Cache、四个 ALU、LSU、BRU、Mult、Divider、Issuer、Decoder、Predictor 和 Committer。取指控制、通道仲裁、队列及寄存器文件直接位于 `CPU` 中。见 [StudentTop.scala L43](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L43)、[CPU.scala L57](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L57)、[CPU.scala L74](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L74)。

### 哪些名字只是数据格式

| 类型 | 在谁手里 | 最重要的字段 |
|---|---|---|
| [Op.scala L61](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Op.scala#L61) | Decoder → Issuer | 操作码与复用的 rd、r1、r2。流水线实际使用的 PC 另走 out_id。 |
| [Register.scala L17](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Register.scala#L17) | CPU.regs | value 是已退休的值，prod 是尚未退休的最新写者，−1 表示可读寄存器文件。 |
| [RS.scala L18](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/RS.scala#L18) | 执行单元内部 rss | v1/v2 存操作数，q1/q2 存等待的 tag，−1 表示已就绪。 |
| [ROB.scala L18](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/ROB.scala#L18) | Committer 内部 robs | id、ready、value、dest、type_。type_ 为 0 表示普通结果，正值表示 store 宽度，负值编码条件分支 PC 的按位取反。 |
| [CDB.scala L17](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CDB.scala#L17) | 六个执行单元各输出一份 | valid、id、dest、value。相同字段对不同指令有不同含义。 |

**四种编号不要混淆。** 设 `PC=0x108` 的 LW 获得 `tag=37`、`load slot=2`，它在 ROB 的物理槽是 `37 mod 16 = 5`。若要从外存读，CPU 把 `owner=4+2=6` 压入响应队列。R 回来依次找 owner 6、槽 2、原 tag 37，最后由 ROB 退休写 rd。若它合并到在途预取，返回时由预取 owner 和等待掩码寻找槽 2。

<a id="front"></a>

## 2　四个 I-cache 怎样一起取指

`Icache` 的四个实例分别负责地址低 4 位为 0、4、8、12 的指令。取指 lane 是程序顺序，bank 是物理位置。以 `fetch_pc=0x10C` 为例。

| lane | 指令地址 | bank = PC[3:2] | 组号 = PC[9:4] |
|---|---|---|---|
| 0 | 0x10C | 3 | 0x10 |
| 1 | 0x110 | 0 | 0x11 |
| 2 | 0x114 | 1 | 0x11 |
| 3 | 0x118 | 2 | 0x11 |

1. **发请求。** `fetch_start` 普通情况下要求不停止、四个 bank 都 `out_ready`、Issuer 至少还有 4 格、当前无活动组或旧组刚完成。发生重定向时可以取消旧取指并尝试马上发新组。CPU 用 `bank < fetch_pc(3,2)` 判断哪个 bank 的高地址需加 1。[CPU.scala L322](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L322)、[CPU.scala L400](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L400)
2. **同时预测。** `qaddrs(i)=fetch_pc+4*i`。局部历史选 PHT，PC 与全局历史异或选 Gshare，score 选择方向。命中 BTB 且为无条件跳转或预测跳时置 `btb_applied(i)`。优先编码选择第一条跳转，保存 `fetch_next_pc`、`fetch_group_num` 和每路预测快照。[Predictor.scala L69](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L69)、[CPU.scala L342](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L342)
3. **等返回。** `fetch_done(bank)` 和 `fetch_data(bank)` 保存先完成的 bank。另一个 bank miss 时，前面拿到的字不会丢失。全部满足 `fetch_done || out_hit` 才可能完成一组。即使第 2 条预测跳转，代码仍查询并等待全部 4 个 bank，交给 Decoder 的有效条数才缩为 2。[CPU.scala L323](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L323)、[CPU.scala L346](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L346)
4. **按程序顺序重排。** `bank=(start+i)%4` 把示例里的 3、0、1、2 恢复为 lane 0、1、2、3。Decoder 用的是当前组 `pc.value`，新查询可同时用下一组 `fetch_pc`。取指完成且没有 redirect、空间足够时，`valid_num=fetch_group_num`。[CPU.scala L350](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L350)
5. **交给 Issuer。** Decoder 是组合译码。LW 的 `r1` 是基址寄存器，`r2` 是 12 位偏移，`rd` 是目的寄存器。SW 的 `r1/r2` 是基址和数据寄存器，`rd` 存 S 型偏移。条件分支 `rd` 存 B 型偏移。[Decoder.scala L134](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L134)、[Decoder.scala L156](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L156)、[Decoder.scala L172](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L172)

**为什么有两个 PC？** Fetch 的 PC 表示正在获取哪一组，Issuer 的 `nex_want` 表示下一条允许发射的 PC。取指可以先跑。Issuer 会检查真实排队的 PC，必要时要求重取。`predictions(i)(31)` 仅表示前端是否采用过 BTB 目标，方向是否正确最终由 BRU 检验。

<a id="backend"></a>

## 3　有依赖的四条指令怎样流动

```asm
lw   x5, 0(x1)       # tag 12
add  x6, x5, x2      # tag 13
addi x7, x3, 1       # tag 14
sw   x6, 4(x1)       # tag 15
```

假设 x1、x2、x3 已就绪，`startALU=0`，队列均有空间。这里的发射指把指令送入执行单元的 RS，执行单元随后独立选出真正可开算的项。

| tag | 去向 | 初始状态 | 谁唤醒它 |
|---|---|---|---|
| 12 | LSU 第一个输入 | 地址就绪，需查询数据 | 访存结果或老 store 的完整转发 |
| 13 | ALU 1 | q1=12，另一操作数就绪 | LSU 在 CDB 4 上给出 tag 12 |
| 14 | ALU 2 | 两个操作数就绪 | 无需等待，可比 13 先完成 |
| 15 | LSU 第二个输入 | 基址已知，q2=13 | ALU 1 在 CDB 1 上给出 tag 13 |

- **Issuer。** 选固定前四项，先检查同组内最近的前序写者，找不到才用寄存器文件和 ROB 中的已完成值。前一条未就绪也可带依赖发射，JALR 例外，必须等源值算目标。某 lane 缺资源会截断整个后缀。ALU 编号为 `(startALU+i) mod 4`，此处 i 是发射位置，包含访存指令。[Issuer.scala L125](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L125)、[Issuer.scala L176](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L176)
- **CPU 分派。** 将四条 ROB 信息原序送到 Committer。对每一个执行单元，`PopCount(accepted)` 决定接收条数，按前面同目标的 lane 数确定该条指令在目标队列的位置。本例两条访存都能进入 LSU，但仍只有一个 LSU 选择器。[CPU.scala L258](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L258)
- **保留站。** 每个 Executer 独立维护 4 个物理槽，最多存 3 条等待项。六路 CDB 并行匹配 q1、q2。ALU 和 BRU 可从本拍被唤醒的条目中选最老就绪项。LSU 用已寄存操作数和地址依赖判定，刚唤醒的地址下一拍参与选择。[Executer.scala L265](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L265)、[Executer.scala L319](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L319)
- **算术。** 普通加减、比较和移位直接使用 Chisel 运算符。四个 ALU 分别竞争一个共享乘法器和一个共享除法器，同类请求下标小者优先。乘法先寄存操作数再寄存乘积，除法复用一套试减逻辑迭代 32 步。`received` 和 `ready` 传 ALU 编号加一，ALU 用自己的 `cur_rs` 还原 tag 和目的寄存器。[CPU.scala L293](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L293)、[Executer.scala L164](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L164)、[Executer.scala L190](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L190)
- **结果广播。** 六个执行单元有各自的 `out_cdb`，在 CPU 顶层打一拍，送回全部 RS 及 Committer。乘除器结果先回原 ALU。`out_executer_type` 的实际编号及 CDB 顺序均为 ALU 0–3、LSU 4、BRU 5，按实例和分派逻辑核对即可。[CPU.scala L185](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L185)、[Issuer.scala L172](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L172)
- **提交。** `completed` 是原 ROB 叠加本拍有效 CDB 后的组合视图。Committer 从队头起最多退休四个连续就绪项。例中 14 可先完成，但 12 或 13 没有退休前，14 不能改 x7 的体系结构值。store 收到确认后结束本拍退休组，条件分支每拍最多训练一次。[Committer.scala L138](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L138)、[Committer.scala L155](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L155)

**为什么退休写寄存器还要比较 tag？** 老的 tag 8 和新的 tag 10 都写 x5。8 退休时应更新 `regs(5).value`，但 `prod` 必须继续指向 10。若同拍又有新的重命名，也不能抹掉它。[CPU.scala L277](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L277)

<a id="cache"></a>

## 4　Cache 的内部接口怎样工作

五个 Cache 同时存在，每个 Cache 内部都有四路。**bank 决定本拍可并查哪些地址，way 决定某一组的字可以存在什么位置。** 每个实例有 4 个 tag SRAM 和 4 个 data SRAM。valid、dirty 和每组 3 位树形 PLRU 由寄存器保存。这里按 Chisel 层 `SRAM` 实例计数，综合工具还可能按存储宏规格拆分。

| 结构 | tag | set | bank | 字节位置 | 数据容量 |
|---|---|---|---|---|---|
| I-cache | 31:10 | 9:4 | 3:2 | 1:0 | 4 bank × 64 组 × 4 路 × 4 B = 4 KiB |
| D-cache | 31:10 | 9:2 | 无 | 1:0 | 256 组 × 4 路 × 4 B = 4 KiB |

`Cache(4)` 中的 4 是求组号时跳过的低位数，包含 2 位 bank 和 2 位字节位置。每路实际存储 32 位，一个 I-bank 的冷缺失只需要一个 4 字节读。[Cache.scala L50](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L50)、[Cache.scala L75](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L75)、[sram.md L87](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/docs/sram.md?plain=1#L87)

### 顺着一笔访问读状态机

1. `out_ready && (load_valid || store_valid)` 时，锁存 tag、组号、地址、写数据和掩码，四路同步 SRAM 同时读这个组。[Cache.scala L252](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L252)
2. 下一拍检查 `hitValid(i) && tagRams(i).rdata === needTag`。读命中选出对应 `rdata`，可以同拍接一个新读。写命中按字节掩码改 SRAM 并置 dirty，写口忙时不能接受另一次查询。[Cache.scala L123](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L123)、[Cache.scala L249](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L249)
3. 若 miss，整字写可直接分配新数据。重放或预取已有数据时，`need_load=false`，直接使用 `new_data`。其余情况请求外读，`out_neednew` 与 `out_addr` 表示还缺一个字。[Cache.scala L155](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L155)
4. 安装时先用无效路，否则按树形 PLRU 选 victim。若旧字脏，先保存旧地址和旧字并安装新内容，暂不报告完成。随后用 `out_wvalid` 把旧字交给 CPU 写队列。[Cache.scala L198](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L198)

| waiting | 状态 | 如何离开 |
|---|---|---|
| 0 | 空闲或检查上一笔查询 | 命中完成，或进入缺失处理 |
| 1 | 等新字 | new_valid 到时合并并填回，或者被允许取消的读由 clear_status 释放 |
| 2 | 等脏 victim 被 CPU 接管 | Dcache.io.store_received 为真。此状态不可取消 |

两个名字容易误导。`out_ready` 说明可以接**下一笔**，`out_done` 说明**上一笔**完成。`out_hit` 在填回结束时也可能为真，不能仅用它统计首次查询的命中率。[Cache.scala L178](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L178)、[Cache.scala L205](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L205)

<a id="read"></a>

## 5　五个 Cache 共享读总线

```mermaid
flowchart TD
    I["I-bank 0 至 3"] -->|"缺指令字"| A["CPU 选择读来源"]
    D["D-cache"] -->|"load 或部分写缺失"| A
    P["独立预取槽"] -->|"空闲时读后续字"| A
    A -->|"同字写回检查与额度检查"| H["AR 直送或保持"]
    H -->|"AR 握手"| M["Memory"]
    H -->|"同一握手记录 owner"| Q["CPU 读来源 FIFO"]
    M -->|"R 数据"| R["按队头分发"]
    Q -->|"队头 owner"| R
    R -->|"0 到 3"| I
    R -->|"8"| D
    R -->|"4 到 7"| L["CPU load 槽"]
    R -->|"9 到 12"| P
    P -->|"已加入的等待者"| L
    L -->|"replay"| D
```

### 5.1　要分别回答三次“谁先走”

| 竞争资源 | 选择规则 | 理由 |
|---|---|---|
| 唯一 D-cache 查询口 | ready 且无冲刷时，先 replay。无待发读或写缓冲已满时优先可执行的队头写，否则新 load 先走。 | 释放回填资源，尽早启动长延迟读，同时给满写缓冲排空机会。[CPU.scala L474](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L474) |
| 唯一 AR 口 | 先完成已保持的地址。选新候选时，D 侧缺失优先，其后是编号最小的缺失 I-bank，最后是预取。 | 同一拍最多一次 AR 握手。D 侧普通读和部分写缺失由当前 D-cache 操作决定。[CPU.scala L612](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L612) |
| CPU 给 LSU 的返回口 | 尚未交付的 Cache 完成优先，再是可启动的 replay，最后是本拍 R 或预取唤醒。 | 一拍只能交一条，其他字保存后补交。[CPU.scala L554](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L554) |

仲裁顺序可以从 Scala 的连接顺序看出。预取最先给 `read_selected` 一组默认候选，随后 `for(i <- 3 to 0 by -1)` 让较小 bank 最后覆盖，D 侧又在后面覆盖。若最终候选和未确认写回同字，`readBlockedByWrite` 会挡住这个候选，本拍不会重新选择第二名。[CPU.scala L642](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L642)

### 5.2　谁知道返回的字属于谁

课程 AXI4-Lite 接口没有 RID。CPU 记录的是 **AR 成功握手的实际顺序**。`read_busy` 防止同一来源重复申请，`read_pending` 锁住背压中的地址，`read_owners` 保存已被从机接受的来源。三者各有作用。

| owner | R 接收方 | 处理 |
|---|---|---|
| 0–3 | 对应 I-bank | 有效且没被取消时置该 bank 的 new_valid。 |
| 4–7 | 需求 load 槽 0–3 | 保存到 load_data，置为可重放。返回口空闲可提前给 LSU。 |
| 8 | D-cache 当前的部分 store | 用 new_valid / new_data 补齐未改的字节。 |
| 9–12 | 预取槽 0–3 | 无等待者时暂存。已有一个或多个等待者时分发整字。 |

13 个编号共用 8 个读额度。`read_count` 记录已 AR 握手但还没 R 握手的笔数，`read_pending` 另预留一个额度，同拍 R 归还的额度可用于预留。即使 `arready=0`，已选定的 AR 也不能随意换地址。[CPU.scala L86](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L86)、[CPU.scala L164](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L164)、[CPU.scala L583](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L583)、[CPU.scala L641](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L641)

**冲突示例。** 假设 D 侧 load 槽 2 和 I-bank 3、0 同时 miss，之前没有保持中的 AR，地址互异、无同字写阻挡且在三次 AR 之间没有 R。下表每行是一次握手事件，期间可以经过等待拍。

| 事件 | 发生什么 | 事件后 CPU 的 owner 队列，左边最老 |
|---|---|---|
| AR 1 | 需求读胜出，压入 4+2 | [6] |
| AR 2 | I-bank 0 胜出 | [6, 0] |
| AR 3 | I-bank 3 获准 | [6, 0, 3] |
| R 1 | 队头为 6，给 load 槽 2 | [0, 3] |
| R 2 | 填 I-bank 0 | [3] |
| R 3 | 填 I-bank 3 | [] |

若第二次 AR 后、第三次 AR 前发生重定向，要区分已发和未发。已握手的 I0 仍要消耗一个 R 并丢弃，不能直接删队中元素。尚未预留的 I3 可以取消。若 I3 的 AR 已经展示并遭遇背压，则保持到握手，再丢弃其响应。若重定向属于分支误预测，年轻的数据 load 另由 LSU 判断是否丢弃。

### 5.3　Memory 自己如何工作

课程仿真器的 `Memory` 持有 256 MiB 小端 RAM，AR、AW、W、R、B 各有深度 16 的 FIFO，独立于 CPU 的 8 项读来源队列。握手只代表该通道发生一次传输。新接收的请求最早在下一拍开始服务，每拍最多服务一个读和一个写。服务开始到响应可见默认相隔 10 拍，排队和握手等待另算。

- 读服务从 `ar.front()` 取对齐地址，把四个字节拼成一个字并安排 R。R 只从队首输出，故 CPU 能靠顺序找 owner。
- 写服务等待 AW、W 两个队列都非空，再取各自队首，用 WSTRB 更新字节并安排 B。该模型在写服务时修改 RAM，CPU 留着记录等 B，防止同字重读过早。
- 读写同拍服务时模型会改变两者先后次序。不能假设所有写自然先于所有读。
- 响应错误码接入 CPU，但实现没有相应异常处理。以下示例按课程合法访问说明。

源码　[sim.cpp L97](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L97)、[sim.cpp L159](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L159)、[sim.cpp L194](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L194)、[axi4-lite.md L100](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/docs/axi4-lite.md?plain=1#L100)。

<a id="load"></a>

## 6　一条 load 的完整生命周期

先区分两个表。LSU 的 `load_rs / load_forwarded / load_discard` 记录“谁要这个结果、哪些字节已转发、结果还能不能广播”。CPU 的 `load_addr / load_stage / load_data / load_returned` 记录“这笔请求怎么查 Cache、如何收 R、要不要继续填回”。用同一槽号沟通，但生命周期可以不同。

### 6.1　何时能够发起

- 老 store 基址未知，年轻 load 先等。基址已知且访问不重叠，年轻 load 有机会越过。低 8 位冲突只让检查更保守，实际取值要检查完整地址、有效位、年龄和字节掩码。
- 队头 load 精确逐字节转发。先选 ROB 内比 load 老且最新的匹配 store，再选已提交写缓冲中的最新匹配项，缺失字节才取 Cache 数据。非队头 load 若可能存在可转发写，保守等到队头。
- 全部字节都已覆盖，直接广播。若同拍有旧结果占用 LSU 的 CDB，先占 `load_local` 槽，稍后只广播一次。若缺字节，向 CPU 发 `out_valid / out_id / out_addr`。已排队读优先，满足快路条件的队头读可直接申请。

源码　[Executer.scala L319](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L319)、[Executer.scala L677](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L677)、[Executer.scala L718](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L718)、[Executer.scala L793](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L793)。

### 6.2　例子　LBU x5, 2(x1)，x1 = 0x1000

设 tag 为 37，槽号为 2，无转发、无预取命中，外存字为 `0xA1B2C3D4`。

| 时刻 | 输入与状态 | 这一步的输出 |
|---|---|---|
| 查询拍 T | LSU 给出 0x1002。CPU 保留原地址，将 0x1000 送 D-cache | addr_received_id=2，说明本地端口接单。load_stage(2)=0。 |
| T+1 | SRAM 给出 tag 和字。如果命中 | CPU 右移 16 位，LSU 取低 8 位并零扩展，得到 0xB2。无需外读。 |
| 若 T+1 缺失 | 该字需外读，等 CPU 已握手或安全保持 AR | owner=6，阶段 1。load_cancel 使 Cache 解除纯读等待，其他请求可开始。 |
| 某个 R 握手拍 | 队头为 6。CPU 记录整字并进入阶段 2 | 若返回口空闲，直接把右移后的值交给 LSU，置 load_returned。 |
| D 口下次可用 | 选择阶段 2 项，开始 replay，进入阶段 3 | 之前没给值可以此时给。带着已有数据查 Cache，不再为本次重放发第二笔读。 |
| 重放完成 | 若仍 miss 则按正常替换规则安装，若遇脏 victim 还要交给写回队列 | D-cache 的 out_done 结束跟踪。已给过值的结果不再广播。 |

CPU 若给了右移后的 `0x0000A1B2`，LSU 再按 LBU 的语义生成 `0x000000B2`。换成 LB 则是 `0xFFFFFFB2`。`addr_received` 与 `addr_valid` 一个代表接单，一个代表回数。[CPU.scala L493](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L493)、[CPU.scala L554](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L554)、[Executer.scala L632](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L632)

### 6.3　同一个 miss 在两个版本里差几步

以下只比较从 R 被 CPU 接收到 LSU 广播的时间。设有一个未被撤销的 load，返回口空闲，D-cache 也空闲，没有其他 replay，重放时无脏 victim。以 T 表示 R 握手所在拍，表格写的是本拍组合信号及拍末发生的更新。

| 拍次 | main | 优化版 |
|---|---|---|
| T | CPU 保存返回字，阶段 1 转 2。 | CPU 同样保存，直接让 LSU.out_cdb 有效，标记 load_returned。 |
| T+1 | 启动 replay，发 SRAM 查询，阶段 2 转 3。 | 同样发 replay 查询。T 拍的 CDB 已到 RS、Committer，依赖它的普通 ALU 可获唤醒。 |
| T+2 | D-cache 完成，数据交给 LSU 并产生 out_cdb。 | D-cache 完成，停止跟踪，不再交第二次结果。 |
| T+3 | 寄存的 CDB 到 RS、Committer。 | 依赖链已经可以继续。 |

这个例子中依赖者能提前两拍见到结果。若返回口冲突或 replay 要等更久，拍数会不同。关键差别是等待依赖值的时间和占用 Cache 资源的时间可以分开。[main · CPU.scala L463](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L463)、[main · CPU.scala L404](https://github.com/suisdavid/CPU/blob/214aec01c66637f812a62f8499b8160a26d3e778/CPU-chisel/CPU.scala#L404)、[CPU.scala L563](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L563)、[CPU.scala L188](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L188)

### 6.4　预取为什么能够共享一次返回

需求读缺失或匹配已返回的预取字时，CPU 尝试预取后面第二个字，即 +8 B。过滤越界提示、重复地址、已提交写和待写回冲突。预取抢不到 AR 时，正常需求优先。预取本身只占专用槽，不主动向 Cache 安装。

若需求读查 D-cache 时命中，仍用 SRAM 的字。若 miss 且对应预取已回，给 Cache 现成的 `new_data`。若预取在途，把需求槽置入 `prefetch_waiters`。R 回来时合并同拍刚加入的等待者，数据可存入多个 load 槽，仍只有一条抢到提前返回口。写缓冲入队和脏字逐出使同字预取失效。[CPU.scala L411](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L411)、[CPU.scala L531](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L531)、[CPU.scala L670](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L670)

<a id="store"></a>

## 7　一条 store 从执行到外存

以 `sb x6, 2(x1)` 为例，x1=0x1000，x6 的低字节为 0xAA。旧字为 `0x11223344`。

1. **LSU 算地址和数据。** 它在 CDB 上送 `id=该指令的 tag`、`dest=0x1002`、`value=x6`。ROB 早已在发射时保存 `type_=1`，因此知道写一个字节。到这一步仍能撤销。[Executer.scala L838](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L838)
2. **Committer 确认程序顺序。** store 处在可退休前缀、结果已就绪时，输出原地址、数据和未移位的 mask=0001。CPU 将普通写放入 4 项已提交写缓冲，回送确认。若缓冲满且不能同拍弹出，提交端保持载荷，后面的指令不能越过它退休。[Committer.scala L164](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L164)、[CPU.scala L249](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L249)
3. **CPU 后台排写。** 队头获 D-cache 端口后把地址对齐为 `0x1000`，数据左移 16 位，mask 左移 2 位为 `0100`。有效字节覆盖旧字后得到 `0x11AA3344`。命中时按掩码写 data SRAM，置 dirty。[CPU.scala L488](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L488)、[Cache.scala L139](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L139)
4. **若写缺失。** 完整 SW 把四个字节都覆盖，可直接分配。SB 或 SH 还需老字，因此由 owner 8 发外读，R 直接给等待的 D-cache。Cache 逐字节合并后写入并置 dirty。[Cache.scala L155](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L155)、[CPU.scala L529](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L529)
5. **脏字被替换。** 假设以后该行被选作 victim，D-cache 保存旧地址和整字，通过 `out_wvalid` 申请写回。CPU 的 4 项写回 FIFO 收到后，用 `Dcache.io.store_received` 应答，Cache 可继续工作。外存收到的写是整个脏字，`WSTRB=1111`。[CPU.scala L678](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L678)
6. **AW 和 W 独立发送。** 假设 AW 先握手、W 被背压，`aw_sent` 会阻止重复发送 AW，W 数据必须稳定。二者都交出去才推进 `write_send`，此时能发下一笔。直到 B 握手才推进 `write_head` 并释放旧记录。[CPU.scala L170](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L170)、[CPU.scala L695](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L695)

| 信号 | 谁给谁 | 能证明什么 |
|---|---|---|
| `committer.io.store_received` | CPU → Committer | 普通 store 已被写缓冲接住，可以退休。退出 MMIO 另等自己的 B。 |
| `Dcache.io.out_done` | D-cache → CPU | 当前缓存操作结束，队头写能否弹出还要检查同字 hazard。 |
| `Dcache.io.store_received` | CPU → D-cache | 脏 victim 的数据已经转交写回 FIFO。 |
| `io.bvalid && io.bready` | Memory 与 CPU | 最老一笔已送出的外部写收到应答，释放对应写回项。 |

**写缓冲与写回队列的区别。** 前者存指令语义上的 store，可只写一个字节，地址是原字节地址。后者平时存 D-cache 被淘汰的整字和对齐地址。数条写同一个字的 store 可能只产生一笔外存写回。

### 为什么已经给 LSU 转发，还得在 replay 再合并一次

设老 SB 写 A 的低字节为 0xAA，年轻 LW 从外存拿到旧字 `0x11223344`。先按转发掩码让 LW 得到 `0x112233AA`。如果老写已落入 D-cache 而相应记录过早消失，迟到的旧字重放仍可能把 Cache 改回去，后续读值就错了。

CPU 因此按 4 B 对齐字检查 `store_head_hazard`。写完成但有同字 load 未结束时，置 `store_retire_pending`，不重复写，也不弹出。重放时将已提交写按从老到新的顺序覆盖返回字。保留记录用于维护 Cache 内容，LSU 还需在读取时考虑 ROB 中较新的未退休写。[CPU.scala L241](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L241)、[CPU.scala L435](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L435)、[CPU.scala L461](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L461)

### 退出写为什么特殊

`0x80000000` 是退出 MMIO，按课程约定写完整 32 位。它绕过普通 FIFO 和 D-cache，在普通 store 缓冲、CPU 跟踪的 load 等状态允许后进入有序写队列，`write_exit_queued` 防重复入队。自己的 B 握手时才通知 Committer、拉高 halt，仿真器拿到返回值。已经排在前面的写回应答继续按序处理。退出没有遍历并强制写回整个 D-cache。[CPU.scala L685](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L685)、[sim.cpp L202](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L202)

<a id="recover"></a>

## 8　猜错时，谁负责恢复

先分清两件事。Issuer 发现排队 PC 与应发射 PC 不符，或者前端没有执行预测跳转时，发出 `out_pc_val_changed` 纠正取指。BRU 计算实际方向与预测方向的异或，才能判定条件分支误预测。后者还要撤销已经发射的年轻操作。[Issuer.scala L179](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L179)、[Executer.scala L848](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L848)

| 接收者 | 最终版误预测时的动作 |
|---|---|
| CPU 取指控制 | 寄存 BRU 的误判、tag、recoveryPC。优先于 Issuer 的修正，取消旧组并尝试查正确目标。[CPU.scala L181](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L181) |
| I-cache 与读队列 | 取消旧查询。已承诺的读继续按协议完成，过期指令字不再送回 I-bank。[CPU.scala L578](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L578) |
| Decoder / Issuer | 清空错误输入，重置 nex_want，新分配从幸存分支 tag+1 开始。[CPU.scala L198](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L198) |
| Committer | 从有效 ROB 中定位未恢复的错误分支，截掉年轻后缀，保证分支最终只训练一次。[Committer.scala L211](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L211) |
| CPU.regs | 对每个寄存器，从幸存写者中找最新者，还要排除同拍已退休者。[CPU.scala L717](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L717) |
| 各保留站 | 清理年轻后缀，老项仍接受唤醒。[Executer.scala L342](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L342) |
| LSU / 共享乘除器 | 未交付请求可以取消，已接收请求标记丢弃并等旧结果排空，禁止错误广播。[Executer.scala L728](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L728)、[Executer.scala L594](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L594) |
| 已提交写与脏字 | 保留。错误路径上的普通 store 还没有资格进入这些队列。[CPU.scala L506](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L506) |

**具体想象一次回滚。** tag 8 写 x5，tag 9 为错分支，tag 10 又写 x5。恢复前 prod=10。若 8 仍在 ROB 内，恢复到 8。若 8 本拍成功退休，value 已更新，prod 应为 −1。若 10 是已经发出去的年轻 load，它的 R 仍要接收，LSU 会禁止其结果广播。恢复后即使 tag 很快复用，旧结果也不能冒充新生产者。

### CR 时沿信号追问

- **有四个 load 槽，为什么只能每拍查一次 D-cache？** 槽保存不同延迟的上下文。D-cache 只有一套查询输入。当一条读在等外存时，这套输入可让另一条读使用。
- **为何要有两组地址？** `out_addr` 用于 CPU 追踪请求，原地址低位确定返回数据选哪几个字节。外存总线只取对齐的 32 位字。
- **为何 R 返回后还要 replay？** R 可以尽早唤醒消费者，但更新 SRAM、选替换路、处理脏字仍需要 Cache 的原有通路。
- **能不能凭低 8 位相同就转发？** 不能。0x1000 和 0x1100 的低字节相同。低位命中只会推迟快路，真正转发必须核对地址与字节掩码。
- **为什么响应不能乱序？** 此版本只保存请求来源的 FIFO，响应上没有事务号。若更换为乱序返回的接口，必须提供事务匹配机制。

<a id="ports"></a>

## 9　逐端口索引

按优化版源文件中实际声明核对 14 类接口、189 个显式输入输出名。一个 Vec 作为一个端口字段计，公共 Executer 接口只列一次。StudentTop 和 CPU 是两个独立层级，因此同名总线信号会各出现一次。除 SRAM 明确声明的 clk 外，Chisel 自动生成的时钟与复位不计入表内。信号名链接指向声明，末列链接指向重要的驱动或使用位置。


[StudentTop](#pins-StudentTop) · [CPU](#pins-CPU) · [Cache](#pins-Cache) · [SRAM](#pins-SRAM) · [Predictor](#pins-Predictor) · [Decoder](#pins-Decoder) · [Issuer](#pins-Issuer) · [Executer](#pins-Executer) · [ALU](#pins-ALU) · [Mult](#pins-Mult) · [Divider](#pins-Divider) · [LSU](#pins-LSU) · [BRU](#pins-BRU) · [Committer](#pins-Committer)

<a id="pins-StudentTop"></a>

### StudentTop　外部引脚

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输出 | [`arvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L21) [`araddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L20) | CPU 读仲裁 → StudentTop → Memory.ar | 直送或已保持的一个对齐地址。AR 握手才记录 owner。 [CPU.scala L164](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L164) |
| 输入 | [`arready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L22) | Memory → StudentTop → CPU | 从机能否接收 AR。为低时维持 valid 和地址。 [sim.cpp L183](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L183) |
| 输入 | [`rvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L26) [`rdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L24) [`rresp`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L25) | Memory.r → StudentTop → CPU | 32 位返回字交给读 FIFO 队头对应的请求。rresp 接入，CPU 未按错误码触发异常。 [CPU.scala L523](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L523) |
| 输出 | [`rready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L27) | CPU → StudentTop → Memory | 队列中有已接收的读时为真，允许接收 R。 [CPU.scala L167](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L167) |
| 输出 | [`awvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L30) [`awaddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L29) | CPU 写回队列 → StudentTop → Memory.aw | write_send 所指项的写地址。独立跟踪 aw_sent。 [CPU.scala L171](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L171) |
| 输入 | [`awready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L31) | Memory → StudentTop → CPU | 从机 AW 队列可接收地址。 [sim.cpp L184](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L184) |
| 输出 | [`wvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L35) [`wdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L33) [`wstrb`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L34) | CPU 写回队列 → StudentTop → Memory.w | 同一项的写数据和 4 位字节使能，已握手后不重复发送。 [CPU.scala L172](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L172) |
| 输入 | [`wready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L36) | Memory → StudentTop → CPU | 从机 W 队列可接收数据，可与 AW 在不同拍握手。 [sim.cpp L185](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L185) |
| 输入 | [`bvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L39) [`bresp`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L38) | Memory.b → StudentTop → CPU | 有序写响应。B 握手推进 write_head。bresp 已接入，CPU 未实现错误处理。 [CPU.scala L701](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L701) |
| 输出 | [`bready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L40) | CPU → StudentTop → Memory | write_count 大于 write_pending_count，说明至少有一项已把 AW、W 都发完。 [CPU.scala L174](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L174) |

<a id="pins-CPU"></a>

### CPU　总线与清空

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输出 | [`arvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L34) [`araddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L33) | CPU 读仲裁 → StudentTop → Memory.ar | 直送或已保持的一个对齐地址。AR 握手才记录 owner。 [CPU.scala L164](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L164) |
| 输入 | [`arready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L35) | Memory → StudentTop → CPU | 从机能否接收 AR。为低时维持 valid 和地址。 [sim.cpp L183](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L183) |
| 输入 | [`rvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L39) [`rdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L37) [`rresp`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L38) | Memory.r → StudentTop → CPU | 32 位返回字交给读 FIFO 队头对应的请求。rresp 接入，CPU 未按错误码触发异常。 [CPU.scala L523](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L523) |
| 输出 | [`rready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L40) | CPU → StudentTop → Memory | 队列中有已接收的读时为真，允许接收 R。 [CPU.scala L167](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L167) |
| 输出 | [`awvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L43) [`awaddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L42) | CPU 写回队列 → StudentTop → Memory.aw | write_send 所指项的写地址。独立跟踪 aw_sent。 [CPU.scala L171](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L171) |
| 输入 | [`awready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L44) | Memory → StudentTop → CPU | 从机 AW 队列可接收地址。 [sim.cpp L184](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L184) |
| 输出 | [`wvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L48) [`wdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L46) [`wstrb`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L47) | CPU 写回队列 → StudentTop → Memory.w | 同一项的写数据和 4 位字节使能，已握手后不重复发送。 [CPU.scala L172](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L172) |
| 输入 | [`wready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L49) | Memory → StudentTop → CPU | 从机 W 队列可接收数据，可与 AW 在不同拍握手。 [sim.cpp L185](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/scripts/sim.cpp#L185) |
| 输入 | [`bvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L52) [`bresp`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L51) | Memory.b → StudentTop → CPU | 有序写响应。B 握手推进 write_head。bresp 已接入，CPU 未实现错误处理。 [CPU.scala L701](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L701) |
| 输出 | [`bready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L53) | CPU → StudentTop → Memory | write_count 大于 write_pending_count，说明至少有一项已把 AW、W 都发完。 [CPU.scala L174](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L174) |
| 输入 | [`flush_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L55) | StudentTop → CPU | 固定接 false.B。它是外部清空入口，分支误预测另走内部 flush。 [StudentTop.scala L44](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/StudentTop.scala#L44) |

<a id="pins-Cache"></a>

### Cache　四个 I-bank 和一个 D-cache 共用的类

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`load_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L24) [`store_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L26) [`addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L27) | CPU → Cache | I 侧只读。D 侧从重放、后台写和 LSU 新读三者选一。out_ready 才能接单。 [Cache.scala L252](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L252) |
| 输入 | [`need_load`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L25) | CPU → Cache | 默认真。重放或已有预取字时置假，miss 可以直接用 new_data。 [CPU.scala L435](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L435) |
| 输入 | [`wdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L28) [`wmask`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L29) | CPU → D-cache | 按地址低两位移位后的数据与字节使能。I 侧恒零。 [CPU.scala L490](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L490) |
| 输入 | [`new_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L31) [`new_data`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L32) | CPU → Cache | I 缺失与部分写缺失直接等返回。D 读重放时可用已存的字，走 need_load 为假路径。 [CPU.scala L523](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L523) |
| 输入 | [`clear_status`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L33) | CPU → Cache | I 在 redirect 时取消旧查询。D 在读 miss 被跟踪后解除等待。写回不能取消。 [Cache.scala L238](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L238) |
| 输入 | [`store_received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L35) | CPU 写回队列 → D-cache | 已接收脏 victim。I 侧不产生脏写回。 [CPU.scala L684](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L684) |
| 输出 | [`out_ready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L37) | 各 Cache → CPU | 能否开始一笔查询。读命中通常可同拍接下一笔，填充和写入会占去单端口。 [Cache.scala L250](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L250) |
| 输出 | [`out_done`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L38) | D-cache → CPU | D 侧查询结束，按 committer_waiting 区分写和读。I 侧使用 out_hit。 [CPU.scala L461](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L461) |
| 输出 | [`out_hit`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L41) [`out_rdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L42) | Cache → CPU | I 侧记录 bank 完成和指令字。D 侧按 out_done 选数据。回填完成也能置 out_hit。 [Cache.scala L205](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L205) |
| 输出 | [`out_neednew`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L39) [`out_addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L40) | Cache → CPU 读仲裁 | 本次查询还缺一个外存字。out_addr 是已锁存的原请求地址。 [CPU.scala L618](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L618) |
| 输出 | [`out_wvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L44) [`out_waddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L45) [`out_wdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L46) | D-cache → CPU 写回队列 | 被替换的脏字及其旧地址。I 侧不写脏。 [Cache.scala L188](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L188) |

<a id="pins-SRAM"></a>

### SRAM　课程片上存储器

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`clk`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L27) [`en`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L28) [`we`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L29) [`addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L31) | Cache → 每路 tag 和 data SRAM | 同步单端口。地址是组号，we 区分读写。 [Cache.scala L75](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L75) |
| 输入 | [`wdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L32) [`wmask`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L30) | Cache → SRAM | tag 整项写。data 按 4 个字节独立掩码写。 [Cache.scala L218](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L218) |
| 输出 | [`rdata`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/SRAM.scala#L33) | SRAM → Cache | 同步读数据在下一拍参与 tag 比较与数据选择。 [Cache.scala L123](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Cache.scala#L123) |

<a id="pins-Predictor"></a>

### Predictor　混合方向预测与 BTB

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`qaddrs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L25) | CPU.fetch_pc → Predictor | 四个顺序 PC 组合查询。 [CPU.scala L334](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L334) |
| 输出 | [`out`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L29) | Predictor → CPU → Issuer | bit 0 为预测方向。历史和选择器一起保存，CPU 另在 bit 31 放入 btb_applied。 [CPU.scala L395](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L395) |
| 输出 | [`btb_hit`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L30) [`btb_target`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L31) [`btb_unconditional`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L32) | Predictor → CPU 取指逻辑 | 用 tag 和 valid 判断命中。CPU 在应采用目标的 lane 中选最早一条。 [CPU.scala L335](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L335) |
| 输入 | [`btb_write_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L33) [`btb_write_addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L34) [`btb_write_target`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L35) [`btb_write_unconditional`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L36) | CPU 取指逻辑、Issuer 的 JALR 结果 → Predictor | B/JAL 从有效指令算目标，JALR 解析后寄存一拍，更新时覆盖第 0 口。 [CPU.scala L373](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L373) |
| 输入 | [`uvalid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L26) [`uaddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L27) [`ures`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Predictor.scala#L28) | Committer → CPU.RegNext → Predictor | 每拍最多训练一个已退休条件分支，带原 PC、预测快照和误判位。 [CPU.scala L215](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L215) |

<a id="pins-Decoder"></a>

### Decoder　四路组合译码

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L24) [`opcode`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L25) [`valid_num`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L23) | CPU 的取指重排逻辑 → Decoder | id 是每条指令的 PC。仅 fetch_complete 时 valid_num 非零。 [CPU.scala L353](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L353) |
| 输入 | [`clear_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L22) | CPU.redirect → Decoder | 重定向拍阻止旧组进入发射缓冲。 [CPU.scala L212](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L212) |
| 输出 | [`out_num`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L26) [`out_id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L27) [`out_op`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Decoder.scala#L28) | Decoder → Issuer | 译码出的条数、PC、操作类型及复用字段。预测结果走旁路。 [CPU.scala L201](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L201) |

<a id="pins-Issuer"></a>

### Issuer　发射与重命名

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`clear_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L26) [`clear_pc`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L27) [`restartTag`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L28) | CPU 恢复逻辑 → Issuer | 清掉错误路径，恢复期望 PC 和下一标签。普通 Issuer 自发重定向有独立处理。 [CPU.scala L198](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L198) |
| 输入 | [`valid_num`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L30) [`id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L31) [`cur_op`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L32) | Decoder → Issuer | 当前组的条数、PC、Op。按有序前缀接收。 [CPU.scala L201](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L201) |
| 输入 | [`predictor_result`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L39) | CPU.decode_predictor → Issuer | 与每条 PC 同步排队。 [Issuer.scala L87](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L87) |
| 输入 | [`reg`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L36) [`robs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L37) | CPU.regs、Committer.out_robs → Issuer | 根据 prod 找到 ROB 中 ready 且 tag 匹配的值，或建立依赖。 [Issuer.scala L138](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L138) |
| 输入 | [`executer_space`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L33) [`committer_space`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L34) | 6 个执行单元、CPU 根据 ROB 首尾指针推算 → Issuer | 每路发射都要有对应的 RS 和 ROB 空间。 [CPU.scala L206](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L206) |
| 输出 | [`out_space`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L29) | Issuer → CPU 取指控制 | 剩余发射缓冲空位，CPU 平常要求至少 4 格。 [CPU.scala L322](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L322) |
| 输出 | [`out_executer_RS`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L41) [`out_executer_type`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L42) [`out_fired`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L47) | Issuer → CPU 分派 → 各 Executer | 按单元编号筛选并压紧本组真正发射的 RS。0–3 是 ALU，4 是 LSU，5 是 BRU。 [CPU.scala L261](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L261) |
| 输出 | [`out_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L46) [`out_ROB`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L43) | Issuer → CPU → Committer | out_valid 是发射条数，ROB 项按程序顺序分配。 [CPU.scala L274](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L274) |
| 输出 | [`out_prod`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L44) [`out_prod_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L45) | Issuer → CPU.regs | 仅更新 prod。多条指令写同一寄存器时，最后成功发射者胜出。 [CPU.scala L279](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L279) |
| 输出 | [`out_new_pc_val`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L48) [`out_pc_val_changed`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L49) | Issuer → CPU.issueTarget / issueRedirect | PC 不匹配，或需要补做跳转时重取，控制和目标经寄存器。 [CPU.scala L153](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L153) |
| 输出 | [`out_jalr_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L50) [`out_jalr_pc`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L51) [`out_jalr_target`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L52) | Issuer → CPU → Predictor | JALR 源操作数就绪后给出实际目标，最低位置零。 [Issuer.scala L204](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Issuer.scala#L204) |

<a id="pins-Executer"></a>

### Executer　六个执行单元继承的公共接口

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`valid_num`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L231) [`rs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L232) | Issuer → CPU 分派 → 本单元保留站 | 只接收前 valid_num 项。ALU 每个最多接一条，LSU 和 BRU 按空位接收。 [CPU.scala L265](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L265) |
| 输入 | [`cdbs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L233) | CPU.cdbs → 所有执行单元 | 6 路寄存后的 CDB 并行比较 q1、q2，匹配则填入值。 [Executer.scala L267](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L267) |
| 输入 | [`clear_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L235) | CPU.io.flush_valid → 执行单元 | 外部清空。StudentTop 将源固定为假。 [CPU.scala L190](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L190) |
| 输入 | [`squash_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L237) [`clear_id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L236) | CPU.flush / flush_val → 所有执行单元 | 按年龄清理分支之后的指令，保留较老项的唤醒。 [Executer.scala L342](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L342) |
| 输出 | [`out_space`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L240) | 各执行单元 → CPU → Issuer | RS 可接收条数，4 个物理槽中最多缓存 3 项。 [Executer.scala L256](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L256) |
| 输出 | [`out_cdb`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L239) | 执行单元 → CPU.cdbs → 执行单元和 Committer | 每个单元有固定结果通道。BRU 还有通往恢复寄存器的路径。 [CPU.scala L185](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L185) |

<a id="pins-ALU"></a>

### ALU　四个 ALU 的附加 aluIO

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输出 | [`out_mult_a`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L364) [`out_mult_b`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L365) [`out_mult_op`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L366) [`out_mult_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L367) | ALU → CPU 乘法仲裁 → Mult | 给出操作数和高低半选择。竞争失败时保持待发请求。 [CPU.scala L304](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L304) |
| 输出 | [`out_div_a`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L369) [`out_div_b`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L370) [`out_div_op`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L371) [`out_div_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L372) | ALU → CPU 除法仲裁 → Divider | 给出操作数和商余选择。与乘法独立仲裁。 [CPU.scala L311](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L311) |
| 输入 | [`mult_received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L358) [`mult_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L355) [`mult_res`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L356) [`mult_low_nonzero`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L357) | Mult → CPU → 四个 ALU | 分别为已收请求的 ALU 编号、结果所属编号、结果、乘积低半非零。用于有符号高半修正。 [CPU.scala L294](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L294) |
| 输入 | [`div_received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L362) [`div_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L360) [`div_res`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L361) | Divider → CPU → 四个 ALU | 用编号匹配发起者，ALU 修正符号，带回原 tag 和 rd。 [Executer.scala L427](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L427) |

<a id="pins-Mult"></a>

### Mult　共享乘法器

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`a`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L154) [`b`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L155) [`valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L153) | CPU 仲裁 → 共享算术单元 | valid 是 ALU 下标加一，0 表示空。按下标从小到大优先。 [CPU.scala L293](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L293) |
| 输入 | [`clear_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L158) | CPU.io.flush_valid → 共享算术单元 | 分支回滚不会直接清空共享单元，已撤销的请求由原 ALU 排空。 [CPU.scala L220](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L220) |
| 输出 | [`received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L162) | 共享算术单元 → CPU → ALU | 已接受请求的编号，通知 ALU 不再重发。 [Executer.scala L407](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L407) |
| 输出 | [`ready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L159) [`c`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L160) | 共享算术单元 → CPU → ALU | 返回结果所属的 ALU 编号及结果。ready 在这里携带编号。 [CPU.scala L294](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L294) |
| 输入 | [`op`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L156) | 获选 ALU → CPU → Mult | 0 取乘积低 32 位，1 取高 32 位。 [Executer.scala L169](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L169) |
| 输出 | [`low_nonzero`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L161) | Mult → CPU → ALU | 低 32 位是否非零，决定负乘积高半修正的进位。 [Executer.scala L425](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L425) |

<a id="pins-Divider"></a>

### Divider　共享除法器

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`a`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L180) [`b`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L181) [`valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L179) | CPU 仲裁 → 共享算术单元 | valid 是 ALU 下标加一，0 表示空。按下标从小到大优先。 [CPU.scala L293](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L293) |
| 输入 | [`clear_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L184) | CPU.io.flush_valid → 共享算术单元 | 分支回滚不会直接清空共享单元，已撤销的请求由原 ALU 排空。 [CPU.scala L220](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L220) |
| 输出 | [`received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L188) | 共享算术单元 → CPU → ALU | 已接受请求的编号，通知 ALU 不再重发。 [Executer.scala L407](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L407) |
| 输出 | [`ready`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L186) [`c`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L187) | 共享算术单元 → CPU → ALU | 返回结果所属的 ALU 编号及结果。ready 在这里携带编号。 [CPU.scala L294](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L294) |
| 输入 | [`op`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L182) | 获选 ALU → CPU → Divider | 1 取商，0 取余数。迭代 32 步，最后一步可以接下一笔。 [Executer.scala L204](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L204) |

<a id="pins-LSU"></a>

### LSU　访存单元的附加 lsuIO

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`robs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L601) [`l`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L602) [`store_hint`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L603) [`live`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L604) | Committer → CPU → LSU | out_stores 是带 LSU 专用旁路的 ROB 视图。l 给出年龄起点，live 过滤无效槽，hint 做快速拦截。 [CPU.scala L221](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L221) |
| 输入 | [`store_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L614) [`store_addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L615) [`store_value`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L616) [`store_mask`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L617) | CPU.store_view → LSU | 从老到新排列的已提交写，供逐字节转发。 [CPU.scala L228](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L228) |
| 输出 | [`out_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L611) [`out_id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L612) [`out_addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L613) | LSU → CPU 的 D-cache 仲裁 | 申请读。out_id 是 0 到 3 的 load 槽号，out_addr 保留原始有效地址的低两位。 [Executer.scala L724](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L724) |
| 输入 | [`addr_received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L608) [`addr_received_id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L609) | CPU → LSU | 该 load 已获 D-cache 查询口，置 load_issued。此时可能还未发起外存请求。 [CPU.scala L501](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L501) |
| 输入 | [`addr_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L606) [`addr_id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L607) [`addr_value`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L610) | CPU 返回仲裁 → LSU | 来自 Cache 完成、replay 或 R。按原地址右移后交回指定槽，再合并转发字节并扩展。 [CPU.scala L563](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L563) |

<a id="pins-BRU"></a>

### BRU　分支单元的附加输出

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输出 | [`recoveryPC`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Executer.scala#L850) | BRU → CPU.newaddr | 从 RS 取出预测相反方向的 PC。与误判位和 tag 一起寄存。 [CPU.scala L181](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L181) |

<a id="pins-Committer"></a>

### Committer　ROB 与退休

| 方向 | 端口声明 | 信号从哪里来，送到哪里 | 生效条件与代码位置 |
|---|---|---|---|
| 输入 | [`valid_num`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L22) [`in_robs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L23) | Issuer → CPU → Committer | 按序分配 ROB 项。只分配成功发射的前缀。 [CPU.scala L274](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L274) |
| 输入 | [`cdbs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L24) | CPU.cdbs → Committer | 检查 live 与完整 tag，形成当拍 completed 视图。 [Committer.scala L140](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L140) |
| 输入 | [`clear_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L26) | CPU.io.flush_valid → Committer | 全清入口。内部误预测由 Committer 自查 BRU 广播截尾。 [Committer.scala L131](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L131) |
| 输出 | [`out_reg_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L35) [`out_reg_id`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L36) [`out_reg_val`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L37) [`out_reg_prod`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L38) | Committer → CPU.regs | 每拍最多四路退休写回，按生产者 tag 决定能否清除 prod。 [CPU.scala L281](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L281) |
| 输出 | [`out_store_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L29) [`out_store_addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L30) [`out_store_value`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L31) [`out_store_mask`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L32) | Committer → CPU | 普通写送已提交写缓冲。退出写走 MMIO 分支。 [Committer.scala L168](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L168) |
| 输入 | [`store_received`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L28) | CPU → Committer | 普通 store 入队即确认。退出写必须等自己的 B 握手。 [CPU.scala L508](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L508) |
| 输出 | [`out_l`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L44) [`out_r`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L45) | Committer → CPU | 计算 ROB 可用空间，out_l 还用于 LSU 年龄排序和恢复。 [CPU.scala L206](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L206) |
| 输出 | [`out_robs`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L47) | Committer → CPU → Issuer | 通用 completed 视图，包含本拍 CDB 旁路。 [Committer.scala L87](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L87) |
| 输出 | [`out_store_hint`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L48) [`out_live`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L49) [`out_stores`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L50) | Committer → CPU → LSU、恢复逻辑 | hint 取寄存的 ready 与地址低 8 位。out_stores 仅合入 LSU 返回的 store。 [Committer.scala L90](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L90) |
| 输出 | [`out_predictor_valid`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L54) [`out_predictor_addr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L55) [`out_predictor_res`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L56) | Committer → CPU → Predictor | 按序训练方向，最多一条条件分支。 [Committer.scala L193](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L193) |
| 输出 | [`out_halt`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L52) | Committer → CPU.halt | 保留的特殊目的值路径。课程程序退出走 MMIO 的 B 响应。 [CPU.scala L177](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/CPU.scala#L177) |
| 输出 | [`out_commit_num`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L39) | Committer 内部使用 | 退休条数推进 l 和 headOH。最终 CPU 顶层未读取这个输出。 [Committer.scala L209](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L209) |
| 输出 | [`out_space`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L46) | 模块保留，最终顶层未接 Issuer | 这里包含本拍退休数。整机使用寄存的首尾指针，避免长反馈。 [Committer.scala L84](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L84) |
| 输出 | [`out_flush`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L41) [`out_flushval`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L42) [`out_newaddr`](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L43) | Committer 的恢复判断和输出 | out_flush 在模块内部抑制新分配、截断年轻项。最终 CPU 的重定向走 BRU 寄存结果。 [Committer.scala L224](https://github.com/suisdavid/CPU/blob/0a8b2d970e77dc16cf9d7ac9451468b816ee3102/CPU-chisel/Committer.scala#L224) |
