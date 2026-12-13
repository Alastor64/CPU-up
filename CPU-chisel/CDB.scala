//> using scala 2.13.12
//> using jvm 17
//> using dep org.chipsalliance::chisel:6.4.0
//> using plugin org.chipsalliance:::chisel-plugin:6.4.0
//> using dep edu.berkeley.cs::chiseltest:6.0.0
//> using options -unchecked -deprecation -feature -language:reflectiveCalls
// Unused imports in the draft are not compilation errors.

package CDB
import chisel3._
import Config.CPUConfig.tagBits
import chiseltest._
import chiseltest.RawTester.test
import chisel3.util._
import _root_.circt.stage.ChiselStage

class CDB extends Bundle{
    val valid = Bool()
    val id = UInt(tagBits.W)
    val dest = SInt(32.W)
    val value = UInt(32.W)
}
