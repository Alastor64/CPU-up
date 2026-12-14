//> using scala 2.13.12
//> using jvm 17
//> using dep org.chipsalliance::chisel:6.4.0
//> using plugin org.chipsalliance:::chisel-plugin:6.4.0
//> using dep edu.berkeley.cs::chiseltest:6.0.0
//> using options -unchecked -deprecation -feature -language:reflectiveCalls
// Unused imports in the draft are not compilation errors.
package Executer

import Op._
import RS._
import ROB._
import CDB._
import Config.CPUConfig._
import chisel3._
import chisel3.util._
import chiseltest._
import chiseltest.RawTester.test
import _root_.circt.stage.ChiselStage

class Adder extends Module {
  val io = IO(new Bundle {
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(32.W))
    val sum = Output(UInt(32.W))
    val cout = Output(Bool())
  })
  val p= Wire(Vec(63,Bool()))
  val g= Wire(Vec(63,Bool()))
  val c= Wire(Vec(32,Bool()))
  for (i<-0 until 32){
    p(i):=io.a(i)^io.b(i)
    g(i):=io.a(i)&io.b(i)
  }
  var offset1=32
  var offset2=0
  for (w<-4 to 0 by -1){
    for (i<-0 until (1<<w)){
      p(i+offset1):=p(i*2+offset2)&p(i*2+offset2+1)
      g(i+offset1):=g(i*2+offset2+1)|(p(i*2+offset2+1)&g(i*2+offset2))
    }
    offset2=offset1
    offset1+=(1<<w)

  }
  var offset=62
  c(0):=false.B
  for (w<-4 to 0 by -1){
    for (i<-(32-(1<<(w+1))) to 0 by -(1<<(w+1))){
      offset-=2
      c(i+(1<<w)):=g(offset)|(p(offset)&c(i))
    }
  }
  val pBits = p.asUInt
  val cBits = c.asUInt
  io.cout := g(62)
  io.sum := pBits(31, 0) ^ cBits  
}

class LShifter extends Module{
    val io = IO(new Bundle {
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(5.W))
    val c = Output(UInt(32.W))
  })
  val a1,a2,a3,a4=Wire(UInt(32.W))
  a1:=Mux(io.b(0),Cat(io.a(30,0),0.U(1.W)),io.a)
  a2:=Mux(io.b(1),Cat(a1(29,0),0.U(2.W)),a1)
  a3:=Mux(io.b(2),Cat(a2(27,0),0.U(4.W)),a2)
  a4:=Mux(io.b(3),Cat(a3(23,0),0.U(8.W)),a3)
  io.c:=Mux(io.b(4),Cat(a4(15,0),0.U(16.W)),a4)
}

class RShifter extends Module{
    val io = IO(new Bundle {
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(5.W))
    val signed = Input(Bool())
    val c = Output(UInt(32.W))
  })
  val a1,a2,a3,a4=Wire(UInt(32.W))
  when (io.signed&io.a(31))
  {
        a1:=Mux(io.b(0),Cat(1.U(1.W),io.a(31,1)),io.a)
        a2:=Mux(io.b(1),Cat(3.U(2.W),a1(31,2)),a1)
        a3:=Mux(io.b(2),Cat(15.U(4.W),a2(31,4)),a2)
        a4:=Mux(io.b(3),Cat(255.U(8.W),a3(31,8)),a3)
        io.c:=Mux(io.b(4),Cat(65535.U(16.W),a4(31,16)),a4)
  }.otherwise{
        a1:=Mux(io.b(0),Cat(0.U(1.W),io.a(31,1)),io.a)
        a2:=Mux(io.b(1),Cat(0.U(2.W),a1(31,2)),a1)
        a3:=Mux(io.b(2),Cat(0.U(4.W),a2(31,4)),a2)
        a4:=Mux(io.b(3),Cat(0.U(8.W),a3(31,8)),a3)
        io.c:=Mux(io.b(4),Cat(0.U(16.W),a4(31,16)),a4)
  }
}

class Subtracter extends Module{
  val io = IO(new Bundle {
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(32.W))
    val c = Output(UInt(32.W))
  })
  val p= Wire(Vec(63,Bool()))
  val g= Wire(Vec(63,Bool()))
  val c= Wire(Vec(32,Bool()))
  for (i<-0 until 32){
    p(i):=io.a(i)^(!io.b(i))
    g(i):=io.a(i)&(!io.b(i))
  }
  var offset1=32
  var offset2=0
  for (w<-4 to 0 by -1){
    for (i<-0 until (1<<w)){
      p(i+offset1):=p(i*2+offset2)&p(i*2+offset2+1)
      g(i+offset1):=g(i*2+offset2+1)|(p(i*2+offset2+1)&g(i*2+offset2))
    }
    offset2=offset1
    offset1+=(1<<w)

  }
  var offset=62
  c(0):=true.B
  for (w<-4 to 0 by -1){
    for (i<-(32-(1<<(w+1))) to 0 by -(1<<(w+1))){
      offset-=2
      c(i+(1<<w)):=g(offset)|(p(offset)&c(i))
    }
  }
  val pBits = p.asUInt
  val cBits = c.asUInt
  io.c := pBits(31, 0) ^ cBits  
}


