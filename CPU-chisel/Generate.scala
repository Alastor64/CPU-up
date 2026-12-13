package cpu2026
import java.nio.file.{Files,Paths}
import _root_.circt.stage.ChiselStage
object Generate extends App {
  // --area leaves scalar Chisel RTL in build. --synth also normalizes it
  // and installs that exact input for both the simulator and course Yosys.
  val synth=args.contains("--synth")
  val areaInput=synth || args.contains("--area")
  val generated=Paths.get(if(areaInput) "build/area-input" else "verilog/generated")
  Files.createDirectories(generated)
  ChiselStage.emitSystemVerilogFile(new StudentTop,
    args=Array("--target-dir",generated.toString),
    firtoolOpts=Array("--disable-all-randomization","--mlir-disable-threading",
      (if(areaInput) "--preserve-aggregate=none" else "--preserve-aggregate=all"),"--strip-debug-info","--lowering-options=disallowLocalVariables"))
  val rtl=generated.resolve("student_top.sv")
  Files.write(rtl,(new String(Files.readAllBytes(rtl),"UTF-8").trim+"\n").getBytes("UTF-8"))
  val filelist=if(areaInput) generated.resolve("filelist.f") else Paths.get("verilog/filelist.f")
  Files.write(filelist,(if(areaInput) "student_top.sv\n" else "generated/student_top.sv\n").getBytes("UTF-8"))
  if(synth){
    val proc=new ProcessBuilder("sv2v","-D","SYNTHESIS",rtl.toString)
      .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val content=proc.getInputStream.readAllBytes()
    require(proc.waitFor()==0 && content.nonEmpty,"sv2v failed to generate synthesis RTL")
    val target=Paths.get("verilog/generated/student_top.sv")
    Files.createDirectories(target.getParent)
    Files.write(target,content)
    Files.write(Paths.get("verilog/filelist.f"),"generated/student_top.sv\n".getBytes("UTF-8"))
    println(s"Generated $target")
  }else println(s"Generated $rtl")
}
