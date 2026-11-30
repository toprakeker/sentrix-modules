// Boot test for the Grim bridge: joins offline bots and makes GrimAC flag them with raw position packets.
// Needs mineflayer (npm i mineflayer) and a test server with GrimAC + Sentrix + the grim module.
// Usage: HOST=127.0.0.1 PORT=26870 RCON=26871 RCON_PASS=grimtest node flag-bots.js
const mineflayer = require('mineflayer')
const net = require('net')
const sleep = ms => new Promise(r => setTimeout(r, ms))
const HOST = process.env.HOST || '127.0.0.1', PORT = +(process.env.PORT || 26870), RPORT = +(process.env.RCON || 26871)
const PASS = process.env.RCON_PASS || 'grimtest'

function rcon(cmd) {
  return new Promise((resolve, reject) => {
    const s = net.connect(RPORT, HOST)
    let buf = Buffer.alloc(0), stage = 0
    const pkt = (id, type, body) => { const b = Buffer.from(body); const d = Buffer.alloc(14 + b.length); d.writeInt32LE(10 + b.length, 0); d.writeInt32LE(id, 4); d.writeInt32LE(type, 8); b.copy(d, 12); return d }
    s.on('connect', () => s.write(pkt(1, 3, PASS)))
    s.on('data', d => {
      buf = Buffer.concat([buf, d])
      while (buf.length >= 4 && buf.length >= 4 + buf.readInt32LE(0)) {
        const n = buf.readInt32LE(0); const body = buf.slice(12, 4 + n - 2).toString(); buf = buf.slice(4 + n)
        if (stage === 0) { stage = 1; s.write(pkt(2, 2, cmd)) } else { s.end(); resolve(body) }
      }
    })
    s.on('error', reject)
    setTimeout(() => reject(new Error('rcon timeout')), 20000)
  })
}

async function join(name) {
  const bot = mineflayer.createBot({ host: HOST, port: PORT, username: name, version: '1.21.11', auth: 'offline' })
  bot.log = []
  bot.on('messagestr', m => bot.log.push(m))
  bot.on('error', e => console.log('bot error', name, e.message))
  bot.on('kicked', r => console.log('kicked', name, JSON.stringify(r)))
  await new Promise((res, rej) => { bot.once('spawn', res); setTimeout(() => rej(new Error('spawn timeout ' + name)), 40000) })
  await sleep(3000)
  return bot
}

// Fly/speed hack imitation: the bot stops its own physics and reports positions far beyond walking speed.
async function speedHack(bot, seconds, stepPerTick) {
  bot.physicsEnabled = false
  const p = bot.entity.position
  let x = p.x, y = p.y, z = p.z
  const end = Date.now() + seconds * 1000
  while (Date.now() < end) {
    x += stepPerTick
    y += 0.4 // climbs through the air without jumping
    bot._client.write('position', { x, y, z, flags: { onGround: false, hasHorizontalCollision: false } })
    await sleep(50)
  }
  bot.physicsEnabled = true
}

;(async () => {
  const name = process.argv[2] || 'Cheater1'
  const bot = await join(name)
  console.log('joined', name)
  await rcon('tp ' + name + ' 0 -60 0')
  await sleep(2000)
  console.log('speed/fly hack for 12 s ...')
  await speedHack(bot, 12, 1.2)
  await sleep(2000)
  console.log('done; flying check log lines are in the server console')
  bot.end()
  process.exit(0)
})().catch(e => { console.log('FAILED', e.message); process.exit(1) })