class Comparer extends Module{//returns 1 if a>=b
    val io = IO(new Bundle {
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(32.W))
    val signed = Input(Bool())
    val c = Output(Bool())
  })
  val eq = (io.a===io.b)
  val reverted = io.signed&io.a(31)
  val sub=Module(new Subtracter)
  sub.io.a:=io.a
  sub.io.b:=io.b
  io.c:=Mux(io.a(31) =/= io.b(31), Mux(io.signed,!io.a(31),io.a(31)),!sub.io.c(31)) | eq
}

class Mult extends Module{
    val io = IO(new Bundle {
    val valid = Input(UInt(32.W))
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(32.W))
    val op = Input(Bool())//select lower 32 bits or higher 32 bits, 0 for low and 1 for high

    val clear_valid = Input(Bool())
    val ready = Output(UInt(32.W))
    val c = Output(UInt(32.W))
    val low_nonzero = Output(Bool())
    val received = Output(UInt(32.W))
    })
    val aL=io.a(15,0)
    val aH=io.a(31,16)
    val bL=io.b(15,0)
    val bH=io.b(31,16)
    val p00 = RegNext(aL * bL)
    val p01 = RegNext(aL * bH)
    val p10 = RegNext(aH * bL)
    val p11 = RegNext(aH * bH)
    val adder1=Module(new Adder)
    val adder2=Module(new Adder)
    val adder3=Module(new Adder)
    val adder4=Module(new Adder)

    val received = RegInit(0.U(32.W))
    val ready1 = RegInit(0.U(32.W))
    val ready2 = RegInit(0.U(32.W))
    adder1.io.a:=p00
    adder1.io.b:=Cat(p01(15,0),0.U(16.W))
    adder3.io.a:=p11
    adder3.io.b:=Cat(0.U(16.W),p01(31,16))

    adder2.io.a:=RegNext(adder1.io.sum)
    adder2.io.b:=Cat(RegNext(p10(15,0)),0.U(16.W))
    adder4.io.a:=RegNext(adder3.io.sum + adder1.io.cout)
    adder4.io.b:=Cat(0.U(16.W),RegNext(p10(31,16)))

    io.c:=Mux(RegNext(RegNext(io.op)),adder4.io.sum + adder2.io.cout,adder2.io.sum)
    io.low_nonzero := adder2.io.sum =/= 0.U
    io.received := received
    io.ready := ready2
    when (io.clear_valid)
    {
      received:=0.U
      ready1:=0.U
      ready2:=0.U
    }.otherwise
    {
      received:=io.valid
      io.received:=received
      ready1:=io.valid
      ready2:=ready1
      io.ready:=ready2
  }
}


class Divider extends Module{//unsigned
  val io = IO(new Bundle {
    val valid = Input(UInt(32.W))
    val a  = Input(UInt(32.W))
    val b  = Input(UInt(32.W))
    val op = Input(Bool())//select quotient or remainder, 1 for quotient and 0 for remainder

    val clear_valid = Input(Bool())

    val ready = Output(UInt(32.W))//which alu
    val c = Output(UInt(32.W))
    val received = Output(UInt(32.W))
    })
    // Hold one request and reuse a single restoring step for all 32 bits.
    // A waiting ALU holds its request until the registered acceptance pulse.
    val remaining=RegInit(0.U(6.W))
    val quotient=Reg(UInt(32.W))
    val divisor=Reg(UInt(32.W))
    val remainder=Reg(UInt(32.W))
    val owner=Reg(UInt(32.W))
    val wantQuotient=Reg(Bool())
    val received=RegInit(0.U(32.W))
    val trial=Cat(remainder,quotient(31))
    val difference=trial -& divisor
    val take = !difference(33)
    val nextR=Mux(take,difference(31,0),trial(31,0))
    val nextQ=Cat(quotient(30,0),take)
    io.ready:=Mux(remaining===1.U && !io.clear_valid,owner,0.U)
    io.c:=Mux(wantQuotient,nextQ,nextR)
    io.received:=received
    received:=0.U
    when(io.clear_valid){
      remaining:=0.U
    }.elsewhen(remaining>1.U){
      remaining:=remaining-1.U
      remainder:=nextR
      quotient:=nextQ
    }.elsewhen(io.valid=/=0.U){
      received:=io.valid
      remaining:=32.U
      owner:=io.valid
      wantQuotient:=io.op
      quotient:=io.a
      divisor:=io.b
      remainder:=0.U
    }.otherwise{
      remaining:=0.U
    }
}



class Executer(val memoryOrdering:Boolean=false) extends Module{
  val io = IO(new Bundle {
    val valid_num = Input(UInt(32.W))
    val rs = Input(Vec(issueWidth,new RS))
    val cdbs = Input(Vec(ALU_NUM+2,new CDB))

    val clear_valid = Input(Bool())
    val clear_id = Input(SInt(prodBits.W))
    val squash_valid = Input(Bool())

    val out_cdb = Output(new CDB)
    val out_space = Output(UInt(32.W))
  })
  val l = RegInit(0.U(rsBits.W))
  val r = RegInit(0.U(rsBits.W))
  val rss = Reg(Vec(RSWidth, new RS()))
  val cur_rs = Reg(new RS)
  val in_process=RegInit(false.B)
  val temp_rs=WireDefault(0.U.asTypeOf(new RS))
  val out_cdb = WireDefault(0.U.asTypeOf(new CDB))
  val can_issue = WireInit(VecInit(Seq.fill(RSWidth)(true.B)))
  val woken = WireDefault(rss)
  val selected_offset = WireDefault(0.U(rsBits.W))
  rss := woken

