package cpu2026
import chisel3._
import chiseltest._
import chiseltest.RawTester.test
import chiseltest.simulator.VerilatorBackendAnnotation
import Executer._
import Op.OP_TYPE

object ModuleTests extends App {
  val mask=(BigInt(1)<<32)-1
  val edge=Seq[BigInt](0,1,31,32,0x7fffffffL,0x80000000L,0xfffffffeL,0xffffffffL)
  val rng=new scala.util.Random(2026)
  val pairs=(for(a<-edge;b<-edge) yield(a,b)) ++ Seq.fill(160)((BigInt(32,rng),BigInt(32,rng)))
  def signed(x:BigInt)=if(x.testBit(31))x-(BigInt(1)<<32) else x
  test(new Adder){d=>pairs.foreach{case(a,b)=>d.io.a.poke(a.U);d.io.b.poke(b.U);d.io.sum.expect(((a+b)&mask).U);d.io.cout.expect((a+b>mask).B)}}
  test(new Subtracter){d=>pairs.foreach{case(a,b)=>d.io.a.poke(a.U);d.io.b.poke(b.U);d.io.c.expect(((a-b)&mask).U)}}
  test(new Comparer){d=>pairs.foreach{case(a,b)=>d.io.a.poke(a.U);d.io.b.poke(b.U);d.io.signed.poke(false.B);d.io.c.expect((a>=b).B);d.io.signed.poke(true.B);d.io.c.expect((signed(a)>=signed(b)).B)}}
  println(s"PASS add/sub/compare: ${pairs.size} operand pairs")
  val vectors=pairs.flatMap{case(a,b)=>Seq((a,b,false),(a,b,true))}
  test(new Mult){d=>
    d.io.valid.poke(0.U);d.io.clear_valid.poke(false.B)
    for(t<-0 until vectors.size+2){
      if(t>=2){val(a,b,hi)=vectors(t-2);d.io.ready.expect((t-1).U);d.io.c.expect(((if(hi)(a*b)>>32 else a*b)&mask).U);d.io.low_nonzero.expect(((a*b&mask)!=0).B)}
      if(t<vectors.size){val(a,b,hi)=vectors(t);d.io.a.poke(a.U);d.io.b.poke(b.U);d.io.op.poke(hi.B);d.io.valid.poke((t+1).U)}else d.io.valid.poke(0.U)
      d.clock.step()
    }
    d.io.clear_valid.poke(true.B);d.clock.step();d.io.ready.expect(0.U);d.io.received.expect(0.U)
  }
  println(s"PASS multiplier: ${vectors.size} consecutive requests and flush")
  test(new Divider,Seq(VerilatorBackendAnnotation)){d=>
    d.clock.setTimeout(0)
    d.io.clear_valid.poke(false.B)
    // Hold a second request throughout each division. Only accepted owners
    // may receive a result, 32 cycles after acceptance.
    def request(index:Int):Unit={
      val (a,b,q)=vectors(index)
      d.io.a.poke(a.U);d.io.b.poke(b.U);d.io.op.poke(q.B)
      d.io.valid.poke((index%2+1).U)
    }
    request(0)
    for(t<-vectors.indices){
      val (a,b,q)=vectors(t)
      val owner=(t%2+1).U
      val want=if(b==0){if(q)mask else a}else if(q)a/b else a%b
      d.clock.step()
      d.io.received.expect(owner);d.io.ready.expect(0.U)
      if(t+1<vectors.size)request(t+1) else d.io.valid.poke(0.U)
      for(i<-2 to 32){
        d.clock.step()
        d.io.received.expect(0.U)
        if(i!=32)d.io.ready.expect(0.U)
      }
      d.io.ready.expect(owner);d.io.c.expect(want.U)
    }
    d.clock.step();d.io.ready.expect(0.U)
    request(2);d.clock.step();d.io.received.expect(1.U)
    d.io.valid.poke(0.U);d.clock.step(12)
    d.io.clear_valid.poke(true.B);d.clock.step();d.io.ready.expect(0.U);d.io.received.expect(0.U)
    d.io.clear_valid.poke(false.B)
    for(_<-0 until 32){d.clock.step();d.io.ready.expect(0.U)}
  }
  println(s"PASS divider: ${vectors.size} quotient/remainder results, backpressure and mid-request flush")
  val tagMask=(1 << Config.CPUConfig.tagBits)-1
  test(new ALU(0),Seq(VerilatorBackendAnnotation)){d=>
    d.io.valid_num.poke(0.U);d.io.clear_valid.poke(false.B);d.io.clear_id.poke(0.S);d.io.squash_valid.poke(false.B)
    d.io.cdbs.foreach{c=>c.valid.poke(false.B);c.id.poke(0.U);c.dest.poke(0.S);c.value.poke(0.U)}
    d.aluIO.mult_valid.poke(0.U);d.aluIO.mult_res.poke(0.U);d.aluIO.mult_low_nonzero.poke(false.B);d.aluIO.mult_received.poke(0.U)
    d.aluIO.div_valid.poke(0.U);d.aluIO.div_res.poke(0.U);d.aluIO.div_received.poke(0.U)
    d.io.rs.foreach{r=>r.type_.poke(OP_TYPE.OP_ADD);r.q1.poke((-1).S);r.q2.poke((-1).S);r.v1.poke(0.U);r.v2.poke(0.U);r.id.poke(0.U);r.dest.poke(1.S);r.is_halt.poke(false.B)}
    for(k<-0 until 40){
      // A younger ready entry can execute while the older entry is waiting.
      d.io.valid_num.poke(2.U)
      d.io.rs(0).id.poke(((3*k+1)&tagMask).U);d.io.rs(0).q1.poke(((3*k)&tagMask).S);d.io.rs(0).v2.poke(7.U)
      d.io.rs(1).id.poke(((3*k+2)&tagMask).U);d.io.rs(1).v1.poke(11.U);d.io.rs(1).v2.poke(13.U)
      d.clock.step();d.io.valid_num.poke(0.U)
      d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(((3*k+2)&tagMask).U);d.io.out_cdb.value.expect(24.U)
      d.clock.step()
      d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(((3*k)&tagMask).U);d.io.cdbs(0).value.poke(9.U)
      d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(((3*k+1)&tagMask).U);d.io.out_cdb.value.expect(16.U)
      d.clock.step();d.io.cdbs(0).valid.poke(false.B);d.io.out_cdb.valid.expect(false.B)
    }
    // A killed DIV still owns this ALU's MDU response tag. Retain an older
    // waiting ADD, and do not let the stale DIV response complete a new DIV.
    d.io.clear_valid.poke(true.B);d.clock.step();d.io.clear_valid.poke(false.B)
    d.io.valid_num.poke(2.U)
    d.io.rs(0).type_.poke(OP_TYPE.OP_ADD);d.io.rs(0).id.poke(63.U)
    d.io.rs(0).q1.poke(62.S);d.io.rs(0).q2.poke((-1).S);d.io.rs(0).v2.poke(7.U)
    d.io.rs(1).type_.poke(OP_TYPE.OP_DIVU);d.io.rs(1).id.poke(0.U)
    d.io.rs(1).q1.poke((-1).S);d.io.rs(1).q2.poke((-1).S)
    d.io.rs(1).v1.poke(1000.U);d.io.rs(1).v2.poke(7.U)
    d.clock.step();d.io.valid_num.poke(0.U);d.aluIO.out_div_valid.expect(true.B)
    d.clock.step();d.aluIO.div_received.poke(1.U)
    d.io.squash_valid.poke(true.B);d.io.clear_id.poke(63.S)
    d.clock.step();d.io.squash_valid.poke(false.B);d.aluIO.div_received.poke(0.U)
    d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(62.U);d.io.cdbs(0).value.poke(9.U)
    d.io.valid_num.poke(1.U);d.io.rs(0).type_.poke(OP_TYPE.OP_DIVU)
    d.io.rs(0).id.poke(1.U);d.io.rs(0).q1.poke((-1).S)
    d.io.rs(0).v1.poke(1000.U);d.io.rs(0).v2.poke(7.U)
    d.clock.step();d.io.valid_num.poke(0.U);d.io.cdbs(0).valid.poke(false.B)
    d.aluIO.div_valid.poke(1.U);d.aluIO.div_res.poke(999.U);d.io.out_cdb.valid.expect(false.B)
    d.clock.step();d.aluIO.div_valid.poke(0.U)
    d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(63.U);d.io.out_cdb.value.expect(16.U)
    d.clock.step();d.aluIO.out_div_valid.expect(true.B)
    d.clock.step();d.aluIO.div_received.poke(1.U)
    d.clock.step();d.aluIO.div_received.poke(0.U)
    d.aluIO.div_valid.poke(1.U);d.aluIO.div_res.poke(142.U)
    d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(1.U);d.io.out_cdb.value.expect(142.U)
    d.clock.step();d.aluIO.div_valid.poke(0.U);d.io.out_cdb.valid.expect(false.B)
  }
  println("PASS reservation station: younger ready issue, wakeup, and 40 ring wrap rounds")
}

