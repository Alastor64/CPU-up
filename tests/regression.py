#!/usr/bin/env python3
"""Self-checking RV32IM programs. No assembler required; runs real generated RTL.

Usage: python3 tests/regression.py --sim build/sim [--seeds 20]
For randomized independent AXI stalls use --sim build-stress/sim.
"""
import argparse
import os
import random
import re
import subprocess
from pathlib import Path
MASK = 0xffffffff
SUCCESS = 0x5a17c0de

def s(x): return (x & MASK) - (0x100000000 if x & 0x80000000 else 0)
def i(op, rd, f3, r1, imm): return ((imm & 4095) << 20) | r1 << 15 | f3 << 12 | rd << 7 | op
def r(rd, f3, a, b, f7=0): return f7 << 25 | b << 20 | a << 15 | f3 << 12 | rd << 7 | 0x33
def st(f3, base, value, imm=0):
    imm &= 4095
    return (imm >> 5) << 25 | value << 20 | base << 15 | f3 << 12 | (imm & 31) << 7 | 0x23
def branch(f3, a, b, off):
    assert off % 2 == 0 and -4096 <= off < 4096
    off &= 8191
    return (off >> 12) << 31 | ((off >> 5) & 63) << 25 | b << 20 | a << 15 | f3 << 12 | ((off >> 1) & 15) << 8 | ((off >> 11) & 1) << 7 | 0x63
def jal(rd, off):
    assert off % 2 == 0 and -(1 << 20) <= off < (1 << 20)
    off &= (1 << 21) - 1
    return (off >> 20) << 31 | ((off >> 1) & 1023) << 21 | ((off >> 11) & 1) << 20 | ((off >> 12) & 255) << 12 | rd << 7 | 0x6f

def arithmetic(f3, f7, a, b):
    if f7 == 1:
        if f3 == 0: return a*b & MASK
        if f3 == 1: return (s(a)*s(b) >> 32) & MASK
        if f3 == 2: return (s(a)*b >> 32) & MASK
        if f3 == 3: return (a*b >> 32) & MASK
        sign = f3 in (4, 6)
        aa, bb = (s(a), s(b)) if sign else (a, b)
        if bb == 0: return a if f3 in (6, 7) else MASK
        q = abs(aa)//abs(bb) * (-1 if (aa < 0) != (bb < 0) else 1)
        return (aa-q*bb if f3 in (6, 7) else q) & MASK
    return [lambda: a-b if f7 == 32 else a+b, lambda: a << (b & 31),
            lambda: int(s(a)<s(b)), lambda: int(a<b), lambda: a^b,
            lambda: s(a) >> (b&31) if f7 == 32 else a >> (b&31),
            lambda: a|b, lambda: a&b][f3]() & MASK

class Program:
    def __init__(self): self.code=[]; self.checks=0; self.data=[]
    @property
    def pc(self): return len(self.code)*4
    def emit(self, *xs): self.code.extend(x & MASK for x in xs)
    def emit_data(self, address, *words): self.data.append((address,words))
    def li(self, rd, value):
        value &= MASK
        hi = ((value+2048) >> 12) & 0xfffff
        self.emit(hi << 12 | rd << 7 | 0x37, i(0x13,rd,0,rd,value & 4095))
    def check(self, reg, value):
        self.checks += 1
        self.li(27, value)
        self.emit(branch(0,reg,27,16), i(0x13,30,0,0,self.checks), 0x80000fb7, st(2,31,30))
    def finish(self):
        self.li(30,SUCCESS); self.emit(0x80000fb7, st(2,31,30), jal(0,0))
        data = b''.join(x.to_bytes(4,'little') for x in self.code)
        image = 'CPU2026-OJ 1\n1000000 10\n@00000000\n'+'\n'.join(data[n:n+16].hex(' ') for n in range(0,len(data),16))+'\n'
        for address,words in self.data:
            data = b''.join(x.to_bytes(4,'little') for x in words)
            image += f'@{address:08x}\n'+'\n'.join(data[n:n+16].hex(' ') for n in range(0,len(data),16))+'\n'
        return image