  io.out_space:= (RSWidth-1).U-(r-l)
  io.out_cdb:=out_cdb
  val start_process=Wire(Bool())//for telling subclasses to execute rs
  start_process:=false.B
  //find new instruction to execute
  when (io.clear_valid===true.B){//flush
    l:=0.U
    r:=0.U
    in_process:=false.B
  }.otherwise{
    // Each live tag has a single producer. Compare wakeup tags in
    // parallel and select the corresponding operand without a priority chain.
    for (j<-0 until RSWidth) {
      val left=io.cdbs.map(c=>c.valid && rss(j).q1===c.id.zext)
      val right=io.cdbs.map(c=>c.valid && rss(j).q2===c.id.zext)
      when ((j.U(rsBits.W)-l)<(r-l)){
        when(left.reduce(_||_)){
          woken(j).q1:=(-1).S
          woken(j).v1:=Mux1H(left,io.cdbs.map(_.value))
        }
        when(right.reduce(_||_)){
          woken(j).q2:=(-1).S
          woken(j).v2:=Mux1H(right,io.cdbs.map(_.value))
        }
      }
    }
    for (i<-0 until issueWidth){//receiving RS
      for (j <- 0 until RSWidth) {
        when (i.U<io.valid_num && ringIndex(r,i.U)===j.U){ rss(j):=io.rs(i) }
      }
    }
    r:=r+io.valid_num
    when (in_process===false.B && !io.squash_valid)
    {
      if(!memoryOrdering){
        // Rotate readiness bits, then read the selected wide RS payload once.
        val ready=VecInit((0 until RSWidth).map(j=>
          woken(j).q1===(-1).S && woken(j).q2===(-1).S))
        val eligible=VecInit((0 until RSWidth).map(i=>
          i.U<(r-l) && ready(ringIndex(l,i.U)) && can_issue(i)))
        val offset=PriorityEncoder(eligible.asUInt)
        when(eligible.asUInt.orR){
          val chosen=woken(ringIndex(l,offset))
          temp_rs:=chosen
          cur_rs:=chosen
          selected_offset:=offset
          l:=l+1.U
          start_process:=true.B
        }
      }else{
        // Compare low address bits before wakeup. Unknown bases stall
        // younger loads. A low-byte alias may stall a disjoint access, but
        // no actual byte overlap can escape this test, even across a page.
        val queue=(0 until RSWidth-1).map(i=>rss(ringIndex(l,i.U)))
        def size(op:OP_TYPE.Type,byte:Seq[OP_TYPE.Type],half:Seq[OP_TYPE.Type],word:OP_TYPE.Type):UInt=
          Mux(op===word,4.U,Mux(half.map(op===_).reduce(_||_),2.U,
            Mux(byte.map(op===_).reduce(_||_),1.U,0.U)))
        val loads=queue.map(x=>size(x.type_,Seq(OP_TYPE.OP_LB,OP_TYPE.OP_LBU),
          Seq(OP_TYPE.OP_LH,OP_TYPE.OP_LHU),OP_TYPE.OP_LW))
        val stores=queue.map(x=>size(x.type_,Seq(OP_TYPE.OP_SB),Seq(OP_TYPE.OP_SH),OP_TYPE.OP_SW))
        val loadLow=queue.map(x=>x.v1(7,0)+x.v2(7,0))
        val storeLow=queue.map(x=>x.v1(7,0)+x.dest.asUInt(7,0))
        // LSU address generation starts from registered operands. A newly
        // woken head can still take the immediate cache path next cycle.
        val ready=rss.map(x=>x.q1===(-1).S && x.q2===(-1).S)
        val eligible=VecInit(queue.indices.map { i =>
          val block=(0 until i).map { j =>
            val conflict=(loadLow(i)-storeLow(j))<stores(j) || (storeLow(j)-loadLow(i))<loads(i)
            stores(j)=/=0.U && (queue(j).q1=/=(-1).S || queue(i).q1=/=(-1).S || conflict)
          }.foldLeft(false.B)(_||_)
          i.U<(r-l) && VecInit(ready)(ringIndex(l,i.U)) && can_issue(i) && (loads(i)===0.U || !block)
        })
        val offset=PriorityEncoder(eligible.asUInt)
        when(eligible.asUInt.orR){
          temp_rs:=rss(ringIndex(l,offset))
          selected_offset:=offset
          l:=l+1.U
          start_process:=true.B
        }
      }
    }
  }
  for (j <- 0 until RSWidth) {
    when(start_process && (j.U(rsBits.W)-l-1.U)<selected_offset){
      rss(j):=woken((j+RSWidth-1)%RSWidth)
    }
  }
  when(io.squash_valid && !io.clear_valid){
    // Queue compaction preserves program order, so younger entries form a suffix.
    // Wakeups of retained entries still happen in the recovery cycle.
    val keep=VecInit((0 until RSWidth).map{index=>
      (index.U(rsBits.W)-l)<(r-l) && !older(io.clear_id.asUInt,rss(index).id)
    })
    r:=l+PopCount(keep)
  }

}