object LsuTests extends App {
  import Config.CPUConfig._
  test(new LSU,Seq(VerilatorBackendAnnotation)){d=>
    def defaults():Unit={
      d.io.valid_num.poke(0.U);d.io.clear_valid.poke(false.B)
      d.io.squash_valid.poke(false.B);d.io.clear_id.poke(0.S)
      d.io.cdbs.foreach{c=>c.valid.poke(false.B);c.id.poke(0.U);c.dest.poke(0.S);c.value.poke(0.U)}
      d.io.rs.foreach{r=>r.type_.poke(OP_TYPE.OP_LW);r.id.poke(0.U);r.q1.poke((-1).S);r.q2.poke((-1).S);r.v1.poke(0.U);r.v2.poke(0.U);r.dest.poke(1.S);r.is_halt.poke(false.B)}
      d.lsuIO.robs.foreach{r=>r.id.poke(0.U);r.value.poke(0.U);r.dest.poke(0.S);r.type_.poke(0.S);r.ready.poke(false.B)}
      d.lsuIO.l.poke(0.U);d.lsuIO.r.poke(0.U)
      d.lsuIO.addr_valid.poke(false.B);d.lsuIO.addr_id.poke(0.U);d.lsuIO.addr_value.poke(0.U)
      d.lsuIO.addr_received.poke(false.B);d.lsuIO.addr_received_id.poke(0.U)
      d.lsuIO.store_valid.foreach(_.poke(false.B));d.lsuIO.store_addr.foreach(_.poke(0.U))
      d.lsuIO.store_value.foreach(_.poke(0.U));d.lsuIO.store_mask.foreach(_.poke(0.U))
    }
    def fresh():Unit={defaults();d.reset.poke(true.B);d.clock.step(2);d.reset.poke(false.B);d.clock.step()}
    def enqueue(id:Int,addr:Int):Unit={
      d.io.rs(0).id.poke(id.U);d.io.rs(0).v1.poke(addr.U)
      d.io.valid_num.poke(1.U);d.clock.step();d.io.valid_num.poke(0.U)
    }
    def ack():Int={
      d.lsuIO.out_valid.expect(true.B)
      val slot=d.lsuIO.out_id.peek().litValue.toInt
      d.lsuIO.addr_received.poke(true.B);d.lsuIO.addr_received_id.poke(slot.U)
      d.clock.step();d.lsuIO.addr_received.poke(false.B);slot
    }
    def pending(id:Int,addr:Int):Int={enqueue(id,addr);d.clock.step();ack()}
    def response(slot:Int,value:BigInt):Unit={
      d.lsuIO.addr_valid.poke(true.B);d.lsuIO.addr_id.poke(slot.U);d.lsuIO.addr_value.poke(value.U)
    }
    // Both the physical ROB and the six-bit sequence wrap here. The store
    // after the load is live but younger, and must not override any byte.
    for(width<-Seq(1,2,4);delta<-(-4 to 4)++Seq(-8,8,256)){
      fresh()
      d.lsuIO.l.poke((ROBWidth-2).U);d.lsuIO.r.poke(3.U)
      def store(id:Int,addr:Int,n:Int,value:Long):Unit={
        val rb=d.lsuIO.robs(id%ROBWidth)
        rb.id.poke(id.U);rb.type_.poke(n.S);rb.dest.poke(addr.S)
        rb.value.poke(value.U);rb.ready.poke(true.B)
      }
      store(62,0x2000,4,0x44332211L)
      store(63,0x2001,1,0xaaL)
      store(0,0x2000+delta,width,0x88776655L)
      store(2,0x2000,4,0xffffffffL)
      var expected=0x4433aa11L
      for(i<-0 until width if i+delta>=0 && i+delta<4){
        val shift=8*(i+delta)
        expected=(expected & ~(255L<<shift)) | (((0x88776655L>>(8*i))&255L)<<shift)
      }
      enqueue(1,0x2000)
      d.lsuIO.out_valid.expect(false.B);d.io.out_cdb.valid.expect(true.B)
      d.io.out_cdb.id.expect(1.U);d.io.out_cdb.value.expect(expected.U)
    }
    // Handshake immediately after address generation, before a slot request
    // would normally appear. The accepted request must not be sent again.
    fresh();enqueue(8,0x1800);d.lsuIO.out_addr.expect(0x1800.U)
    val direct=ack();d.lsuIO.out_valid.expect(false.B)
    response(direct,0x1234);d.io.out_cdb.id.expect(8.U);d.io.out_cdb.valid.expect(true.B)
    d.io.out_cdb.value.expect(0x1234.U);d.clock.step()
    d.lsuIO.addr_valid.poke(false.B);d.io.out_cdb.valid.expect(false.B)
    // An address arriving over CDB uses the queued path, even at the head.
    // The old v1 must never escape before the producer supplies the base.
    fresh();d.io.rs(0).q1.poke(3.S);d.io.rs(0).v2.poke(0xffc.U)
    enqueue(9,0x777);d.lsuIO.out_valid.expect(false.B)
    d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(3.U)
    d.io.cdbs(0).value.poke(0x2004.U);d.lsuIO.out_valid.expect(false.B)
    d.clock.step();d.io.cdbs(0).valid.poke(false.B)
    d.lsuIO.out_addr.expect(0x2000.U)
    val queued=ack();d.lsuIO.out_valid.expect(false.B)
    response(queued,0x1234);d.io.out_cdb.valid.expect(true.B)
    d.io.out_cdb.id.expect(9.U);d.io.out_cdb.value.expect(0x1234.U)
    d.clock.step();d.lsuIO.addr_valid.poke(false.B);d.io.out_cdb.valid.expect(false.B)

    // An equal low byte may delay a request but must never forward data.
    // Also check a true partial overlap across an eight-byte boundary.
    for((addr,expected)<-Seq((0x2100,0x11223344L),(0x1ffe,0x1122aabbL))){
      fresh();d.lsuIO.store_valid(0).poke(true.B)
      d.lsuIO.store_addr(0).poke(addr.U);d.lsuIO.store_mask(0).poke(15.U)
      d.lsuIO.store_value(0).poke("haabbccdd".U)
      enqueue(12,0x2000);d.lsuIO.out_valid.expect(false.B);d.io.out_cdb.valid.expect(false.B)
      d.clock.step();d.lsuIO.out_addr.expect(0x2000.U)
      val slot=ack();response(slot,0x11223344L)
      d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(12.U)
      d.io.out_cdb.value.expect(expected.U)
      d.clock.step();d.lsuIO.addr_valid.poke(false.B);d.lsuIO.out_valid.expect(false.B)
    }

    // A stalled address is retained and an incoming request cannot replace it.
    fresh();enqueue(9,0x1900);d.lsuIO.out_valid.expect(true.B)
    val held=d.lsuIO.out_id.peek().litValue
    enqueue(10,0x1904);d.lsuIO.out_addr.expect(0x1900.U);d.lsuIO.out_id.expect(held.U)
    ack();d.lsuIO.out_addr.expect(0x1904.U);ack();d.lsuIO.out_valid.expect(false.B)
    fresh()
    val slots=(0 until loadConcurrency).map(i=>pending(10+i,0x1000+4*i))
    enqueue(50,0x2000)
    response(slots.head,0x12345678)
    d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(10.U)
    d.io.out_cdb.value.expect("h12345678".U)
    d.clock.step();d.lsuIO.addr_valid.poke(false.B)
    d.lsuIO.out_valid.expect(true.B);d.lsuIO.out_addr.expect("h2000".U)
    val recycled=ack();assert(recycled==slots.head)
    response(recycled,99);d.io.out_cdb.id.expect(50.U);d.io.out_cdb.value.expect(99.U)
    d.clock.step();d.lsuIO.addr_valid.poke(false.B);d.io.out_cdb.valid.expect(false.B)

    fresh()
    val a=pending(10,0x1000);val b=pending(20,0x1004)
    d.lsuIO.store_valid(0).poke(true.B);d.lsuIO.store_addr(0).poke("h3000".U)
    d.lsuIO.store_value(0).poke("hdeadbeef".U);d.lsuIO.store_mask(0).poke(15.U)
    enqueue(30,0x3000);response(a,11)
    d.io.out_cdb.id.expect(10.U);d.clock.step()
    response(b,22);d.io.out_cdb.id.expect(20.U);d.lsuIO.out_valid.expect(false.B);d.clock.step()
    d.lsuIO.addr_valid.poke(false.B);d.io.out_cdb.valid.expect(true.B)
    d.io.out_cdb.id.expect(30.U);d.io.out_cdb.value.expect("hdeadbeef".U)
    d.lsuIO.out_valid.expect(false.B);d.clock.step();d.io.out_cdb.valid.expect(false.B)

    for((known,loadAddr,blocked)<-Seq((true,0x1004,false),(true,0x1000,true),(false,0x1004,true))){
      fresh()
      d.lsuIO.r.poke(1.U);d.lsuIO.robs(0).id.poke(10.U);d.lsuIO.robs(0).type_.poke(4.S)
      d.io.rs(0).type_.poke(OP_TYPE.OP_SW);d.io.rs(0).id.poke(10.U)
      d.io.rs(0).v1.poke("h1000".U);d.io.rs(0).dest.poke(0.S)
      d.io.rs(0).q1.poke((if(known)-1 else 4).S);d.io.rs(0).q2.poke(5.S)
      d.io.rs(1).id.poke(20.U);d.io.rs(1).v1.poke(loadAddr.U)
      d.io.valid_num.poke(2.U);d.clock.step();d.io.valid_num.poke(0.U);d.clock.step()
      d.lsuIO.out_valid.expect((!blocked).B)
      if(!blocked)d.lsuIO.out_addr.expect(loadAddr.U)
      else {d.clock.step(3);d.lsuIO.out_valid.expect(false.B)}
    }
    // Cover the store CDB/ROB handoff after the store is no longer in RS.
    fresh();d.lsuIO.r.poke(1.U);d.lsuIO.robs(0).id.poke(10.U);d.lsuIO.robs(0).type_.poke(4.S)
    enqueue(20,0x1004)
    d.io.cdbs(ALU_NUM).valid.poke(true.B);d.io.cdbs(ALU_NUM).id.poke(10.U)
    d.clock.step();d.lsuIO.out_valid.expect(false.B)
    d.io.cdbs(ALU_NUM).valid.poke(false.B);d.lsuIO.robs(0).ready.poke(true.B)
    d.clock.step();d.lsuIO.out_valid.expect(true.B);d.lsuIO.out_addr.expect("h1004".U)

    // A younger load must not bypass the head and miss bytes that
    // are still in the committed store buffer. Wake the head and verify
    // that the younger load is forwarded exactly once without a read.
    fresh()
    d.lsuIO.store_valid(0).poke(true.B);d.lsuIO.store_addr(0).poke(0x2600.U)
    d.lsuIO.store_value(0).poke("haabbccdd".U);d.lsuIO.store_mask(0).poke(15.U)
    d.io.rs(0).id.poke(12.U);d.io.rs(0).q1.poke(5.S)
    d.io.rs(1).id.poke(13.U);d.io.rs(1).v1.poke(0x2600.U)
    d.io.valid_num.poke(2.U);d.clock.step();d.io.valid_num.poke(0.U)
    for(_<-0 until 2){
      d.lsuIO.out_valid.expect(false.B);d.io.out_cdb.valid.expect(false.B);d.clock.step()
    }
    d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(5.U)
    d.io.cdbs(0).value.poke(0x2708.U);d.clock.step();d.io.cdbs(0).valid.poke(false.B)
    d.lsuIO.out_addr.expect(0x2708.U)
    val firstLoad=ack()
    d.lsuIO.out_valid.expect(false.B);d.io.out_cdb.valid.expect(true.B)
    d.io.out_cdb.id.expect(13.U);d.io.out_cdb.value.expect("haabbccdd".U)
    d.clock.step();response(firstLoad,17)
    d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(12.U);d.io.out_cdb.value.expect(17.U)
    d.clock.step();d.lsuIO.addr_valid.poke(false.B);d.io.out_cdb.valid.expect(false.B)
    d.lsuIO.out_valid.expect(false.B)

    // Producer 63 precedes the redirect at tag 0, while tag 1 is squashed.
    fresh();val older=pending(63,0x1000);val younger=pending(1,0x1004)
    d.io.squash_valid.poke(true.B);d.io.clear_id.poke(0.S)
    response(older,123);d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(63.U)
    d.clock.step();d.io.squash_valid.poke(false.B)
    response(younger,456);d.io.out_cdb.valid.expect(false.B)
    d.clock.step();d.lsuIO.addr_valid.poke(false.B)
    val next=pending(40,0x2000);response(next,789)
    d.io.out_cdb.valid.expect(true.B);d.io.out_cdb.id.expect(40.U);d.io.out_cdb.value.expect(789.U)
    d.clock.step();d.lsuIO.addr_valid.poke(false.B);d.io.out_cdb.valid.expect(false.B)
  }
  println("PASS LSU: full-slot overlap, forwarded CDB collision, store ordering, CDB handoff, squash/drain")
}
