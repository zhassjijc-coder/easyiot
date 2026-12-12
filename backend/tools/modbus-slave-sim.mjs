#!/usr/bin/env node
/**
 * Modbus TCP 从站模拟器(零依赖,Node 原生 net)
 *
 * 用法: node tools/modbus-slave-sim.mjs [port]
 * 主动连接平台: node tools/modbus-slave-sim.mjs --connect GW01 [host] [port]
 *   - 默认监听 15020,unitId = 1(可改 UNIT_ID 常量)
 *
 * 寄存器布局(与产品 MB-TEMP / 测试用例对应):
 *   - 地址 0-1 : FLOAT32 温度(随机游走 20~30,大端 ABCD 编码)
 *   - 地址 2   : UINT16 湿度 x10(即湿度 = 寄存器值 / 10)
 *   - 地址 4-5 : INT32  -15(0xFFFFFFF1,验证有符号解码)
 *   - 地址 6-7 : UINT32 4000000000(验证无符号 32 位解码)
 *
 * 支持功能码:
 *   FC01/02 读线圈/离散输入,FC03/04 读保持/输入寄存器(同一内存区)
 *   FC05 写单线圈,FC06 写单寄存器,FC16 写多寄存器 —— 写操作直接改内存并打印日志
 *
 * 处理:MBAP 事务 ID 回显、多报文粘包(按 MBAP 长度字段切帧)、异常功能码回 EXCEPTION(0x01 非法功能)。
 */

import net from 'node:net'

const reverse = process.argv[2] === '--connect'
const PORT = Number(reverse ? process.argv[5] || 15021 : process.argv[2] || 15020)
const HOST = reverse ? process.argv[4] || '127.0.0.1' : process.env.MODBUS_SIM_HOST || '0.0.0.0'
const UNIT_ID = 1
const REG_COUNT = 1024 // 16-bit 寄存器区
const COIL_COUNT = 1024

const registers = new Uint16Array(REG_COUNT)
const coils = new Uint8Array(COIL_COUNT)

// ---- 初始数据 ------------------------------------------------------------
// 地址 4-5: INT32 -15 (0xFFFF FFF1)
registers[4] = 0xffff
registers[5] = 0xfff1
// 地址 6-7: UINT32 4000000000 (0xEE6B 2800)
registers[6] = 0xee6b
registers[7] = 0x2800
// 地址 2: 湿度 x10
registers[2] = 555

// 温度随机游走: 20~30
let temperature = 25.0
function writeTemperature() {
  temperature = Math.min(30, Math.max(20, temperature + (Math.random() - 0.5) * 0.4))
  const buf = Buffer.alloc(4)
  buf.writeFloatBE(temperature, 0) // ABCD 大端
  registers[0] = buf.readUInt16BE(0)
  registers[1] = buf.readUInt16BE(2)
}
writeTemperature()
setInterval(writeTemperature, 1000).unref()

// ---- 辅助 ----------------------------------------------------------------
function now() {
  return new Date().toISOString().slice(11, 23)
}
function log(msg) {
  console.log(`[${now()}] ${msg}`)
}

// ---- PDU 处理 -------------------------------------------------------------
function handlePdu(pdu, unitId) {
  const fc = pdu[0]
  switch (fc) {
    case 1:
    case 2:
      return readBits(pdu)
    case 3:
    case 4:
      return readRegisters(pdu, fc)
    case 5:
      return writeSingleCoil(pdu)
    case 6:
      return writeSingleRegister(pdu)
    case 16:
      return writeMultipleRegisters(pdu)
    default:
      log(`  ! 不支持的功能码 FC${fc},回 EXCEPTION 0x01`)
      return Buffer.from([fc | 0x80, 0x01])
  }
}

function readBits(pdu) {
  const fc = pdu[0]
  const addr = pdu.readUInt16BE(1)
  const count = pdu.readUInt16BE(3)
  const byteCount = Math.ceil(count / 8)
  const data = Buffer.alloc(1 + byteCount)
  data[0] = byteCount
  for (let i = 0; i < count; i++) {
    const v = coils[(addr + i) % COIL_COUNT] ? 1 : 0
    if (v) data[1 + Math.floor(i / 8)] |= 1 << (i % 8)
  }
  log(`  <- FC${fc} 读${fc === 1 ? '线圈' : '离散输入'} addr=${addr} count=${count} -> ${Array.from(coils.slice(addr, addr + count)).join(',')}`)
  return Buffer.concat([pdu.subarray(0, 1), data])
}

function readRegisters(pdu, fc) {
  const addr = pdu.readUInt16BE(1)
  const count = pdu.readUInt16BE(3)
  const data = Buffer.alloc(1 + count * 2)
  data[0] = count * 2
  for (let i = 0; i < count; i++) {
    data.writeUInt16BE(registers[(addr + i) % REG_COUNT], 1 + i * 2)
  }
  const vals = Array.from(registers.slice(addr, addr + count))
  log(`  <- FC${fc} 读寄存器 addr=${addr} count=${count} -> [${vals.join(',')}]`)
  return Buffer.concat([pdu.subarray(0, 1), data])
}