def directed():
    p=Program()
    edges=[0,1,31,32,0x7fffffff,0x80000000,0x80000001,0xfffffffe,0xffffffff]
    # All M operations, including division by zero and signed overflow.
    for a in edges:
        for b in edges:
            p.li(5,a); p.li(6,b)
            for f3 in range(8):
                p.emit(r(10,f3,5,6,1)); p.check(10,arithmetic(f3,1,a,b))
    for a,b in [(x,y) for x in edges for y in [0,1,31,32,0xffffffff]]:
        p.li(5,a); p.li(6,b)
        for f3,f7 in [(f,0) for f in range(8)]+[(0,32),(5,32)]:
            p.emit(r(10,f3,5,6,f7)); p.check(10,arithmetic(f3,f7,a,b))
    for immediate in [-2048,-1,0,1,2047]:
        a=0x80001234; p.li(5,a)
        for f3 in [0,2,3,4,6,7]:
            p.emit(i(0x13,10,f3,5,immediate)); p.check(10,arithmetic(f3,0,a,immediate&MASK))
    for a in edges:
        p.li(5,a)
        for shift in [0,1,16,31]:
            for f3,high in [(1,0),(5,0),(5,1024)]:
                p.emit(i(0x13,10,f3,5,high+shift))
                p.check(10,arithmetic(f3,32 if high else 0,a,shift))
    p.emit(i(0x13,0,0,0,123)); p.check(0,0)
    # 0x0ff00513 is an ordinary ADDI in the 2026 harness, never a halt.
    p.emit(i(0x13,10,0,0,255)); p.check(10,255)
    pc=p.pc; p.emit(0x12345000 | 10 << 7 | 0x17); p.check(10,pc+0x12345000)
    # JAL writes PC+4 and redirects, skipping a wrong-path MMIO store.
    p.li(31,0x80000000)
    pc=p.pc; p.emit(jal(10,12),st(2,31,0),i(0x13,10,0,0,0)); p.check(10,pc+4)
    # JALR rd == rs1 must read the OLD value, and clear target bit zero.
    target=p.pc+28; p.li(10,target+5)
    pc=p.pc; p.emit(i(0x67,10,0,10,-4),st(2,31,0),i(0x13,10,0,0,0),jal(0,0),jal(0,0)); p.check(10,pc+4)
    # Both outcomes for every conditional branch, including sign boundaries.
    for a,b in [(0,0),(1,2),(0x80000000,1),(0xffffffff,0),(0x7fffffff,0x80000000)]:
        p.li(5,a); p.li(6,b)
        outcomes={0:a==b,1:a!=b,4:s(a)<s(b),5:s(a)>=s(b),6:a<b,7:a>=b}
        for f3,taken in outcomes.items():
            p.emit(i(0x13,10,0,0,0),branch(f3,5,6,12),i(0x13,10,0,0,1),jal(0,8),i(0x13,10,0,0,2))
            p.check(10,2 if taken else 1)
    # Backward branch, WAW, and ROB wrap many times.
    p.li(5,130); p.li(10,0)
    loop=p.pc; p.emit(i(0x13,10,0,10,1),i(0x13,5,0,5,-1)); p.emit(branch(1,5,0,loop-p.pc)); p.check(10,130)
    # Byte/halfword masks on cold misses, hits and conflicting replacements.
    base=0x100000
    for k in range(10):
        p.li(20,base+k*512); p.li(5,0x12345678+k); p.emit(st(2,20,5))
    for k in range(10):
        p.li(20,base+k*512); p.emit(i(3,10,2,20,0)); p.check(10,0x12345678+k)
        value=0x12345678+k
        for offset in range(4):
            byte=(0x80+offset*17+k)&255
            p.li(5,byte); p.emit(st(0,20,5,offset)); value=(value & ~(255<<(8*offset))) | byte<<(8*offset)
            p.emit(i(3,10,0,20,offset)); p.check(10,(byte-256)&MASK)
            p.emit(i(3,10,4,20,offset)); p.check(10,byte)
            p.emit(i(3,10,2,20,0)); p.check(10,value)
        for offset in [0,2]:
            p.li(5,0x8001+k); p.emit(st(1,20,5,offset))
            p.emit(i(3,10,1,20,offset)); p.check(10,(0x8001+k-65536)&MASK)
            p.emit(i(3,10,5,20,offset)); p.check(10,0x8001+k)
        # Negative load offset.
        p.emit(i(0x13,20,0,20,4),i(3,10,5,20,-2)); p.check(10,0x8001+k)
    # Cold partial stores must fetch untouched bytes; twelve aliases force dirty eviction.
    for k in range(12):
        p.li(20,0x180000+k*512); p.li(5,0x80+k); p.emit(st(0,20,5,1))
        p.emit(i(3,10,2,20,0)); p.check(10,(0x80+k)<<8)
        p.emit(i(3,10,4,20,0)); p.check(10,0)
        p.emit(i(3,10,5,20,0)); p.check(10,(0x80+k)<<8)
    # Merge a forwarded byte with memory while an older division delays retirement.
    p.li(20,0x200000);p.li(5,0x11223344);p.emit(st(2,20,5));p.emit(i(3,11,2,20,0))
    p.li(5,0xaa);p.li(6,0x7fffffff);p.li(7,3)
    p.emit(r(15,4,6,7,1),st(0,20,5,1),i(3,10,2,20,0));p.check(10,0x1122aa44)
    # An older store with an unresolved base must block a younger overlapping load.
    p.li(5,0x66778899);p.li(6,0x200000);p.li(7,1)
    p.emit(r(21,5,6,7,1),st(2,21,5),i(3,10,2,20,0));p.check(10,0x66778899)
    # Accumulate ready WAW/RAW instructions behind a long-latency older DIV.
    # Retirement and new renames overlap; younger values/producers must survive.
    for k in range(16):
        p.li(6,0x7fffffff);p.li(7,3)
        p.emit(r(15,4,6,7,1),i(0x13,10,0,0,11+k),i(0x13,10,0,0,22+k),
               i(0x13,11,0,0,33+k),i(0x13,12,0,0,44+k),
               i(0x13,10,0,10,1),r(13,0,10,11))
        p.check(10,23+k);p.check(11,33+k);p.check(12,44+k);p.check(13,56+2*k)
    # Eight independent cold loads exceed the four load slots and force reuse.
    # Delay the checks so misses overlap and mixed widths exercise saved metadata.
    burst=0x280000
    values=[0x80ff7f01,0x00008001,0x11228044,0xff7f0080,
            0x01020304,0x0080abcd,0x80011234,0xdeadbeef]
    p.emit_data(burst,*values)
    for k in range(8): p.li(20+k,burst+4*k)
    p.emit(i(3,10,2,20,0),i(3,11,5,21,0),i(3,12,0,22,1),i(3,13,2,23,0),
           i(3,14,2,24,0),i(3,15,4,25,2),i(3,16,1,26,2),i(3,17,2,27,0))
    expected=[values[0],0x8001,0xffffff80,values[3],values[4],0x80,0xffff8001,values[7]]
    for k,value in enumerate(expected): p.check(10+k,value)
    # Keep a taken branch behind DIV so wrong-path cold loads become outstanding.
    # Flush must drain them without delivering their data after slot reuse.
    p.li(6,0x7fffffff);p.li(7,3);p.emit(r(15,4,6,7,1))
    p.li(5,1);p.li(6,1)
    branch_pc=p.pc;branch_index=len(p.code);p.emit(0)
    for k in range(4): p.li(20+k,burst+4*k)
    p.emit(i(3,10,2,20,0),i(3,11,2,21,0),i(3,12,2,22,0),i(3,13,2,23,0),
           i(0x13,10,0,0,99))
    p.code[branch_index]=branch(0,5,6,p.pc-branch_pc)
    p.li(10,0x55);p.check(10,0x55)
    for k in range(4): p.li(20+k,burst+4*k)
    p.emit(i(3,10,2,20,0),i(3,11,2,21,0),i(3,12,2,22,0),i(3,13,2,23,0))
    for k in range(4): p.check(10+k,values[k])
    # Early recovery must preserve older unresolved producers/stores and rebuild
    # rename across WAWs on the discarded path, at each instruction alignment.
    for pad in range(4):
        p.li(5,1000);p.li(6,7);p.li(20,0x2b0000+pad*4)
        for _ in range(pad): p.emit(i(0x13,0,0,0,0))
        p.emit(r(10,5,5,6,1),i(0x13,11,0,10,1),st(2,20,11))
        branch_pc=p.pc;branch_index=len(p.code);p.emit(0)
        p.emit(i(0x13,10,0,0,99),i(0x13,11,0,0,88),st(2,20,11))
        p.code[branch_index]=branch(0,5,5,p.pc-branch_pc)
        p.emit(i(0x13,12,0,10,2),i(3,13,2,20,0))
        p.check(10,142);p.check(11,143);p.check(12,144);p.check(13,143)
    # Resolve a branch from a cold load while younger DIVs/loads are in flight.
    # Correct-path requests reuse the same execution units after stale responses.
    for k in range(4):
        cold=0x2c0000+k*0x100
        p.emit_data(cold,1,0xdeadbeef,0xabcdef01,0x12345678)
        p.li(20,cold);p.li(5,1000);p.li(6,7);p.li(7,1)
        p.emit(i(3,10,2,20,0))
        branch_pc=p.pc;branch_index=len(p.code);p.emit(0)
        for rd in range(11,15): p.emit(r(rd,5,5,6,1))
        p.emit(i(3,15,2,20,4),i(3,16,2,20,8),st(2,20,5,12))
        p.code[branch_index]=branch(0,10,7,p.pc-branch_pc)
        p.emit(r(11,7,5,6,1),i(3,15,2,20,4),i(3,16,2,20,12))
        p.check(10,1);p.check(11,6);p.check(15,0xdeadbeef);p.check(16,0x12345678)
    # A younger branch can recover first; the older DIV-dependent branch then
    # overrides it. Neither its wrong-path store nor younger renames may survive.
    p.li(5,1000);p.li(6,7);p.li(7,142);p.li(20,0x2d0000)
    p.li(11,33);p.emit(st(2,20,11),r(10,5,5,6,1))
    older_pc=p.pc;older_index=len(p.code);p.emit(0)
    younger_pc=p.pc;younger_index=len(p.code);p.emit(0)
    p.emit(i(0x13,11,0,0,99))
    p.code[younger_index]=branch(0,5,5,p.pc-younger_pc)
    p.emit(i(0x13,11,0,0,44),st(2,20,11))
    for _ in range(16): p.emit(i(0x13,0,0,0,0))
    p.code[older_index]=branch(0,10,7,p.pc-older_pc)
    p.emit(i(3,12,2,20,0));p.check(10,142);p.check(11,33);p.check(12,33)
    # Exceed the committed-store capacity and overlap byte/halfword/word writes.
    # Loads must observe buffer age order, then younger ROB stores, before drain.
    committed=0x290000
    p.li(20,committed);p.li(5,0x11223344);p.emit(st(2,20,5))
    p.li(5,0xaa);p.emit(st(0,20,5,1))
    p.li(5,0xbeef);p.emit(st(1,20,5,2))
    for k in range(5):
        p.li(21,committed+0x10+4*k);p.li(5,0x100+k);p.emit(st(2,21,5))
    p.emit(i(3,10,2,20,0));p.check(10,0xbeefaa44)
    for k in range(5):
        p.li(21,committed+0x10+4*k);p.emit(i(3,11,2,21,0));p.check(11,0x100+k)
    # Young cold loads overlap older committed bytes in two words and miss in two
    # independent words. Replay must preserve stores before the head can retire.
    p.emit_data(committed+0x40,0x11223344,0x55667788,0x99aabbcc,0xddeeff00)
    p.li(20,committed+0x40);p.li(5,0xaa);p.emit(st(0,20,5,1))
    p.li(5,0xbeef);p.emit(st(1,20,5,2))
    p.li(21,committed+0x44);p.li(5,0x01020304);p.emit(st(2,21,5))
    p.li(22,committed+0x48);p.li(23,committed+0x4c)
    p.emit(i(3,10,2,20,0),i(3,11,2,21,0),i(3,12,2,22,0),i(3,13,2,23,0))
    p.check(10,0xbeefaa44);p.check(11,0x01020304)
    p.check(12,0x99aabbcc);p.check(13,0xddeeff00)
    p.emit(i(3,14,2,20,0));p.check(14,0xbeefaa44)
    # A hot multi-group loop exercises back-to-back load-hit queries and redirects.
    p.li(5,1000);loop=p.pc
    for _ in range(32): p.emit(i(0x13,0,0,0,0))
    p.emit(i(0x13,5,0,5,-1))
    p.emit(branch(1,5,0,loop-p.pc))
    p.check(5,0)
    # A warmed BTB must redirect JAL at fetch without a second Issuer redirect.
    p.li(5,1000);loop=p.pc
    for _ in range(8): p.emit(i(0x13,0,0,0,0))
    p.emit(i(0x13,5,0,5,-1))
    exit_pc=p.pc;exit_index=len(p.code);p.emit(0)
    p.emit(jal(0,loop-p.pc))
    p.code[exit_index]=branch(0,5,0,p.pc-exit_pc)
    p.check(5,0)
    # Six dirty words alias one four-way set, followed by partial updates.
    victim_base=0x600000
    for round_ in range(3):
        for k in range(6):
            p.li(20,victim_base+k*4096);p.li(5,0x12340000+round_*32+k)
            p.emit(st(2,20,5))
        for k in [0,1,5,2,4,3]:
            p.li(20,victim_base+k*4096);p.emit(i(3,10,2,20,0))
            p.check(10,0x12340000+round_*32+k)
        p.li(20,victim_base);p.li(5,0xab);p.emit(st(0,20,5,1),i(3,10,2,20,0))
        p.check(10,0x1234ab00+round_*32)
    # A stream of dirty conflicts fills the write-response queue. Re-read in
    # reverse order while the newest evictions may still be waiting for B.
    stream_base=0x700000
    for k in range(24):
        p.li(20,stream_base+k*4096);p.li(5,0x10203000+k)
        p.emit(st(2,20,5))
    for k in range(23,-1,-1):
        p.li(20,stream_base+k*4096);p.emit(i(3,10,2,20,0))
        p.check(10,0x10203000+k)
    # One JALR PC alternates targets; stale BTB targets must be rejected.
    p.li(5,0);p.li(6,12);p.li(10,0)
    target_init=len(p.code);p.li(8,0)
    toggle_init=len(p.code);p.li(9,0)
    loop=p.pc
    p.emit(r(8,4,8,9),i(0x67,1,0,8,0),i(0x13,5,0,5,1))
    p.emit(branch(1,5,6,loop-p.pc))
    skip_index=len(p.code);skip_pc=p.pc;p.emit(0)
    target_a=p.pc;p.emit(i(0x13,10,0,10,3),i(0x67,0,0,1,0))
    target_b=p.pc;p.emit(i(0x13,10,0,10,7),i(0x67,0,0,1,0))
    p.code[skip_index]=jal(0,p.pc-skip_pc)
    for index,reg,value in [(target_init,8,target_a),(toggle_init,9,target_a^target_b)]:
        init=Program();init.li(reg,value);p.code[index:index+2]=init.code
    p.check(10,60)
    # Interleaved streams consume words eight bytes ahead of the initial misses.
    for k in range(8):
        a=0x800000+k*0x100; b=0x900000+k*0x100
        av=0x12340000+k; bv=0x56780000+k
        p.emit_data(a,av,0,av+16); p.emit_data(b,bv,0,bv+16)
        p.li(20,a); p.li(21,b)
        p.emit(i(3,10,2,20,0),i(3,11,2,21,0),i(3,12,2,20,8),i(3,13,2,21,8))
        for rd,value in [(10,av),(11,bv),(12,av+16),(13,bv+16)]: p.check(rd,value)
    # Vary the distance from the miss to a store on the predicted word. The
    # store must win whether or not the speculative response has arrived.
    for k,padding in enumerate([0,1,4,16]*3):
        a=0xa00000+k*0x100; value=0x11223344; byte=0x80+k
        p.emit_data(a,k+1,0,value); p.li(20,a); p.li(5,byte)
        p.emit(i(3,10,2,20,0))
        for _ in range(padding): p.emit(i(0x13,0,0,0,0))
        p.emit(st(0,20,5,9),i(3,11,2,20,8))
        p.check(10,k+1); p.check(11,(value&~0xff00)|(byte<<8))
    # A dirty Cache word can be newer than a speculative RAM read. Test both
    # a hit and a later miss after store-only conflicts evict the dirty word.
    for k in range(8):
        a=0xb00000+k*0x100; fresh=0xcaf00000+k
        p.emit_data(a,k+1,0,0xdeadbeef); p.li(20,a); p.li(5,fresh)
        p.emit(st(2,20,5,8)); p.li(6,0x7fffffff); p.li(7,3)
        p.emit(r(15,4,6,7,1),i(3,10,2,20,0),r(22,7,10,10,1),r(21,0,20,22))
        if k>=4:
            for alias in range(1,5):
                p.li(23,a+8+4096*alias); p.li(5,0x24680000+alias)
                p.emit(st(2,23,5))
        p.emit(i(3,11,2,21,8)); p.check(10,k+1); p.check(11,fresh)
    # All readers of a shared R need their own shift, extension and LSU tag.
    for k in range(8):
        a=0xc00000+k*64
        p.emit_data(a,k,0,0x80ff7f01); p.li(20,a)
        p.emit(i(3,10,2,20,0),i(3,11,2,20,8),i(3,12,0,20,11),i(3,13,5,20,10))
        for rd,value in [(10,k),(11,0x80ff7f01),(12,0xffffff80),(13,0x80ff)]: p.check(rd,value)
    # At the last RAM word the independent AXI slave rejects any out-of-range AR.
    p.emit_data(0x0ffffffc,0xab123456); p.li(20,0x0ffffffc)
    p.emit(i(3,10,2,20,0)); p.check(10,0xab123456)
    return p

