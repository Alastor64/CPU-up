# 本地面积综合和功能验证

分支 `codex/timing-20261213` 基于 `e5bdaa5`。I-cache 与 D-cache 各 4 KiB。仿真和综合使用同一份生成的 RTL。以下命令均在仓库根目录执行。

## 1. 代码和环境

新克隆：

```bash
git clone --branch codex/timing-20261213 --recurse-submodules https://github.com/suisdavid/CPU.git
cd CPU
```

已有克隆：先提交或 stash 自己的未提交改动，再执行：

```bash
git fetch origin
git switch codex/timing-20261213
git pull --ff-only origin codex/timing-20261213
git submodule update --init --recursive
```

下面使用 Linux x86-64 Docker 环境。需要先安装并启动 Docker；macOS/Apple Silicon 上也指定 `linux/amd64`，因为这里下载的是 x86-64 sv2v。Apple Silicon 仿真执行会更慢。没有可用 Docker 时，可在 Linux x86-64 虚拟机/服务器中使用相同工具版本和工程命令。

```bash
# 课程工具链：Verilator、固定版本 Yosys/ABC、ASAP7、OpenSTA。
docker build --platform linux/amd64 --build-arg BUILD_JOBS=2 -t cpu2026 .
# 增加 JDK 21、Scala CLI 1.12.3、sv2v 0.0.13。
docker build --platform linux/amd64 -f Dockerfile.local -t cpu2026-local .
docker run --rm -it --platform linux/amd64 \
  -v "$PWD":/work -w /work \
  -v cpu2026-local-cache:/root/.cache \
  cpu2026-local bash
```

后续命令都在容器的 `/work` 中运行。首轮构建和依赖下载需要联网，后续重用镜像及缓存。新加的 `Dockerfile.local` 已检查命令和固定下载地址，但本次交接未重新构建镜像。

```bash
set -euo pipefail
java -version
scala-cli version
verilator --version
yosys -V
sv2v --version
sta -version
```

本检查点验证环境为 Scala 2.13.12、Chisel 6.4.0、firtool 1.62.0、Verilator 5.032；Docker 镜像为历史工具配置，本轮未重新构建镜像。Scala/Chisel 版本由源码 directives 指定，`--jvm system` 使用容器的 JDK 21。课程 Dockerfile 固定 Yosys commit `70a11c6bf0e8dd669f56c7da3587f78b405138e2` 和对应 ABC。

### OpenSTA 链接报 `lto1: internal compiler error`

若日志在 `[100%] Linking CXX executable sta` 后出现 `return_token, at opts-common.cc:2137`，这是 GCC 13 在 OpenSTA 的 LTO 链接过程中报内部错误。更新后的 Dockerfile 在检出固定版本 OpenSTA 后，显式禁用其 Release IPO/LTO，再正常执行 Release 构建。该版本 CMakeLists.txt 会覆盖命令行的 IPO 变量，单独添加 `-DCMAKE_INTERPROCEDURAL_OPTIMIZATION=OFF` 不足以关闭它。

使用包含修复的 Dockerfile 后重新执行上面的两条 `docker build` 命令即可；正常可复用未变化的缓存层，不需要 `--no-cache`。修复后的 OpenSTA 配置日志应显示 `IPO/LTO: disabled for CPU image (GCC 13 workaround)`。此改动只涉及 OpenSTA 工具构建，不改动 CPU RTL、Yosys/ABC 或工艺库。

## 2. 功能验证和性能回归

未修改 Chisel 时可以直接构建仿真器。修改后用以下命令重新生成与提交文件相同格式的 RTL。

```bash
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate -- --synth
```

构建并运行官方六个性能用例：

```bash
make build APPIMAGE= VERILATOR=verilator BUILD=build/local JOBS=2
make perf APPIMAGE= SIM=build/local/sim MAX_CYCLES=100000000 LATENCY=10 \
  | tee build/local/ipc.txt
```

默认集合由 `testcases/perf_*` 自动发现，包含且仅包含 `perf_median`、`perf_multiply`、`perf_qsort`、`perf_rsort`、`perf_towers` 和 `perf_vvadd`。`config.mk` 不再配置 correctness 程序作为默认 IPC benchmark。