class ALU(val id: Int) extends Executer {
  val aluIO= IO(new Bundle {
    val mult_valid = Input(UInt(32.W))
    val mult_res = Input(UInt(32.W))
    val mult_low_nonzero = Input(Bool())
    val mult_received = Input(UInt(32.W))
    
    val div_valid = Input(UInt(32.W))
    val div_res = Input(UInt(32.W))
    val div_received = Input(UInt(32.W))

    val out_mult_a = Output(UInt(32.W))
    val out_mult_b = Output(UInt(32.W))
    val out_mult_op = Output(Bool())
    val out_mult_valid = Output(Bool())

    val out_div_a = Output(UInt(32.W))
    val out_div_b = Output(UInt(32.W))
    val out_div_op = Output(Bool())
    val out_div_valid = Output(Bool())
  })
  aluIO.out_mult_a:=0.U
  aluIO.out_mult_b:=0.U
  aluIO.out_mult_op:=false.B
  aluIO.out_div_a:=0.U
  aluIO.out_div_b:=0.U
  aluIO.out_div_op:=false.B
  aluIO.out_mult_valid:=false.B
  aluIO.out_div_valid:=false.B
  val temp_out_mult_a=Reg(UInt(32.W))
  val temp_out_mult_b=Reg(UInt(32.W))
  val temp_out_mult_op=Reg(Bool())
  val temp_out_mult_valid=RegInit(false.B)
  val temp_out_div_a=Reg(UInt(32.W))
  val temp_out_div_b=Reg(UInt(32.W))
  val temp_out_div_op=Reg(Bool())
  val temp_out_div_valid=RegInit(false.B)

