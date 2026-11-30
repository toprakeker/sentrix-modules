// End-to-end test of the grim module with the embedded GrimAC (or, BRIDGE=1, with the GrimAC plugin installed).
// Needs mineflayer and a throwaway Paper 1.21.11 server: Sentrix core in plugins/, the grim module jar in
// plugins/Sentrix/modules/, LuckPerms in plugins/ (for the grim.exempt check), module config with
// suspicion.cooldown-seconds: 2 and default-weight: 2.5 so the threshold (10) is reached quickly, and
// allow-flight=true (else vanilla kicks the exempt bot for flying, which Grim no longer stops).
// Usage: HOST=127.0.0.1 PORT=26960 RCON=26961 RCON_PASS=e2e node embedded-e2e.js
const mineflayer = require('mineflayer')
const net = require('net')
const sleep = ms => new Promise(r => setTimeout(r, ms))
const HOST = process.env.HOST || '127.0.0.1', PORT = +(process.env.PORT || 26960), RPORT = +(process.env.RCON || 26961)
const PASS = process.env.RCON_PASS || 'e2e', BRIDGE = process.env.BRIDGE === '1'
const strip = s => s.replace(/§./g, '')
// fresh names per run: suspicion scores and cases of earlier runs stay on the server
const RUN = String(Date.now() % 100000)
const CHEATER = 'Cheat' + RUN, EXEMPT = 'Exempt' + RUN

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
        if (stage === 0) { stage = 1; s.write(pkt(2, 2, cmd)) } else { s.end(); resolve(strip(body)) }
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
    y += 0.4
    bot._client.write('position', { x, y, z, flags: { onGround: false, hasHorizontalCollision: false } })
    await sleep(50)
  }
  bot.physicsEnabled = true
}

const results = []
const check = (name, ok, detail) => { results.push([name, ok]); console.log((ok ? 'PASS ' : 'FAIL ') + name + (detail ? '  (' + detail + ')' : '')) }

async function toggle(bot, cmd, wantWord) {
  // /grim alerts and /grim verbose are toggles; ops get alerts on join already
  for (let i = 0; i < 2; i++) {
    const before = bot.log.length
    bot.chat(cmd)
    await sleep(1500)
    const reply = bot.log.slice(before).join(' | ')
    if (new RegExp(wantWord, 'i').test(reply) && !/disabled|devre/i.test(reply)) return reply
  }
  return bot.log.slice(-2).join(' | ')
}

;(async () => {
  const plugins = await rcon('plugins')
  console.log('/plugins:', plugins.replace(/\n/g, ' '))
  if (BRIDGE) check('/plugins lists GrimAC (bridge mode)', /GrimAC/.test(plugins))
  else check('/plugins does not list GrimAC', !/GrimAC/i.test(plugins) && /Sentrix/.test(plugins))

  await rcon('op Staff1')
  const staff = await join('Staff1')
  await rcon('op Staff1')
  await sleep(1000)
  const a = await toggle(staff, '/grim alerts', 'enabled')
  check('/grim alerts enables alerts for staff', /enabled/i.test(a), a.slice(0, 120))
  const v = await toggle(staff, '/grim verbose', 'enabled')
  check('/grim verbose enables verbose', /enabled/i.test(v), v.slice(0, 120))
  const help = await rcon('grim help')
  check('/grim help from console', /\/grim alerts/.test(help), help.split('\n')[1])

  const casesBefore = await rcon('sentrix cases ' + CHEATER)
  const cheater = await join(CHEATER)
  await rcon('tp ' + CHEATER + ' 0 -60 0'); await rcon('tp Staff1 5 -60 5')
  await sleep(2000)
  let mark = staff.log.length
  console.log(CHEATER + ': speed/fly hack 12 s')
  await speedHack(cheater, 12, 1.2)
  await sleep(3000)
  const seen = staff.log.slice(mark).filter(l => new RegExp(CHEATER).test(l))
  console.log('staff saw', seen.length, 'lines about', CHEATER, 'e.g.:', seen.slice(0, 3))
  check('Grim alerts about the cheater reached staff', seen.some(l => /fail|flag/i.test(l)))
  check('verbose lines about the cheater reached staff', seen.length >= 3)
  const sentrixAlert = staff.log.slice(mark).filter(l => /keeps flagging GrimAC|suspicion threshold/i.test(l) && new RegExp(CHEATER).test(l))
  check('Sentrix threshold alert (grim) reached staff', sentrixAlert.length > 0, sentrixAlert[0])
  const cases = await rcon('sentrix cases ' + CHEATER)
  console.log('cases:', cases.replace(/\n/g, ' | ').slice(0, 300))
  check('Sentrix grim case exists for the cheater', /\[grim\]/.test(cases) && cases !== casesBefore)
  cheater.end()

  const exempt = await join(EXEMPT)
  // set while online: LuckPerms resolves the name, Grim's LuckPerms hook refreshes the exemption
  await rcon('lp user ' + EXEMPT + ' permission set grim.exempt true')
  await sleep(2000)
  const lpCheck = await rcon('lp user ' + EXEMPT + ' permission check grim.exempt')
  console.log('lp check:', lpCheck.replace(/\n/g, ' ').slice(0, 160))
  await rcon('tp ' + EXEMPT + ' 40 -60 40')
  await sleep(2000)
  mark = staff.log.length
  console.log(EXEMPT + ' (grim.exempt): speed/fly hack 12 s')
  await speedHack(exempt, 12, 1.2)
  await sleep(3000)
  const ex = staff.log.slice(mark).filter(l => new RegExp(EXEMPT + '.*(fail|flag)', 'i').test(l))
  check('no Grim alert for a grim.exempt player', ex.length === 0, ex.slice(0, 2).join(' | '))
  const exCases = await rcon('sentrix cases ' + EXEMPT)
  check('no Sentrix case for the exempt player', !new RegExp(EXEMPT + '.*(grim|suspicion)', 'i').test(exCases), exCases.slice(0, 120))
  exempt.end(); staff.end()
  await sleep(1000)
  const failed = results.filter(r => !r[1]).length
  console.log(failed ? 'E2E FAIL (' + failed + ' of ' + results.length + ')' : 'E2E PASS (' + results.length + ' checks)')
  process.exit(failed ? 1 : 0)
})().catch(e => { console.log('E2E ERROR', e.message); process.exit(2) })