`SIM=` 复用构建好的仿真器。使用 `LATENCY=10`、`MAX_CYCLES=100000000` 时，当前版本六项性能用例的几何平均 IPC 为 **1.11802941**。测试集固定在 `29f980727f7d99a1842a58f34091c7579ba3fe85`。逐项结果见[性能记录](../CPU-chisel/PERFORMANCE.md)。

只运行一个官方性能用例：

```bash
make perf APPIMAGE= SIM=build/local/sim Case=perf_qsort MAX_CYCLES=100000000 LATENCY=10
```

### 可选的内部统计

以下内部统计依赖 Verilator 保留的信号名和位布局。默认的综合版可能返回 `available=0` 或无分支样本，不能将缺失的计数解释为零。旧的 `CPU_STATS` 对打包 ROB 和发射缓冲区位宽的假设也不适用于当前版本。正确性检查、总周期数和 IPC 均不依赖这些统计。

#### 条件分支方向预测准确率

正常仿真器支持可选的 `PREDICTOR_STATS=1` 统计。下面命令使用相同官方六项和 `LATENCY=10`，检查退出答案并打印每项的已提交条件分支数、误预测数、taken 比例、local/gshare 准确率及 chooser 数据：

```bash
PREDICTOR_STATS=1 python3 - <<'PY'
import os, subprocess, sys
from pathlib import Path
sys.path.insert(0, str(Path('scripts').resolve()))
from oj_io import prepare_case, compare_output
sim = Path('build/local/sim').resolve()
for case in sorted(Path('testcases').glob('perf_*')):
    data, answer = prepare_case(case, 100000000, 10)
    run = subprocess.run([str(sim)], input=data, text=True,
                         capture_output=True, env=os.environ)
    assert run.returncode == 0 and compare_output(run.stdout, answer) is None
    print(case.name)
    print('\n'.join(x for x in run.stderr.splitlines() if x.startswith('PREDICTOR')))
PY
```

这些统计只覆盖已提交的**条件分支方向**，不包括 JAL/JALR 目标预测，也不直接表示 BTB 命中率。11 月 29 日 BTB 实验前后总方向准确率为 79.80% 与 79.83%，当时 `qsort` 为 71.46%，`towers` 为 65.13%；这是历史测量，不是本轮提前恢复版本的新预测准确率。因此当时 BTB 的 IPC 收益来自 fetch 目标重定向，而不是方向表准确率提高。

### 流水线观察与写回背压

将上面的统计命令前缀改成 `CPU_STATS=1 PREDICTOR_STATS=1`，并将最后的过滤条件改为 `x.startswith(('PIPELINE', 'PREDICTOR'))`，即可同时打印内部队列、load/replay、store 和写事务观察值。只使用 `scripts/testcase.py --kind perf` 会汇总 IPC 而不转发这些原始 stderr 行。计数按默认 16 项 ROB、4 个 LSU slot 定义；它们可重叠，`rob_unready` 是旁路前的寄存 ready，`issued` 包括错误路径，不能相加当作互斥停顿占比。标量化 RTL 若没有可访问字段会报告 `available=0`。

```bash
python3 tests/build_stress.py --verilator verilator --out build/stress-local --jobs 2
python3 tests/regression.py --sim build/stress-local/sim --stress
AXI_WRITE_DEPTH=4 python3 tests/regression.py --sim build/stress-local/sim --stress
AXI_WRITE_DEPTH=4 AXI_B_DELAY=1000 AXI_WRITE_ON_B=1 python3 tests/regression.py --sim build/stress-local/sim --stress
AXI_READ_DEPTH=1 python3 tests/regression.py --sim build/stress-local/sim --stress --seeds 0
AXI_READ_DEPTH=1 AXI_WRITE_DEPTH=4 AXI_B_DELAY=1000 AXI_WRITE_ON_B=1 \
  python3 tests/regression.py --sim build/stress-local/sim --stress --seeds 256
```