  val res= WireDefault(0.U(32.W))
  val isMulDiv=Wire(Bool())
  isMulDiv:=false.B
  val waiting=RegInit(false.B)
  val discard=RegInit(false.B)
  val sgn = RegInit(false.B)//for mul and div
  when (io.clear_valid===true.B){
    waiting:=false.B
    discard:=false.B
  }.otherwise{
  val squash_current=io.squash_valid && in_process && older(io.clear_id.asUInt,cur_rs.id)
  when(squash_current){discard:=true.B}
  when (in_process===true.B)
  {
      when (waiting===true.B)
      {
        when (aluIO.mult_received===(id+1).U||aluIO.div_received===(id+1).U){
            waiting:=false.B
          }.otherwise{//keep sending
            aluIO.out_mult_a:=temp_out_mult_a
            aluIO.out_mult_b:=temp_out_mult_b
            aluIO.out_mult_op:=temp_out_mult_op
            aluIO.out_mult_valid:=temp_out_mult_valid
            aluIO.out_div_a:=temp_out_div_a
            aluIO.out_div_b:=temp_out_div_b
            aluIO.out_div_op:=temp_out_div_op
            aluIO.out_div_valid:=temp_out_div_valid
          }
      }.otherwise{//other operations
        when (aluIO.mult_valid===(id+1).U)
        {
          io.out_cdb.valid:=true.B
          io.out_cdb.id:=cur_rs.id
          io.out_cdb.dest:=cur_rs.dest
          io.out_cdb.value:=Mux(sgn,~aluIO.mult_res + Mux(temp_out_mult_op, !aluIO.mult_low_nonzero, true.B),aluIO.mult_res)
          in_process:=false.B
        }.elsewhen (aluIO.div_valid===(id+1).U)
        {
          io.out_cdb.valid:=true.B
          io.out_cdb.id:=cur_rs.id
          io.out_cdb.dest:=cur_rs.dest
          io.out_cdb.value:=Mux(sgn,~aluIO.div_res+1.U,aluIO.div_res)
          in_process:=false.B
        }
    }
  }
  when (start_process===true.B){
    discard:=false.B
    temp_out_mult_valid:=false.B
    temp_out_div_valid:=false.B
    switch (temp_rs.type_){
      is(OP_TYPE.OP_ADD){
        res:=temp_rs.v1+temp_rs.v2
      }
      is(OP_TYPE.OP_SUB){
        res:=temp_rs.v1-temp_rs.v2
      }
      is (OP_TYPE.OP_AND){
        res:=temp_rs.v1&temp_rs.v2
      }
      is (OP_TYPE.OP_OR){
        res:=temp_rs.v1|temp_rs.v2
      }
      is (OP_TYPE.OP_XOR){
        res:=temp_rs.v1^temp_rs.v2
      }
      is (OP_TYPE.OP_SLL){
        res:=(temp_rs.v1<<(temp_rs.v2(4,0)))(31,0)
      }
      is (OP_TYPE.OP_SRL){
        res:=(temp_rs.v1>>(temp_rs.v2(4,0)))
      }
      is (OP_TYPE.OP_SRA){
        res:=(temp_rs.v1.asSInt>>(temp_rs.v2(4,0))).asUInt
      }
      is (OP_TYPE.OP_SLT){
        res:=Mux(temp_rs.v1.asSInt<temp_rs.v2.asSInt,1.U,0.U)
      }
      is (OP_TYPE.OP_SLTU){
        res:=Mux(temp_rs.v1<temp_rs.v2,1.U,0.U)
      }
      is (OP_TYPE.OP_ADDI){
        res:=(temp_rs.v1.asSInt+temp_rs.v2(11,0).asSInt).asUInt
      }
      is (OP_TYPE.OP_ANDI){
        res:=temp_rs.v1 & Cat(Fill(20, temp_rs.v2(11)), temp_rs.v2(11,0))
      }
      is (OP_TYPE.OP_ORI){
        res:=temp_rs.v1 | Cat(Fill(20, temp_rs.v2(11)), temp_rs.v2(11,0))
      }
      is (OP_TYPE.OP_XORI){
        res:=temp_rs.v1 ^ Cat(Fill(20, temp_rs.v2(11)), temp_rs.v2(11,0))
      }
      is (OP_TYPE.OP_SLLI){
        res:=(temp_rs.v1<<temp_rs.v2(4,0))(31,0)
      }
      is (OP_TYPE.OP_SRLI){
        res:=temp_rs.v1>>temp_rs.v2(4,0)
      }
      is (OP_TYPE.OP_SRAI){
        res:=(temp_rs.v1.asSInt>>temp_rs.v2(4,0)).asUInt
      }
      is (OP_TYPE.OP_SLTI){
        res:=Mux(temp_rs.v1.asSInt<temp_rs.v2(11,0).asSInt,1.U,0.U)
      }
      is (OP_TYPE.OP_SLTIU){
        res:=Mux(temp_rs.v1<Cat(Fill(20, temp_rs.v2(11)), temp_rs.v2(11,0)).asUInt,1.U,0.U)
      }
      is (OP_TYPE.OP_JAL,OP_TYPE.OP_JALR,OP_TYPE.OP_AUIPC,OP_TYPE.OP_LUI){
        res:=temp_rs.v1
      }
      is (OP_TYPE.OP_MUL){
        sgn:=false.B
        waiting:=true.B
        isMulDiv:=true.B
        Seq(aluIO.out_mult_a, temp_out_mult_a).foreach { out => out := temp_rs.v1}
        Seq(aluIO.out_mult_b, temp_out_mult_b).foreach { out => out := temp_rs.v2}
        Seq(aluIO.out_mult_op, temp_out_mult_op).foreach { out => out := false.B}
        Seq(aluIO.out_mult_valid, temp_out_mult_valid).foreach { out => out := true.B}
      }
      is (OP_TYPE.OP_MULHU){
        sgn:=false.B
        waiting:=true.B
        isMulDiv:=true.B
        Seq(aluIO.out_mult_a, temp_out_mult_a).foreach { out => out := temp_rs.v1}
        Seq(aluIO.out_mult_b, temp_out_mult_b).foreach { out => out := temp_rs.v2}
        Seq(aluIO.out_mult_op, temp_out_mult_op).foreach { out => out := true.B}
        Seq(aluIO.out_mult_valid, temp_out_mult_valid).foreach { out => out := true.B}
      }
      is (OP_TYPE.OP_MULH){
        sgn:=temp_rs.v1(31)^temp_rs.v2(31)
        waiting:=true.B
        isMulDiv:=true.B
        Seq(aluIO.out_mult_a, temp_out_mult_a).foreach { out => out := Mux(temp_rs.v1(31),~temp_rs.v1+1.U,temp_rs.v1)}
        Seq(aluIO.out_mult_b, temp_out_mult_b).foreach { out => out := Mux(temp_rs.v2(31),~temp_rs.v2+1.U,temp_rs.v2)}
        Seq(aluIO.out_mult_op, temp_out_mult_op).foreach { out => out := true.B}
        Seq(aluIO.out_mult_valid, temp_out_mult_valid).foreach { out => out := true.B}
      }
      is (OP_TYPE.OP_MULHSU){
        sgn:=temp_rs.v1(31)
        waiting:=true.B
        isMulDiv:=true.B
        Seq(aluIO.out_mult_a, temp_out_mult_a).foreach { out => out := Mux(temp_rs.v1(31),~temp_rs.v1+1.U,temp_rs.v1)}
        Seq(aluIO.out_mult_b, temp_out_mult_b).foreach { out => out := temp_rs.v2}
        Seq(aluIO.out_mult_op, temp_out_mult_op).foreach { out => out := true.B}
        Seq(aluIO.out_mult_valid, temp_out_mult_valid).foreach { out => out := true.B}
      }
      is (OP_TYPE.OP_DIVU){
        sgn:=false.B
        waiting:=true.B
        isMulDiv:=true.B
        Seq(aluIO.out_div_a, temp_out_div_a).foreach { out => out := temp_rs.v1}
        Seq(aluIO.out_div_b, temp_out_div_b).foreach { out => out := temp_rs.v2}
        Seq(aluIO.out_div_op, temp_out_div_op).foreach { out => out := true.B}
        Seq(aluIO.out_div_valid, temp_out_div_valid).foreach { out => out := true.B}
      }
      is (OP_TYPE.OP_DIV){
        when (temp_rs.v2===0.U) { res:="hffffffff".U }.elsewhen (temp_rs.v1==="h80000000".U&&temp_rs.v2==="hffffffff".U){
          res:="h80000000".U
        }.otherwise{
          sgn:=temp_rs.v1(31)^temp_rs.v2(31)
          waiting:=true.B
          isMulDiv:=true.B
          Seq(aluIO.out_div_a, temp_out_div_a).foreach { out => out := Mux(temp_rs.v1(31),~temp_rs.v1+1.U,temp_rs.v1)}
          Seq(aluIO.out_div_b, temp_out_div_b).foreach { out => out := Mux(temp_rs.v2(31),~temp_rs.v2+1.U,temp_rs.v2)}
          Seq(aluIO.out_div_op, temp_out_div_op).foreach { out => out := true.B}
          Seq(aluIO.out_div_valid, temp_out_div_valid).foreach { out => out := true.B}
        }
      }
      is (OP_TYPE.OP_REMU){
        sgn:=false.B
        waiting:=true.B
        isMulDiv:=true.B
        Seq(aluIO.out_div_a, temp_out_div_a).foreach { out => out := temp_rs.v1}
        Seq(aluIO.out_div_b, temp_out_div_b).foreach { out => out := temp_rs.v2}
        Seq(aluIO.out_div_op, temp_out_div_op).foreach { out => out := false.B}
        Seq(aluIO.out_div_valid, temp_out_div_valid).foreach { out => out := true.B}
      }
      is (OP_TYPE.OP_REM){
        when (temp_rs.v2===0.U) { res:=temp_rs.v1 }.elsewhen (temp_rs.v1==="h80000000".U&&temp_rs.v2==="hffffffff".U){//special case
          res:=0.U
        }.otherwise{
          sgn:=temp_rs.v1(31)
          waiting:=true.B
          isMulDiv:=true.B
          Seq(aluIO.out_div_a, temp_out_div_a).foreach { out => out := Mux(temp_rs.v1(31),~temp_rs.v1+1.U,temp_rs.v1)}
          Seq(aluIO.out_div_b, temp_out_div_b).foreach { out => out := Mux(temp_rs.v2(31),~temp_rs.v2+1.U,temp_rs.v2)}
          Seq(aluIO.out_div_op, temp_out_div_op).foreach { out => out := false.B}
          Seq(aluIO.out_div_valid, temp_out_div_valid).foreach { out => out := true.B}
        }
      }
    }
    when (isMulDiv===true.B){
      in_process:=true.B
    }.otherwise{
        io.out_cdb.valid:=true.B
          io.out_cdb.id:=temp_rs.id
        io.out_cdb.dest:=temp_rs.dest
        io.out_cdb.value:=res
    }
  }
  // MDU responses identify the ALU, not the instruction. Drain a killed request
  // before reusing cur_rs, otherwise an old response could complete a new op.
  when(in_process && (discard || squash_current)){io.out_cdb.valid:=false.B}
  }
}

