package cpu2026

import chisel3._
import chiseltest._
import chiseltest.RawTester.test
import Committer.Committer
import Config.CPUConfig._

object CommitterTests extends App {
  def tag(id: Int): UInt = (id & ((1 << tagBits) - 1)).U
  case class Entry(id: Int, dest: Int = 1, value: Int = 0,
                   kind: Int = 0, ready: Boolean = true)
  test(new Committer){ d =>
    def idle(): Unit = {
      d.io.valid_num.poke(0.U)
      d.io.clear_valid.poke(false.B)
      d.io.store_received.poke(false.B)
      d.io.cdbs.foreach{c=>c.valid.poke(false.B);c.id.poke(0.U);c.dest.poke(0.S);c.value.poke(0.U)}
      d.io.in_robs.foreach{r=>r.id.poke(0.U);r.dest.poke(0.S);r.value.poke(0.U);r.type_.poke(0.S);r.ready.poke(false.B)}
    }
    def checkLive():Unit={
      val l=d.io.out_l.peek().litValue.toInt
      val r=d.io.out_r.peek().litValue.toInt
      val mask=(0 until ((r-l+ROBWidth)%ROBWidth)).foldLeft(BigInt(0)){
        (m,i)=>m.setBit((l+i)%ROBWidth)
      }
      d.io.out_live.expect(mask.U)
    }
    def clear(): Unit = {
      idle();d.io.clear_valid.poke(true.B)
      d.io.out_commit_num.expect(0.U);d.io.out_store_valid.expect(false.B)
      d.io.out_predictor_valid.expect(false.B);d.io.out_flush.expect(false.B)
      d.io.out_reg_valid.foreach(_.expect(false.B))
      d.clock.step();idle();checkLive();d.io.out_space.expect((ROBWidth-1).U)
    }
    def enqueue(es: Entry*): Unit = {
      d.io.valid_num.poke(es.size.U)
      es.zipWithIndex.foreach{case(e,i)=>
        val r=d.io.in_robs(i)
        r.id.poke(tag(e.id));r.dest.poke(e.dest.S);r.value.poke(e.value.U)
        r.type_.poke(e.kind.S);r.ready.poke(e.ready.B)
      }
    }
    def wb(lane: Int, e: Entry): Unit = {
      d.io.out_reg_valid(lane).expect((e.dest!=0).B)
      d.io.out_reg_id(lane).expect(e.dest.U)
      d.io.out_reg_prod(lane).expect(tag(e.id))
      d.io.out_reg_val(lane).expect(e.value.U)
    }
    clear()
    // Full-width retirement plus simultaneous full-width enqueue, through wrap.
    var group=(0 until issueWidth).map(i=>Entry(i+1,5,100+i))
    enqueue(group:_*);d.clock.step();idle();checkLive()
    for(round<-0 until 40){
      d.io.out_commit_num.expect(issueWidth.U)
      group.zipWithIndex.foreach{case(e,i)=>wb(i,e)}
      d.io.out_l.expect(((round*issueWidth)%ROBWidth).U)
      val next=(0 until issueWidth).map(i=>Entry((round+1)*issueWidth+i+1,5,200+round*issueWidth+i))
      if(round<39)enqueue(next:_*)
      d.clock.step();idle();checkLive();group=next
    }
    d.io.out_commit_num.expect(0.U);d.io.out_l.expect(d.io.out_r.peek())

    // Fill all usable slots behind a missing head. Four CDB/ready
    // retirements release four slots at this edge, three at reused indices.
    clear()
    val full=(0 until ROBWidth-1).map(i=>Entry(500+i,7,i,ready=i!=0))
    for(chunk<-full.grouped(issueWidth)){enqueue(chunk:_*);d.clock.step();idle()}
    d.io.out_space.expect(0.U)
    d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(tag(500))
    d.io.cdbs(0).dest.poke(7.S);d.io.cdbs(0).value.poke(0.U)
    d.io.out_space.expect(issueWidth.U);d.io.out_commit_num.expect(issueWidth.U)
    val refill=(0 until issueWidth).map(i=>Entry(600+i,8,200+i))
    enqueue(refill:_*);d.clock.step();idle();checkLive()
    for(chunk<-(full.drop(issueWidth)++refill).grouped(issueWidth)){
      checkLive()
      d.io.out_commit_num.expect(chunk.size.U)
      chunk.zipWithIndex.foreach{case(e,i)=>wb(i,e)}
      d.clock.step()
    }
    d.io.out_l.expect(d.io.out_r.peek())

    // A store leaving RS must be visible for forwarding before FIFO acceptance.
    clear();enqueue(Entry(700,0,0,4,ready=false));d.clock.step();idle();checkLive()
    val store=d.io.cdbs(ALU_NUM)
    store.valid.poke(true.B);store.id.poke(tag(700))
    store.dest.poke(0x1004.S);store.value.poke(0x5678.U)
    d.io.out_robs(0).ready.expect(true.B);d.io.out_robs(0).dest.expect(0x1004.S)
    d.io.out_robs(0).value.expect(0x5678.U);d.io.out_commit_num.expect(0.U)
    d.io.out_stores(0).ready.expect(true.B)
    d.io.out_stores(0).dest.expect(0x1004.S);d.io.out_stores(0).value.expect(0x5678.U)
    d.clock.step();idle();checkLive();d.io.out_store_valid.expect(true.B)
    d.io.out_store_addr.expect(0x1004.U);d.io.out_store_value.expect(0x5678.U)

    // A store address can have the bit pattern of a BRU destination.
    // It must reach the forwarding port and retire without becoming a branch.
    clear();enqueue(Entry(701,0,0,2,ready=false));d.clock.step();idle();checkLive()
    store.valid.poke(true.B);store.id.poke(tag(701))
    store.dest.poke((-2).S);store.value.poke(0x1235.U)
    d.io.out_stores(0).dest.expect((-2).S);d.io.out_stores(0).value.expect(0x1235.U)
    d.io.out_store_valid.expect(true.B);d.io.out_store_addr.expect("hfffffffe".U)
    d.io.out_store_value.expect(0x1235.U);d.io.out_flush.expect(false.B)
    d.io.store_received.poke(true.B);d.io.out_commit_num.expect(1.U)
    d.clock.step();idle();checkLive();d.io.out_store_valid.expect(false.B)

    // Start a full group at the last slot so the lane indices wrap to 0.
    clear()
    for(n<-0 until ROBWidth-1){
      enqueue(Entry(n+1));d.clock.step();idle();checkLive()
      d.io.out_commit_num.expect(1.U);d.clock.step()
    }
    d.io.out_l.expect((ROBWidth-1).U)
    val wrapped=(0 until issueWidth).map(i=>Entry(100+i,6,100+i))
    enqueue(wrapped:_*);d.clock.step();idle();checkLive();d.io.out_commit_num.expect(issueWidth.U)
    wrapped.zipWithIndex.foreach{case(e,i)=>wb(i,e)}
    d.clock.step();d.io.out_l.expect((issueWidth-1).U);d.io.out_commit_num.expect(0.U)

    // A ready younger instruction cannot pass a hole; CDB completion is retained.
    clear();enqueue(Entry(1,value=11),Entry(2,ready=false),Entry(3,value=33),Entry(4,value=44))
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(1.U)
    d.clock.step();d.io.out_commit_num.expect(0.U)
    d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(2.U)
    d.io.cdbs(0).dest.poke(7.S);d.io.cdbs(0).value.poke(22.U)
    d.io.out_commit_num.expect(3.U);wb(0,Entry(2,7,22))
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(0.U)

    // Simultaneous full-width CDB bypass and enqueue cannot lose either group.
    clear();enqueue((0 until issueWidth).map(i=>Entry(300+i,ready=false)):_*)
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(0.U)
    for(i<-0 until issueWidth){
      d.io.cdbs(i).valid.poke(true.B);d.io.cdbs(i).id.poke(tag(300+i))
      d.io.cdbs(i).dest.poke((5+i).S);d.io.cdbs(i).value.poke((900+i).U)
    }
    enqueue((0 until issueWidth).map(i=>Entry(400+i,9,1000+i)):_*)
    d.io.out_commit_num.expect(issueWidth.U)
    for(i<-0 until issueWidth)wb(i,Entry(300+i,5+i,900+i))
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(issueWidth.U)
    for(i<-0 until issueWidth)wb(i,Entry(400+i,9,1000+i))
    d.clock.step();d.io.out_commit_num.expect(0.U)

    // An older register can retire before a blocked store; payload stays stable.
    clear();enqueue(Entry(1,value=11),Entry(2,0x100,0x55,1),Entry(3,value=33),Entry(4,0x200,0x66,4))
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(1.U)
    d.io.out_store_valid.expect(true.B);d.io.out_store_mask.expect(1.U)
    d.clock.step()
    for(_<-0 until 4){
      d.io.out_commit_num.expect(0.U);d.io.out_store_valid.expect(true.B)
      d.io.out_store_addr.expect(0x100.U);d.io.out_store_value.expect(0x55.U)
      d.io.out_reg_valid.foreach(_.expect(false.B));d.clock.step()
    }
    d.io.store_received.poke(true.B);d.io.out_commit_num.expect(1.U)
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(1.U);wb(0,Entry(3,value=33))
    d.io.out_store_addr.expect(0x200.U);d.io.out_store_mask.expect(15.U)
    d.io.store_received.poke(true.B);d.io.out_commit_num.expect(2.U)
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(0.U)

    // Two ready branches use the existing single predictor update port in order.
    clear();enqueue(Entry(1,0,0,-0x101),Entry(2,value=22),Entry(3,0,0,-0x105),Entry(4,value=44))
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(2.U)
    d.io.out_predictor_valid.expect(true.B);d.io.out_predictor_addr.expect(0x100.U)
    wb(1,Entry(2,value=22));d.io.out_reg_valid(3).expect(false.B)
    d.clock.step();d.io.out_commit_num.expect(2.U);d.io.out_predictor_addr.expect(0x104.U)
    wb(1,Entry(4,value=44));d.clock.step()

    // Recover before an older missing result completes. A same-cycle enqueue and
    // a stale younger branch result must not survive the truncated ROB window.
    clear();enqueue(Entry(101,5,ready=false),Entry(102,0x500,0,-0x201,ready=false),
      Entry(103,0x600,0,-0x205,ready=false),Entry(104,0x800,123,4))
    d.clock.step();idle();checkLive();enqueue(Entry(105,6,55))
    d.io.cdbs(ALU_NUM+1).valid.poke(true.B);d.io.cdbs(ALU_NUM+1).id.poke(tag(102))
    d.io.cdbs(ALU_NUM+1).dest.poke((-2).S);d.io.cdbs(ALU_NUM+1).value.poke(1.U)
    d.io.out_flush.expect(true.B);d.io.out_flushval.expect(tag(102))
    d.io.out_newaddr.expect(0x500.U);d.io.out_commit_num.expect(0.U)
    d.clock.step();idle();checkLive();d.io.out_r.expect(2.U);d.io.out_l.expect(0.U)
    d.io.out_space.expect((ROBWidth-3).U);d.io.out_flush.expect(false.B)
    d.io.cdbs(ALU_NUM+1).valid.poke(true.B);d.io.cdbs(ALU_NUM+1).id.poke(tag(103))
    d.io.cdbs(ALU_NUM+1).dest.poke((-2).S);d.io.cdbs(ALU_NUM+1).value.poke(1.U)
    d.io.out_flush.expect(false.B)
    d.io.cdbs(0).valid.poke(true.B);d.io.cdbs(0).id.poke(tag(101))
    d.io.cdbs(0).dest.poke(5.S);d.io.cdbs(0).value.poke(77.U)
    enqueue(Entry(110,7,88));d.io.out_commit_num.expect(2.U)
    wb(0,Entry(101,5,77));d.io.out_predictor_valid.expect(true.B)
    d.io.out_predictor_res.expect(1.U);d.io.out_flush.expect(false.B)
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(1.U);wb(0,Entry(110,7,88))
    d.io.out_store_valid.expect(false.B);d.clock.step()

    // An older unresolved branch may squash a previously recovered younger one.
    // Exercise every physical ROB position, including tail wrap.
    for(start<-0 until ROBWidth){
      clear()
      for(n<-0 until start){enqueue(Entry(n+1));d.clock.step();idle();checkLive();d.clock.step()}
      enqueue(Entry(201,0x700,0,-0x301,ready=false),Entry(202,0x800,0,-0x305,ready=false),Entry(203,9,99))
      d.clock.step();idle();checkLive()
      d.io.cdbs(ALU_NUM+1).valid.poke(true.B);d.io.cdbs(ALU_NUM+1).id.poke(tag(202))
      d.io.cdbs(ALU_NUM+1).dest.poke((-2).S);d.io.cdbs(ALU_NUM+1).value.poke(1.U)
      d.io.out_flush.expect(true.B);d.io.out_newaddr.expect(0x800.U)
      d.clock.step();idle();checkLive();d.io.out_r.expect(((start+2)%ROBWidth).U)
      d.io.cdbs(ALU_NUM+1).valid.poke(true.B);d.io.cdbs(ALU_NUM+1).id.poke(tag(201))
      d.io.cdbs(ALU_NUM+1).dest.poke((-2).S);d.io.cdbs(ALU_NUM+1).value.poke(1.U)
      d.io.out_flush.expect(true.B);d.io.out_newaddr.expect(0x700.U)
      d.io.out_commit_num.expect(1.U)
      d.clock.step();idle();checkLive();d.io.out_r.expect(((start+1)%ROBWidth).U)
      d.io.out_l.expect(((start+1)%ROBWidth).U)
      d.io.out_commit_num.expect(0.U);d.io.out_flush.expect(false.B)
    }

    // Mispredict at every lane: commit the branch, suppress all younger effects.
    for(branchLane<-0 until issueWidth){
      clear()
      val es=(0 until issueWidth).map(i=>
        if(i==branchLane) Entry(10+i,0x400,1,-0x101)
        else if(i>branchLane) Entry(10+i,0x800,123,4)
        else Entry(10+i,5,10+i))
      enqueue(es:_*);d.clock.step();idle();checkLive()
      d.io.out_commit_num.expect((branchLane+1).U)
      d.io.out_flush.expect(true.B);d.io.out_flushval.expect((10+branchLane).U)
      d.io.out_newaddr.expect(0x400.U);d.io.out_store_valid.expect(false.B)
      for(i<-branchLane until issueWidth)d.io.out_reg_valid(i).expect(false.B)
      d.clock.step();clear()
    }
    // Halt and x0 still occupy retirement slots but cannot update younger state.
    clear();enqueue(Entry(1,0,123),Entry(2,-1),Entry(3,value=33))
    d.clock.step();idle();checkLive();d.io.out_commit_num.expect(2.U)
    d.io.out_halt.expect(true.B);d.io.out_reg_valid.foreach(_.expect(false.B))
    clear()
  }
  println(s"PASS Committer: $issueWidth-wide retirement, 40 wrap rounds, CDB holes, store ACK/backpressure, branch ordering/flush, halt and x0")
}