`AXI_WRITE_DEPTH` 控制从机允许的未完成写响应数，默认 1；`AXI_B_DELAY` 默认 LATENCY+1，再叠加随机延迟；设置 `AXI_WRITE_ON_B` 后内存直到 B 握手才更新，用于检测 load 是否越过尚未完成的写回。仿真器 stderr 的 `max_outstanding_writes` 是实际覆盖数，不能用配置深度代替。默认回归为 21 个程序、6,786 项检查。单个定向程序为 1,766 项。最后一组叠加读写限制，包含 257 个程序、66,022 项检查。

要核对预取合并、失效和总线覆盖，可用下面的命令直接读取压力仿真器的 stderr。计数器仅适用于默认的四取指 bank、四个 load 槽位和当前 RTL 信号布局。`available=0` 表示内部信号不可用。

```bash
PREFETCH_STATS=1 AXI_WRITE_ON_B=1 python3 - <<'PY'
import os, subprocess, sys
sys.path.insert(0, "tests")
from regression import directed, SUCCESS
image = directed().finish()
for seed, rd, wr, delay in [(20261213, 4, 4, 1000), (20261214, 1, 1, 12), (20261215, 8, 4, 150)]:
    env = dict(os.environ, AXI_READ_DEPTH=str(rd), AXI_WRITE_DEPTH=str(wr), AXI_B_DELAY=str(delay))
    result = subprocess.run(["build/stress-local/sim", str(seed)], input=image,
                            text=True, capture_output=True, env=env, check=True)
    assert result.stdout.strip() == str(SUCCESS)
    print(seed, result.stderr)
PY
```

正确性检查与上述六项性能统计分开：使用 CPU-Simulator 19 个既有测试中排除 `pi`、`qsort` 的 17 项，不添加新的 benchmark。`tests/regression.py` 中的定向和随机程序仅作功能回归：

```bash
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.CommitterTests
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.LsuTests
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.IssueTests
# 算术和保留站回归
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.ModuleTests
python3 tests/regression.py --sim build/local/sim
for case_dir in testcases/correctness_*; do
  case "${case_dir##*/}" in correctness_pi|correctness_qsort) continue ;; esac
  python3 scripts/testcase.py --kind correctness --case "${case_dir##*/}" \
    --sim build/local/sim --max-cycles 100000000 --latency 10
done
```

本版 `correctness_tak` 为 925,423 周期。Verilator 5.032 与 chiseltest 6 配合时，模块测试若缺少 `__pch.h.fast` 或 `__pch.h.slow`，可在命令前加 `MAKEFLAGS='VK_PCH_I_FAST= VK_PCH_I_SLOW='`。本轮四个模块测试入口均通过。

### 复核访存转发和脏行回写

在上文普通和背压仿真器构建完成后执行以下命令。每个程序随机交错同组地址上的读写和错误路径 store。带 `--memory --stress` 时，脚本依次切换 1、2、4、8 个在途读请求和 1、40、1,000 周期的写响应延迟，写响应握手时更新内存。

```bash
python3 tests/regression.py --sim build/local/sim --memory --seeds 12
python3 tests/regression.py --sim build/stress-local/sim --memory --stress --seeds 24
```

## 3. 整机面积

使用与课程 `MODE=opt` 相同的扁平化、单元库、FakeRAM 和 ABC 映射命令。面积流程只需要 Yosys、ABC、sv2v 和五个 ASAP7 RVT TT 库文件，无须安装 OpenSTA。

```bash
scala-cli run CPU-chisel --server=false --jvm system -M cpu2026.Generate -- --synth
python3 tests/measure_area.py --mode opt \
  --filelist build/area-input/filelist.f --out build/area \
  --yosys yosys --abc yosys-abc --sv2v sv2v --asap7-lib /opt/asap7/lib
cmp build/area/opt/student_top.v verilog/generated/student_top.sv
python3 - <<'PYCODE'
import json
from pathlib import Path
a = json.loads(Path("build/area/opt/report.json").read_text())["area"]
for k in ("combinational_area_um2", "sequential_area_um2", "sram_area_um2", "area_um2"):
    print(k, round(a[k], 2))
print("remaining_um2", round(36000 - a["area_um2"], 2))
PYCODE
```