class LSU extends Executer(memoryOrdering=true){
  val loadIndexWidth=math.max(1,log2Ceil(loadConcurrency))
  val lsuIO= IO(new Bundle {
    val robs = Input(Vec(ROBWidth,new ROB))
    val l = Input(UInt(robBits.W))
    val r = Input(UInt(robBits.W))

    val addr_valid = Input(Bool())
    val addr_id = Input(UInt(loadIndexWidth.W))
    val addr_received = Input(Bool())
    val addr_received_id = Input(UInt(loadIndexWidth.W))
    val addr_value = Input(UInt(32.W))
    val out_valid = Output(Bool())
    val out_id = Output(UInt(loadIndexWidth.W))
    val out_addr = Output(UInt(32.W))
    val store_valid = Input(Vec(storeBufferWidth,Bool()))
    val store_addr = Input(Vec(storeBufferWidth,UInt(32.W)))
    val store_value = Input(Vec(storeBufferWidth,UInt(32.W)))
    val store_mask = Input(Vec(storeBufferWidth,UInt(4.W)))
  })

  val load_valid=RegInit(VecInit(Seq.fill(loadConcurrency)(false.B)))
  val load_issued=RegInit(VecInit(Seq.fill(loadConcurrency)(false.B)))
  val load_local=RegInit(VecInit(Seq.fill(loadConcurrency)(false.B)))
  val load_discard=RegInit(VecInit(Seq.fill(loadConcurrency)(false.B)))
  val load_rs=Reg(Vec(loadConcurrency,new RS))
  val load_addr=Reg(Vec(loadConcurrency,UInt(32.W)))
  val load_forwarded=Reg(Vec(loadConcurrency,Vec(4,UInt(9.W))))

  def isLoad(op:OP_TYPE.Type):Bool={
    op===OP_TYPE.OP_LB || op===OP_TYPE.OP_LBU || op===OP_TYPE.OP_LH ||
      op===OP_TYPE.OP_LHU || op===OP_TYPE.OP_LW
  }
  def extended(op:OP_TYPE.Type,value:UInt):UInt={
    val result=WireDefault(value)
    switch(op){
      is(OP_TYPE.OP_LB){result:=Cat(Fill(24,value(7)),value(7,0))}
      is(OP_TYPE.OP_LBU){result:=value(7,0)}
      is(OP_TYPE.OP_LH){result:=Cat(Fill(16,value(15)),value(15,0))}
      is(OP_TYPE.OP_LHU){result:=value(15,0)}
    }
    result
  }

  val request_slots=WireInit(VecInit((0 until loadConcurrency).map{i=>
    load_valid(i) && !load_issued(i) && !load_discard(i) && !load_local(i)
  }))
  val request_id=PriorityEncoder(request_slots.asUInt)
  lsuIO.out_valid:=request_slots.asUInt.orR && !io.clear_valid && !io.squash_valid
  lsuIO.out_id:=request_id
  lsuIO.out_addr:=load_addr(request_id)

  val local_slots=VecInit((0 until loadConcurrency).map(i=>
    load_valid(i) && load_local(i) && !load_discard(i)))
  val response_present=lsuIO.addr_valid || local_slots.asUInt.orR
  val response_id=Mux(lsuIO.addr_valid,lsuIO.addr_id,PriorityEncoder(local_slots.asUInt))
  val response_rs=load_rs(response_id)
  val response_bytes=Wire(Vec(4,UInt(8.W)))
  for(j<-0 until 4){
    response_bytes(j):=Mux(load_forwarded(response_id)(j)(8),
      lsuIO.addr_value(8*j+7,8*j),load_forwarded(response_id)(j)(7,0))
  }
  val response_fire=response_present && load_valid(response_id)
  when(response_fire && !io.clear_valid && !load_discard(response_id) &&
    !(io.squash_valid && older(io.clear_id.asUInt,response_rs.id))){
    io.out_cdb.valid:=true.B
    io.out_cdb.id:=response_rs.id
    io.out_cdb.dest:=response_rs.dest
    io.out_cdb.value:=extended(response_rs.type_,response_bytes.asUInt)
  }

