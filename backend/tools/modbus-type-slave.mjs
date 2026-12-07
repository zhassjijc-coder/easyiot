#!/usr/bin/env node
/**
 * Modbus TCP 全数据类型/字节序 测试从站(零依赖)
 * 用法: node tools/modbus-type-slave.mjs [port]  默认 15021,unitId=1
 *
 * 固定寄存器表(供平台解码一致性断言):
 *  保持寄存器(FC03):
 *   0        0x0019           INT16  = 25
 *   1        0xFFF1           INT16  = -15
 *   2        0xFFDC           UINT16 = 65500
 *   3        0x0001           BOOL   = true(寄存器非0)
 *   4        0x0000           BOOL   = false
 *   5        0x000A           BIT 源(bit1=1, bit3=1, bit0=0)
 *   6-7      'OK-1'           STRING
 *   8        555              UINT16 ×scale0.1 = 55.5
 *   10-11    075B CD15        INT32 ABCD   = 123456789
 *   12-13    CD15 075B        INT32 CDAB   = 123456789
 *   14-15    5B07 15CD        INT32 BADC   = 123456789
 *   16-17    15CD 5B07        INT32 DCBA   = 123456789
 *   18-19    4049 0FDB        FLOAT32 ABCD = 3.1415927
 *   20-21    0FDB 4049        FLOAT32 CDAB = 3.1415927
 *   22-23    4940 DB0F        FLOAT32 BADC = 3.1415927
 *   24-25    DB0F 4940        FLOAT32 DCBA = 3.1415927
 *   26-29    0000 011F 71FB 04CB  INT64  ABCD = 1234567890123
 *   30-33    011F 0000 04CB 71FB  INT64  CDAB = 1234567890123
 *   34-37    0000 0002 540B E400  UINT64 ABCD = 10000000000
 *   38-41    0002 0000 E400 540B  UINT64 CDAB = 10000000000
 *  输入寄存器(FC04): 0 = 777
 *  线圈(FC01):        0=ON, 1=OFF, 2=ON
 *  离散输入(FC02):    0=OFF, 1=ON
 */
import net from 'net';

const port = Number(process.argv[2] || 15021);
const UNIT_ID = 1;

const hr = new Uint16Array(64);
const ir = new Uint16Array(16);
const coils = [1, 0, 1];
const discrete = [0, 1];
// 初始化保持寄存器
const set = (a, ...w) => w.forEach((v, i) => hr[a + i] = v);
set(0, 0x0019);
set(1, 0xFFF1);
set(2, 0xFFDC);
set(3, 0x0001);
set(4, 0x0000);
set(5, 0x000A);
set(6, 0x4F4B, 0x2D31);
set(8, 555);
set(10, 0x075B, 0xCD15);
set(12, 0xCD15, 0x075B);
set(14, 0x5B07, 0x15CD);
set(16, 0x15CD, 0x5B07);
set(18, 0x4049, 0x0FDB);
set(20, 0x0FDB, 0x4049);
set(22, 0x4940, 0xDB0F);
set(24, 0xDB0F, 0x4940);
set(26, 0x0000, 0x011F, 0x71FB, 0x04CB);
set(30, 0x011F, 0x0000, 0x04CB, 0x71FB);
set(34, 0x0000, 0x0002, 0x540B, 0xE400);
set(38, 0x0002, 0x0000, 0xE400, 0x540B);
ir[0] = 777;

function handlePdu(pdu) {
  const fc = pdu[0];
  const start = (pdu[1] & 0xFF) << 8 | (pdu[2] & 0xFF);
  const qty = (pdu[3] & 0xFF) << 8 | (pdu[4] & 0xFF);
  if (fc === 1 || fc === 2) {
    const bits = fc === 1 ? coils : discrete;
    if (start + qty > bits.length) return exception(fc, 2);
    const byteCount = Math.ceil(qty / 8);
    const out = Buffer.alloc(byteCount);
    for (let i = 0; i < qty; i++) {
      if (bits[start + i]) out[Math.floor(i / 8)] |= (1 << (i % 8));
    }
    return Buffer.concat([Buffer.from([fc, byteCount]), out]);
  }
  if (fc === 3 || fc === 4) {
    const regs = fc === 3 ? hr : ir;
    if (start + qty > regs.length) return exception(fc, 2);
    const out = Buffer.alloc(qty * 2);
    for (let i = 0; i < qty; i++) out.writeUInt16BE(regs[start + i], i * 2);
    return Buffer.concat([Buffer.from([fc, qty * 2]), out]);
  }
  if (fc === 6) {
    const value = (pdu[3] & 0xFF) << 8 | (pdu[4] & 0xFF);
    if (start < hr.length) {
      console.log(`[write] FC06 addr=${start} value=${value}`);
      hr[start] = value;
    }
    return Buffer.from(pdu); // 原样回显
  }
  if (fc === 5) { // 写单线圈
    const value = (pdu[3] & 0xFF) << 8 | (pdu[4] & 0xFF);
    const on = value === 0xFF00;
    if (start < coils.length) {
      console.log(`[write] FC05 coil=${start} on=${on}`);
      coils[start] = on ? 1 : 0;
    }
    return Buffer.from(pdu);
  }
  if (fc === 16) { // 写多寄存器
    const qty = (pdu[3] & 0xFF) << 8 | (pdu[4] & 0xFF);
    const byteCount = pdu[5] & 0xFF;
    for (let i = 0; i < qty && start + i < hr.length; i++) {
      hr[start + i] = pdu.readUInt16BE(6 + i * 2);
    }
    console.log(`[write] FC16 addr=${start} qty=${qty} byteCount=${byteCount} words=${hr.slice(start, start + qty).map(w => '0x' + w.toString(16).padStart(4, '0')).join(' ')}`);
    return Buffer.from([fc, start >> 8, start & 0xFF, qty >> 8, qty & 0xFF]);
  }
  return exception(fc, 1);
}
const exception = (fc, code) => Buffer.from([fc | 0x80, code]);

const server = net.createServer((socket) => {
  let buf = Buffer.alloc(0);
  socket.on('data', (chunk) => {
    buf = Buffer.concat([buf, chunk]);
    while (buf.length >= 7) {
      const len = buf.readUInt16BE(4);
      if (buf.length < 6 + len) break;
      const txId = buf.readUInt16BE(0);
      const unitId = buf.readUInt8(6);
      const pdu = buf.subarray(7, 6 + len);
      const resp = unitId === UNIT_ID ? handlePdu(pdu) : exception(pdu[0], 10);
      const head = Buffer.alloc(7);
      head.writeUInt16BE(txId, 0);
      head.writeUInt16BE(0, 2);
      head.writeUInt16BE(1 + resp.length, 4);
      head.writeUInt8(UNIT_ID, 6);
      socket.write(Buffer.concat([head, resp]));
      buf = buf.subarray(6 + len);
    }
  });
  socket.on('error', () => {});
});
server.listen(port, () => console.log(`modbus type-test slave listening on ${port} (unitId=${UNIT_ID})`));