`--synth` 从 Chisel 生成无聚合的 `build/area-input/student_top.sv`，再通过 `sv2v -D SYNTHESIS` 写入 `verilog/generated/student_top.sv`。单独传 `--area` 只生成前者和对应的 filelist。不传参数会生成保留聚合类型的调试 RTL 并覆盖提交路径，之后需要重跑 `--synth` 才能复现本次测试。

`report.json` 中的 `area_um2` 已包含 SRAM。脚本先检查映射网表，再独立逐实例求和并与 Yosys 统计核对。`--prepare-only` 会停在生成综合脚本的步骤，单独从 `ram/manifest.json` 只能估算存储宏面积。每次运行用独立输出目录，避免多份映射争用内存。

### 诊断映射

如果默认综合长时间停在 `&dch -f`，可用 `constrained-nodch` 对比两版 RTL。它在 Yosys 0.63 的默认 ABC 脚本中仅跳过等价选择生成 `&dch -f`。映射保留课程的驱动单元、5 fF 负载、`buffer`、`upsize` 和 `dnsize`。如需正式结果，请用下一节的 `make synth MODE=opt`。内存紧张时依次运行。

```bash
python3 tests/measure_area.py --mode constrained-nodch --sta sta \
  --filelist build/area-input/filelist.f --out build/area \
  --yosys yosys --abc yosys-abc --sv2v sv2v --asap7-lib /opt/asap7/lib
cmp build/area/constrained-nodch/student_top.v verilog/generated/student_top.sv
python3 - <<'PYCODE'
import json
from pathlib import Path
r = json.loads(Path("build/area/constrained-nodch/report.json").read_text())
print("Diagnostic", r["area"]["area_um2"], r["timing"]["estimated_fmax_mhz"])
PYCODE
```

旧版 `flat-nodch` 和 `flat-nf` 保留用于复查历史数字。二者均未提供 ABC 的 `-constr`，后者还省略了大部分逻辑优化。这些网表的时序不能代表课程预估主频。

### 课程时序检查

课程的完整流程可以直接使用仓库中的 `verilog/filelist.f`。安装 OpenSTA 后运行以下命令。

```bash
mkdir -p build
make synth APPIMAGE= YOSYS=yosys ABC=yosys-abc STA=sta \
  ASAP7_LIB=/opt/asap7/lib FILELIST=verilog/filelist.f \
  SYNTH_OUT=build/local-synth MODE=opt CLOCK_PERIOD_NS=2.0 \
  | tee build/local-synth.log
```