  // RS blocks unknown/overlapping older stores. Cover the one-cycle gap
  // after a store leaves RS and before its registered CDB marks ROB ready.
  val store_cdb_pending=VecInit((0 until ROBWidth).map{j=>
    (j.U(robBits.W)-lsuIO.l)<(lsuIO.r-lsuIO.l) && lsuIO.robs(j).type_ > 0.S &&
      !lsuIO.robs(j).ready && io.cdbs(ALU_NUM).valid &&
      io.cdbs(ALU_NUM).id===lsuIO.robs(j).id
  }).asUInt.orR
  // Compute exact byte forwarding for the registered head in parallel
  // with selection. A younger, disjoint load may bypass an unresolved
  // store in the RS only if no resolved store could supply any bytes.
  val haveData=lsuIO.store_valid.asUInt.orR || (0 until ROBWidth).map { j =>
    val rb=lsuIO.robs(j)
    (j.U(robBits.W)-lsuIO.l)<(lsuIO.r-lsuIO.l) && rb.ready && rb.type_ > 0.S
  }.reduce(_||_)
  // Address generation may overlap a response. Fully forwarded results use a
  // local table entry when the single CDB port is occupied by another load.
  for(i<-0 until RSWidth){
    val candidate=woken(ringIndex(l,i.U))
    if(i>0){
      when(isLoad(candidate.type_) && haveData){can_issue(i):=false.B}
    }
    when((response_present && !isLoad(candidate.type_)) ||
      (load_valid.asUInt.andR && !response_fire && isLoad(candidate.type_))){
      can_issue(i):=false.B
    }
    when(isLoad(candidate.type_) && store_cdb_pending &&
      older(io.cdbs(ALU_NUM).id,candidate.id)){
      can_issue(i):=false.B
    }
  }

  // This check uses only the registered head and the low address bits.
  // A store is at most four bytes. A match on the low byte is a
  // conservative reason to defer, never a reason to forward store data.
  val first=rss(l)
  val firstAddr=first.v1+first.v2(11,0).asSInt.pad(32).asUInt
  def mayCover(addr:UInt):Bool=(firstAddr(7,0)-addr(7,0))(7,2)===0.U
  val bufferedStore=(0 until storeBufferWidth).map(k=>
    lsuIO.store_valid(k) && mayCover(lsuIO.store_addr(k))).reduce(_||_)
  val pendingStore=(0 until ROBWidth).map { j =>
    val rb=lsuIO.robs(j)
    (j.U(robBits.W)-lsuIO.l)<(lsuIO.r-lsuIO.l) && rb.type_ > 0.S &&
      older(rb.id,first.id) && (!rb.ready || mayCover(rb.dest.asUInt))
  }.reduce(_||_)
  val unused=PriorityEncoder(~load_valid.asUInt)
  val early= !io.clear_valid && !io.squash_valid && !in_process && l=/=r &&
    isLoad(first.type_) && first.q1===(-1).S && first.q2===(-1).S &&
    !load_valid.asUInt.andR && !request_slots.asUInt.orR &&
    !bufferedStore && !pendingStore
  when(early){
    lsuIO.out_valid:=true.B
    lsuIO.out_id:=unused
    lsuIO.out_addr:=firstAddr
  }