function writeSingleCoil(pdu) {
  const addr = pdu.readUInt16BE(1)
  const value = pdu.readUInt16BE(3)
  const on = value === 0xff00
  coils[addr % COIL_COUNT] = on ? 1 : 0
  log(`  !! FC05 写单线圈 addr=${addr} value=0x${value.toString(16)} -> ${on ? 'ON' : 'OFF'} (已写入内存)`)
  return pdu.subarray(0, 5)
}

function writeSingleRegister(pdu) {
  const addr = pdu.readUInt16BE(1)
  const value = pdu.readUInt16BE(3)
  registers[addr % REG_COUNT] = value
  log(`  !! FC06 写单寄存器 addr=${addr} value=${value} (0x${value.toString(16)}) (已写入内存)`)
  return pdu.subarray(0, 5)
}

function writeMultipleRegisters(pdu) {
  const addr = pdu.readUInt16BE(1)
  const count = pdu.readUInt16BE(3)
  const byteCount = pdu[5]
  for (let i = 0; i < count; i++) {
    registers[(addr + i) % REG_COUNT] = pdu.readUInt16BE(7 + i * 2)
  }
  log(`  !! FC16 写多寄存器 addr=${addr} count=${count} byteCount=${byteCount} -> [${Array.from(registers.slice(addr, addr + count)).join(',')}] (已写入内存)`)
  return Buffer.from([pdu[0], addr >> 8, addr & 0xff, count >> 8, count & 0xff])
}

// ---- TCP 服务 -------------------------------------------------------------
function serve(socket) {
  log(`连接建立: ${socket.remoteAddress}:${socket.remotePort}`)
  let buffer = Buffer.alloc(0)

  socket.on('data', (chunk) => {
    buffer = Buffer.concat([buffer, chunk])
    // 按 MBAP 长度字段切帧,处理粘包
    while (buffer.length >= 7) {
      const length = buffer.readUInt16BE(4)
      if (length < 6 || length > 254 || buffer.readUInt16BE(2) !== 0) return socket.destroy()
      const frameLen = 6 + length // MBAP 前 6 字节 + length(含 unitId + PDU)
      if (buffer.length < frameLen) break
      const txId = buffer.readUInt16BE(0)
      const protoId = buffer.readUInt16BE(2)
      const unitId = buffer[6]
      const pdu = buffer.subarray(7, frameLen)

      if (pdu[0] === 16 && (pdu.length < 6 || pdu.length !== pdu[5] + 6 || pdu[5] !== pdu.readUInt16BE(3) * 2)) return socket.destroy()
      if (unitId !== UNIT_ID && unitId !== 0xff) {
        log(`  ! unitId=${unitId} 不匹配(期望 ${UNIT_ID}),忽略`)
      } else {
        const respPdu = handlePdu(pdu, unitId)
        const resp = Buffer.alloc(7 + respPdu.length)
        resp.writeUInt16BE(txId, 0) // 事务 ID 回显
        resp.writeUInt16BE(protoId, 2)
        resp.writeUInt16BE(1 + respPdu.length, 4)
        resp[6] = unitId
        respPdu.copy(resp, 7)
        socket.write(resp)
      }
      buffer = buffer.subarray(frameLen)
    }
  })

  socket.on('error', (err) => log(`连接错误: ${err.message}`))
  socket.on('close', () => log(`连接断开: ${socket.remoteAddress}:${socket.remotePort}`))
}

if (reverse) {
  const text = process.argv[3] ?? ''
  if (!text.trim() || Buffer.byteLength(text) < 2 || Buffer.byteLength(text) > 128) {
    throw new Error('请提供 2–128 字节文本心跳，例如 --connect GW01')
  }
  function connect() {
    const socket = net.createConnection(PORT, HOST)
    let timer
    socket.once('connect', () => {
      serve(socket)
      socket.write(text)
      timer = setInterval(() => socket.write(text), 3000)
    })
    socket.once('error', err => { if (!timer) log(err.message) })
    socket.once('close', () => {
      clearInterval(timer)
      log('3 秒后重连')
      setTimeout(connect, 3000)
    })
  }
  connect()
} else net.createServer(serve).listen(PORT, HOST, () => {
  log(`Modbus TCP 从站模拟器已启动: ${HOST}:${PORT} unitId=${UNIT_ID}`)
  log(`寄存器布局: [0-1]=FLOAT32温度(随机游走20~30) [2]=UINT16湿度x10 [4-5]=INT32(-15) [6-7]=UINT32(4000000000)`)
  log(`支持 FC01/02/03/04 读,FC05/06/16 写(写操作打印日志)`)
})