完成后查看 `build/local-synth/opt/report.json` 和 `timing.rpt`。本分支对齐[课程框架 302f0cf](https://github.com/ACMClassCourse-2025/RISC-V-CPU-2026/tree/302f0cf3cccdaa5de084a2120e0d950c663e4cf5) 的综合入口。检查 `abc_constraints.driving_cell` 为 `INVx1_ASAP7_75t_R`，`output_load_ff` 为 5。2 ns 是综合目标。OpenSTA 在 ASAP7 RVT TT 与 FakeRAM 库上，采用 0.05 ns 时钟不确定度、0.05 ns 时钟转换时间、0.2 ns 最大输入输出延迟、5 fF 输出负载。按建立时间、最小脉宽和最小周期检查二分搜索可行周期，精度为 0.001 ns。使用报告的 `timing.estimated_fmax_mhz` 判定是否严格超过 500 MHz，其值为 1000 除以 `timing.minimum_period_ns`。测试记录见 [PERFORMANCE.md](../CPU-chisel/PERFORMANCE.md)。

### 复核 500 MHz 下的所有建立时间终点

以下命令复用上一步的网表、库和时钟约束，为每个终点保留一条最慢路径。报告写入单独的临时子目录。本次运行得到 24,364 个通过的终点，0 个违例，最差建立裕量为 +0.149610 ns。严格超过 500 MHz 还需要检查课程二分搜索返回的主频。

```bash
python3 - <<'PYCODE'
from pathlib import Path
import hashlib, json, subprocess, tempfile

q = Path("build/local-synth/opt").resolve()
report = json.loads((q / "report.json").read_text())
timing = report["timing"]
assert report["mode"] == "opt" and timing["clock_period_ns"] == 2.0
assert report["inputs"][0]["sha256"] == hashlib.sha256(Path("verilog/generated/student_top.sv").read_bytes()).hexdigest()
out = Path(tempfile.mkdtemp(prefix="check500-", dir=q))
# 复用课程生成的加载脚本和约束，切换到独立的报告目录。
load = (q / "timing.tcl").read_text().split('source "')[0]
constraints = Path("scripts/timing.tcl").read_text().split("set target_slack [worst_setup]")[0]
check = load + f'set report_dir "{out}"\n' + constraints + """
set slack [worst_setup]
set clocks_ok [clock_checks_pass]
report_checks -path_delay max -group_path_count 45000 -endpoint_path_count 1 -format end -digits 4 > $report_dir/endpoints.rpt
set f [open $report_dir/check.txt w]
puts $f "$clock_period $slack $clocks_ok"
close $f
} message]} {
    puts stderr $message
    exit 1
}
exit 0
"""
(out / "run.tcl").write_text(check)
subprocess.run(["sta", "-no_init", "-exit", str(out / "run.tcl")], check=True)
period, slack, clocks = (out / "check.txt").read_text().split()
paths = (out / "endpoints.rpt").read_text()
met, failed = paths.count("(MET)"), paths.count("(VIOLATED)")
print("MET", met, "VIOLATED", failed, "slack (ns)", slack, "reports", out)
assert float(period) == 2 and abs(float(slack) - timing["worst_setup_slack_ns"]) < 0.000002
assert 0 < met < 45000 and not failed and float(slack) >= 0 and int(clocks)
assert timing["estimated_fmax_mhz"] > 500
PYCODE
```

### 单独复核 300 MHz

用原版 `timing.py` 和 `timing.tcl`，在上一步按 2 ns 综合的 `opt` 网表上检查 300 MHz。提交 `b81b5a7` 的最差建立裕量为 +0.854166 ns。此操作会创建临时子目录，用于保存复核报告，原有的 2 ns 报告保留。

```bash
python3 - <<'PYCODE'
from pathlib import Path
import hashlib, json, shutil, sys, tempfile
sys.path.insert(0, "scripts")
from timing import analyze

q = Path("build/local-synth/opt").resolve()
report = json.loads((q / "report.json").read_text())
assert report["mode"] == "opt" and report["timing"]["clock_period_ns"] == 2.0
assert report["inputs"][0]["sha256"] == hashlib.sha256(Path("verilog/generated/student_top.sv").read_bytes()).hexdigest()
assert report["abc_constraints"] == {"driving_cell": "INVx1_ASAP7_75t_R", "output_load_ff": 5.0}
libs = []
for lib in report["libraries"]:
    path = Path(lib["path"]).resolve()
    assert hashlib.sha256(path.read_bytes()).hexdigest() == lib["sha256"]
    libs.append(path)

out = Path(tempfile.mkdtemp(prefix="check300-", dir=q))
(out / "mapped.v").symlink_to(q / "mapped.v")
timing = analyze(shutil.which("sta"), out, libs, 1000 / 300, "clock")
slack = timing["worst_setup_slack_ns"]
print("Mode", report["mode"], "slack (ns)", slack, "reports", out)
clocks_ok = "VIOLATED" not in (out / "clock_checks.rpt").read_text()
raise SystemExit(0 if slack is not None and slack >= 0 and clocks_ok else 1)
PYCODE
```

### 同时验证三项门槛

同一份 RTL 在课程默认 `opt` 流程下的估算主频为 **540.37 MHz**，六项性能测试的几何平均 IPC 为 **1.11802941**，含 SRAM 总面积为 **28,520.43 µm²**。三项均达标。

以下命令使用本分支提交的单文件 RTL。在同一目录构建仿真器、运行全部六个性能用例并执行课程默认综合。它按每项的整数指令数和周期数重新计算几何平均值。同时显示 300 MHz 的阶段结果。最终检查仍要求 IPC > 1.1、含 SRAM 面积 < 36,000 µm²、主频 > 500 MHz。任一指标未达最终要求、报告缺失或 RTL 哈希不同都会返回非零退出码。

```bash
set -euo pipefail
out=$(mktemp -d)
export out
sha256sum verilog/generated/student_top.sv > "$out/input.sha256"
make build APPIMAGE= VERILATOR=verilator FILELIST=verilog/filelist.f BUILD="$out/sim-build" JOBS=2
python3 scripts/testcase.py --kind perf --sim "$out/sim-build/sim" \
  --max-cycles 100000000 --latency 10 | tee "$out/perf.txt"
make synth APPIMAGE= YOSYS=yosys ABC=yosys-abc STA=sta \
  ASAP7_LIB=/opt/asap7/lib FILELIST=verilog/filelist.f \
  SYNTH_OUT="$out/synth" MODE=opt CLOCK_PERIOD_NS=2.0
sha256sum -c "$out/input.sha256"
python3 - <<'PY'
from pathlib import Path
from statistics import geometric_mean
import json, math, os

out = Path(os.environ["out"])
rows = [s.split() for s in (out / "perf.txt").read_text().splitlines()
        if s.startswith("perf_")]
expected = {"perf_median", "perf_multiply", "perf_qsort", "perf_rsort",
            "perf_towers", "perf_vvadd"}
if len(rows) != 6 or {row[0] for row in rows} != expected:
    raise SystemExit("需要完整的六项性能结果")
ipc = geometric_mean(int(r[1]) / int(r[2]) for r in rows)
report = json.loads((out / "synth/opt/report.json").read_text())
digest = (out / "input.sha256").read_text().split()[0]
if report["mode"] != "opt" or report["inputs"][0]["sha256"] != digest:
    raise SystemExit("请检查综合模式和输入 RTL")
if report.get("abc_constraints") != {"driving_cell": "INVx1_ASAP7_75t_R", "output_load_ff": 5.0}:
    raise SystemExit("缺少课程 ABC 约束或驱动、负载配置不同")
area = report["area"]["area_um2"]
timing = report["timing"]
freq = timing["estimated_fmax_mhz"]
print("IPC", ipc, "area (um^2)", area, "Fmax (MHz)", freq, "reports", out)
valid = (timing["timing_analyzed"] and timing["clock_period_ns"] == 2.0
         and all(v is not None and math.isfinite(v) for v in (ipc, area, freq))
         and ipc > 1.1 and 0 < area < 36000)
print("300 MHz milestone", valid and freq >= 300)
print("All final targets", valid and freq > 500)
raise SystemExit(0 if valid and freq > 500 else 1)
PY
```

## 4. 可续跑的层次化面积流程（可选）

下列旧工具可在资源受限时分阶段分析。保留层次会改变跨模块的优化机会，所得面积与 `MODE=opt` 需分别记录。下面的命令不运行 OpenSTA。

```bash
scala-cli run CPU-chisel tests/GenerateArea.scala --server=false --jvm system \
  -M cpu2026.GenerateArea -- build/local-area-input
python3 tests/measure_area.py --mode hierarchy --prepare-only \
  --filelist build/local-area-input/filelist.f --out build/local-area \
  --yosys yosys --abc yosys-abc --sv2v sv2v --asap7-lib /opt/asap7/lib
python3 tests/resume_area.py \
  --script build/local-area/hierarchy/synth.ys --yosys yosys --stop-before-techmap
python3 tests/hierarchical_area.py \
  --script build/local-area/hierarchy/synth.ys --yosys yosys --abc-limit 0
python3 tests/parallel_area.py \
  --script build/local-area/hierarchy/synth.ys --yosys yosys --abc-prefix 0 --jobs 2
```

资源紧张可将最后一步改为 `--jobs 1`；也可使用 `hierarchical_area.py` 不带 `--abc-limit` 完成全串行流程。不要在相同输出目录并发运行两个驱动脚本。

并行流程成功后，报告为 `build/local-area/hierarchy/parallel-result/report.json`，网表为同目录 `mapped.v`。串行输出到 `module-result/`。临时文件或单模块映射成功不代表已获得总面积。

同目录、相同输入和工具下，重跑对应续跑命令会校验并复用检查点。不要换路径后手改签名强行复用；更换源码、工具或工作目录时请换新输出目录从头开始。不要对已有续跑目录重跑准备命令，以免覆盖输入。