  when(io.clear_valid || io.squash_valid){
    for(i<-0 until loadConcurrency){
      when(io.clear_valid || older(io.clear_id.asUInt,load_rs(i).id)){
        when(load_valid(i) && load_issued(i) && !(response_fire && response_id===i.U)){
          load_discard(i):=true.B
        }.otherwise{
          load_valid(i):=false.B
          load_issued(i):=false.B
          load_discard(i):=false.B
        }
      }.elsewhen(response_fire && response_id===i.U){
        load_valid(i):=false.B
        load_issued(i):=false.B
        load_discard(i):=false.B
      }
    }
  }.otherwise{
    when(lsuIO.addr_received){
      load_issued(lsuIO.addr_received_id):=true.B
    }
    when(response_fire){
      load_valid(response_id):=false.B
      load_issued(response_id):=false.B
      load_discard(response_id):=false.B
    }

    val len=WireDefault(0.U(32.W))
    // Add each base and displacement in parallel with queue selection.
    val addresses=VecInit(rss.map(x=>x.v1+x.v2(11,0).asSInt.pad(32).asUInt))
    val L=addresses(ringIndex(l,selected_offset))
    val vals=Wire(Vec(4,UInt(9.W)))
    for(i<-0 until 4){vals(i):=0x100.U}
    when(start_process){
      len:=Mux(temp_rs.type_ === OP_TYPE.OP_LW,4.U,
        Mux(temp_rs.type_ === OP_TYPE.OP_LH || temp_rs.type_ === OP_TYPE.OP_LHU,2.U,
          Mux(temp_rs.type_ === OP_TYPE.OP_LB || temp_rs.type_ === OP_TYPE.OP_LBU,1.U,0.U)))
      when(len=/=0.U){
        // A store can cover a byte only if its start is within three bytes
        // of L. Check the current and adjacent eight-byte blocks.
        val page=firstAddr(31,3)
        val prevPage=page-1.U
        val nextPage=page+1.U
        def bytesFrom(addr: UInt, data: UInt, mask: UInt, active: Bool) = {
          val delta=firstAddr(2,0)-&addr(2,0)
          val borrow=delta(3)
          val near=Mux(delta(2),
            Mux(borrow,addr(31,3)===page,addr(31,3)===nextPage),
            Mux(borrow,addr(31,3)===prevPage,addr(31,3)===page))
          val bytes=data.asTypeOf(Vec(4,UInt(8.W)))
          (0 until 4).map { lane =>
            val index=delta(2,0)+lane.U
            val hit=active && near && !index(2) && mask(index(1,0))
            (hit,bytes(index(1,0)))
          }
        }
        // The store buffer is presented oldest first.
        for(k<-0 until storeBufferWidth){
          val bytes=bytesFrom(lsuIO.store_addr(k),lsuIO.store_value(k),
            lsuIO.store_mask(k),lsuIO.store_valid(k))
          for(lane<-0 until 4){
            when(bytes(lane)._1){vals(lane):=bytes(lane)._2}
          }
        }
        // Keep wide store data at physical indices. Only the match masks
        // need circular priority. The wrapped prefix is younger than the
        // suffix, and within either segment the highest matching index wins.
        val stores=(0 until ROBWidth).map { slot =>
          val rb=lsuIO.robs(slot)
          val live=(slot.U(robBits.W)-lsuIO.l)<(lsuIO.r-lsuIO.l)
          val mask=Mux(rb.type_ === 1.S,1.U(4.W),Mux(rb.type_ === 2.S,3.U,15.U))
          bytesFrom(rb.dest.asUInt,rb.value,mask,
            live && rb.ready && rb.type_ > 0.S && older(rb.id,first.id))
        }
        val wrapped=VecInit((0 until ROBWidth).map(j=>j.U<lsuIO.l)).asUInt
        for(lane<-0 until 4){
          val hits=VecInit(stores.map(_(lane)._1)).asUInt
          val prefix=hits & wrapped
          val segment=Mux(prefix.orR,prefix,hits)
          val pick=Reverse(PriorityEncoderOH(Reverse(segment)))
          when(hits.orR){vals(lane):=Mux1H(pick,stores.map(_(lane)._2))}
        }
        // No forwarding source is live for a non-head load.
        val needs_memory=selected_offset=/=0.U ||
          VecInit((0 until 4).map{i=>i.U<len && vals(i)===0x100.U}).asUInt.orR
        when(needs_memory || response_present){
          val alloc_id=Mux(load_valid.asUInt.andR,response_id,unused)
          load_local(alloc_id):= !needs_memory
          load_valid(alloc_id):=true.B
          // Only an already-ready head with no possible first-byte
          // forwarding can start a lookup immediately. The rest are queued.
          load_issued(alloc_id):=early && lsuIO.addr_received
          load_discard(alloc_id):=false.B
          load_rs(alloc_id):=temp_rs
          load_addr(alloc_id):=L
          for(j<-0 until 4){
            load_forwarded(alloc_id)(j):=Mux(selected_offset===0.U,vals(j),0x100.U)
          }
        }.otherwise{
          val forwarded_value=Cat(vals(3)(7,0),vals(2)(7,0),vals(1)(7,0),vals(0)(7,0))
          io.out_cdb.valid:=true.B
          io.out_cdb.id:=temp_rs.id
          io.out_cdb.value:=extended(temp_rs.type_,forwarded_value)
          io.out_cdb.dest:=temp_rs.dest
        }
      }.otherwise{
        io.out_cdb.valid:=true.B
        io.out_cdb.id:=temp_rs.id
        io.out_cdb.value:=temp_rs.v2
        io.out_cdb.dest:=temp_rs.v1.asSInt+temp_rs.dest(11,0).asSInt
      }
    }
  }
}


class BRU extends Executer{
  val res=WireDefault(false.B)
  when (io.clear_valid===false.B)
  {
    when (start_process===true.B){
      switch (temp_rs.type_){
        is (OP_TYPE.OP_BEQ){
          res:=(temp_rs.v1===temp_rs.v2)^temp_rs.dest(0)
        }
        is (OP_TYPE.OP_BGE){
          res:=(temp_rs.v1.asSInt>=temp_rs.v2.asSInt)^temp_rs.dest(0)
        }
        is (OP_TYPE.OP_BGEU){
          res:=(temp_rs.v1>=temp_rs.v2)^temp_rs.dest(0)
        }
        is (OP_TYPE.OP_BLT){
          res:=(temp_rs.v1.asSInt<temp_rs.v2.asSInt)^temp_rs.dest(0)
        }
        is (OP_TYPE.OP_BLTU){
          res:=(temp_rs.v1<temp_rs.v2)^temp_rs.dest(0)
        }
        is (OP_TYPE.OP_BNE){
          res:=(temp_rs.v1=/=temp_rs.v2)^temp_rs.dest(0)
        }
      }
      io.out_cdb.valid:=true.B
      io.out_cdb.id:=temp_rs.id
      io.out_cdb.dest:=(-2).S
      io.out_cdb.value:=res
    }
  }
}