def random_program(seed):
    rng=random.Random(seed); p=Program(); regs=[0]*32
    for rd in range(1,26):
        regs[rd]=rng.getrandbits(32); p.li(rd,regs[rd])
    for n in range(600):
        rd=rng.randrange(26); a=rng.randrange(26); b=rng.randrange(26)
        if rng.randrange(3):
            f3=rng.randrange(8); f7=rng.choice([0,1,1])
            if f7==0 and f3 in [0,5] and rng.randrange(2): f7=32
            p.emit(r(rd,f3,a,b,f7)); val=arithmetic(f3,f7,regs[a],regs[b])
        else:
            imm=rng.randrange(-2048,2048); f3=rng.choice([0,2,3,4,6,7])
            p.emit(i(0x13,rd,f3,a,imm)); val=arithmetic(f3,0,regs[a],imm&MASK)
        if rd: regs[rd]=val
        if n%73==0:
            for reg in range(1,26): p.check(reg,regs[reg])
    for reg in range(26): p.check(reg,regs[reg])
    return p

def memory_program(seed):
    """Stress partial forwarding, dirty replacements and wrong-path stores."""
    rng = random.Random(500 + seed)
    p = Program()
    base = 0x780000
    state = {}
    # Eight regions share the same set indices in the four-way D-cache.
    for region in range(8):
        start = base + 4096 * region
        p.li(12 + region, start)
        words = [rng.getrandbits(32) for _ in range(12)]
        for index, word in enumerate(words):
            state[start + 4 * index] = word
        p.emit_data(start, *words)
    p.li(29, 47)

    def load(region, off, dst):
        p.emit(i(3, dst, 2, 12 + region, off))
        expected[dst] = state[base + 4096 * region + off]

    def store(region, off, value, width):
        addr = base + 4096 * region + off
        shift = rng.randrange(4 // width) * width
        mask = ((1 << (8 * width)) - 1) << (8 * shift)
        state[addr] = (state[addr] & ~mask) | ((value << (8 * shift)) & mask)
        p.emit(st({1: 0, 2: 1, 4: 2}[width], 12 + region, 5, off + shift))

    for _ in range(56):
        expected = {}
        region = rng.randrange(8)
        off = 4 * rng.randrange(8)
        value = rng.getrandbits(32)
        p.li(5, value)
        if rng.randrange(2):
            p.emit(r(21, 5, 5, 29, 1))
        load(region, off, 6)
        if rng.randrange(2):
            load(region, off + 8, 7)
        store(region, off + 8, value, rng.choice((1, 2, 4)))
        load(region, off + 8, 8)
        if rng.randrange(2):
            p.emit(branch(0, 29, 29, 8), st(2, 12 + region, 0, off + 8))
        for j in range(4):
            alias = (region + j + 1) % 8
            if rng.randrange(2):
                store(alias, off + 8, value, rng.choice((1, 2, 4)))
            else:
                load(alias, off + 8, 22 + j)
        load(region, off + 8, 9)
        store(region, off, value, 1)
        load(region, off, 10)
        for reg, want in expected.items():
            p.check(reg, want)
    return p

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--sim',type=Path,default=Path('build/sim'))
    ap.add_argument('--seeds',type=int,default=20)
    ap.add_argument('--stress',action='store_true',help='pass distinct AXI random seeds to the stress harness')
    ap.add_argument('--memory', action='store_true',
                    help='run only memory/branch cases, varying AXI depths and B delays with --stress')
    args=ap.parse_args()
    if args.memory:
        if args.seeds <= 0:
            ap.error('--memory requires a positive seed count')
        cases = [(f'memory-{seed}', memory_program(seed)) for seed in range(args.seeds)]
    else:
        cases=[('directed',directed())]+[(f'random-{seed}',random_program(seed)) for seed in range(args.seeds)]
    checks=0
    for bus_seed,(name,p) in enumerate(cases,1):
        image=p.finish()
        env = None
        if args.memory and args.stress:
            seed = bus_seed - 1
            bus_seed = 1000 + seed
            env = dict(os.environ, AXI_READ_DEPTH=str((1, 2, 4, 8)[seed % 4]),
                       AXI_WRITE_DEPTH='4', AXI_B_DELAY=str((1, 40, 1000)[seed % 3]),
                       AXI_WRITE_ON_B='1')
        command=[str(args.sim.resolve())] + ([str(bus_seed)] if args.stress else [])
        run=subprocess.run(command,input=image,text=True,capture_output=True,env=env)
        if run.returncode or run.stdout.strip()!=str(SUCCESS):
            out=Path('build/regression-failure'); out.mkdir(parents=True,exist_ok=True)
            (out/f'{name}.in').write_text(image)
            raise SystemExit(f'{name} FAILED: output={run.stdout!r}\n{run.stderr}\nReproducer: {out/name}.in')
        checks+=p.checks
        match=re.search(r'CPU2026 cycles=(\d+)',run.stderr)
        print(f'PASS {name}: {p.checks} checks, cycles={match.group(1) if match else "?"}',flush=True)
    print(f'{len(cases)} programs passed; {checks} register/memory checks')
if __name__=='__main__': main()
