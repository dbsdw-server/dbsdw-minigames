// Test bot for DbsdwWatch: one player that moves too fast in short bursts, so Vulcan flags it (Speed and
// friends) and DbsdwWatch sends checkpoints to the decider. Test servers only, and only for a minute or two.
// Vulcan's own punishment (a tempban by name) can still hit the bot: unban it afterwards.
//
//   node cheatbot.js --host dbsdw-bot-viaproxy --port 25565 --name WatchTest1 --password pw
//                    [--bursts 4] [--burst-ticks 40] [--speed 0.9]
//
// Join and AuthMe handling as in swarm.js. After joining it waits 15 s, then per burst moves --speed blocks per
// tick along +x while claiming to be on the ground, pauses 8 s, and quits 30 s after the last burst.
'use strict';

const mc = require('minecraft-protocol');
const nbt = require('prismarine-nbt');

const VERSION = process.env.MCV || '26.1';
const PACK = { SUCCESSFULLY_LOADED: 0, ACCEPTED: 3, DOWNLOADED: 4 };
const opts = { bursts: 4, burstTicks: 40, speed: 0.9 };
for (let i = 2; i < process.argv.length; i++) {
  const a = process.argv[i];
  const v = process.argv[++i];
  if (a === '--host') opts.host = v;
  else if (a === '--port') opts.port = Number(v);
  else if (a === '--name') opts.name = v;
  else if (a === '--password') opts.password = v;
  else if (a === '--bursts') opts.bursts = Number(v);
  else if (a === '--burst-ticks') opts.burstTicks = Number(v);
  else if (a === '--speed') opts.speed = Number(v);
  else throw new Error(`unknown argument ${a}`);
}
if (!opts.host || !opts.port || !opts.name || !opts.password) throw new Error('--host, --port, --name and --password are required');

const emit = (event, data = {}) => console.log(JSON.stringify({ t: new Date().toISOString().slice(11, 23), event, ...data }));
const varint = (n) => { const o = []; do { let b = n & 0x7f; n >>>= 7; if (n) b |= 0x80; o.push(b); } while (n); return Buffer.from(o); };

let clickPid;
function sendCustomClick(client, id, values) {
  const value = Object.fromEntries(Object.entries(values).map(([k, v]) => [k, { type: 'string', value: v }]));
  const tag = nbt.protos.big.createPacketBuffer('anonymousNbt', { type: 'compound', name: '', value });
  if (clickPid === undefined) {
    const map = require('minecraft-data')(VERSION).protocol[client.state].toServer.types.packet[1][0].type[1].mappings;
    clickPid = parseInt(Object.keys(map).find((k) => map[k] === 'custom_click_action'), 16);
  }
  const idb = Buffer.from(id, 'utf8');
  client.writeRaw(Buffer.concat([varint(clickPid), varint(idb.length), idb, varint(tag.length), tag]));
}

const client = mc.createClient({ host: opts.host, port: opts.port, username: opts.name, version: VERSION, auth: 'offline', hideErrors: true });
let pos = null;
let joined = false;
let setbacks = 0;
let moves = 0;

client.on('cookie_request', (p) => client.write('cookie_response', { key: p.cookie, value: undefined }));
client.on('add_resource_pack', (p) => {
  for (const result of [PACK.ACCEPTED, PACK.DOWNLOADED, PACK.SUCCESSFULLY_LOADED]) client.write('resource_pack_receive', { uuid: p.uuid, result });
});
client.on('show_dialog', (p) => {
  let text;
  try { text = JSON.stringify(nbt.simplify(p.dialog && p.dialog.data !== undefined && p.dialog.type !== 'compound' ? p.dialog.data : p.dialog)); } catch { text = JSON.stringify(p); }
  if (/prejoin-register/.test(text)) sendCustomClick(client, 'authme:prejoin-register/submit', { password: opts.password, confirm: opts.password });
  else if (/prejoin-login/.test(text)) sendCustomClick(client, 'authme:prejoin-login/submit', { password: opts.password });
});
client.on('position', (p) => {
  client.write('teleport_confirm', { teleportId: p.teleportId });
  pos = { x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch };
  client.write('position_look', { ...pos, flags: { onGround: true } });
  if (!joined) {
    joined = true;
    client.write('player_loaded', {});
    emit('joined', { x: Math.round(p.x), y: Math.round(p.y), z: Math.round(p.z) });
    setTimeout(run, 15000);
  } else {
    setbacks++;
  }
});
// Vulcan's transaction check: a real client answers every play ping with a pong.
client.on('ping', (p) => client.write('pong', { id: p.id }));
client.on('update_health', (p) => { if (p.health <= 0) client.write('client_command', { actionId: 'perform_respawn' }); });
client.on('chunk_batch_finished', () => client.write('chunk_batch_received', { chunksPerTick: 20 }));
client.on('kick_disconnect', (p) => { emit('kicked', { reason: JSON.stringify(p.reason).slice(0, 200) }); process.exit(0); });
client.on('disconnect', (p) => { emit('kicked', { reason: JSON.stringify(p.reason).slice(0, 200) }); process.exit(0); });
client.on('error', (e) => emit('error', { message: String(e.message || e).slice(0, 200) }));
client.on('end', () => { emit('ended', { moves, setbacks }); process.exit(0); });

setInterval(() => { if (joined) client.write('tick_end', {}); }, 50);

async function run() {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  for (let b = 0; b < opts.bursts; b++) {
    emit('burst', { n: b + 1, setbacks });
    for (let t = 0; t < opts.burstTicks; t++) {
      pos.x += opts.speed;
      client.write('position', { x: pos.x, y: pos.y, z: pos.z, flags: { onGround: true } });
      moves++;
      await sleep(50);
    }
    await sleep(8000);
  }
  emit('done', { moves, setbacks });
  await sleep(30000);
  client.end('done');
}
