// Opening-event swarm: up to 40 headless players in ONE node process that go through the paintball
// opening event like real clients. Test servers only; never point it at the live servers.
//
//   node event-swarm.js --host viaproxy --port 25565 --count 30 --prefix Evt --password pw
//        --map play.dbsdw.com:25566=viaproxy-minigames:25565 [--map ...]
//        [--join] [--leave-after 3 --leave-delay 20] [--fight]
//        [--after-opening survival --to-survival 5] [--stagger 0.5] [--start 1] [--for 600]
//
// Connect to the survival entry, register or log in through AuthMe's pre-join dialog, accept the
// resource pack, confirm teleports, acknowledge chunk batches, end every tick with tick_end, answer
// pings. A `transfer` packet is followed like a vanilla client does: cookies kept per bot
// (store_cookie / cookie_request), reconnect at once with the transfer intent. The packet names a
// public host:port; --map publichost:port=viahost:port (repeatable; a bare publichost=viahost:port also
// works) says where to connect instead, because the bots speak 26.1 and need a ViaProxy per server.
//
//   --host/--port      survival entry (via a ViaProxy)      --count N  bots (max 40)   --start 1  first number
//   --prefix Evt       names Evt01, Evt02, ...               --password  AuthMe password (register or login)
//   --stagger 0.5      seconds between two connects. All bots share ONE source IP, which is the point of the
//                      test: the servers' connection-throttle (4 s per IP) and our transfer line meet it.
//                      Spreading the bots over several IPs is not possible from one process on one host.
//   --map p:port=v:port transfer target rewrite             --minigames host:port  the minigames public address
//                      (else every transfer toggles survival <-> minigames)
//   --join             click "Join the queue" / "Doe mee" on the event dialog
//   --leave-after N    the first N bots leave the queue --leave-delay seconds (default 20) after they joined it:
//                      send /event, then click "Leave queue" / "Wachtrij verlaten" on the dialog that opens
//   --fight            a bot that is in a match (a gun in hotbar slot 0 and no item in slot 8) looks around at
//                      random and right-clicks the held gun every 300 ms; no walking
//   --after-opening survival --to-survival N   when a chat line or title says survival is open, the first N
//                      bots that stand on minigames run /survival (spread over --survival-spread s, default 3)
//   --reconnect S      a kicked or dropped bot logs in at the entry again after S seconds (default: no, so
//                      throttle kicks stay visible)         --max-transfers 12  stop following after that many
//   --for S            run S seconds, then print the summary and exit (SIGINT does the same)
//
// One JSON line per event (t, event, bot, ...): connected, login, dialog (title, buttons), clicked,
// transferred (from, to), kicked (reason), chat lines with paintball/survival/queue/wachtrij/throttled
// (200 chars, at most 5 per bot per second), queue_place, bossbar, title/subtitle, match_start/match_end,
// survival_open, every 15 s a status line, and a summary line at the end.
'use strict';

const mc = require('minecraft-protocol');
const nbt = require('prismarine-nbt');

const VERSION = process.env.MCV || '26.1';
const PACK = { SUCCESSFULLY_LOADED: 0, ACCEPTED: 3, DOWNLOADED: 4 };

const opts = { start: 1, stagger: 0.5, prefix: 'Evt', leaveDelay: 20, survivalSpread: 3, reconnect: 0, maxTransfers: 12, map: new Map() };
const splitHostPort = (s) => { const i = s.lastIndexOf(':'); return { host: s.slice(0, i), port: Number(s.slice(i + 1)) }; };
for (let i = 2; i < process.argv.length; i++) {
  const a = process.argv[i];
  if (a === '--join') { opts.join = true; continue; }
  if (a === '--command') { opts.command = process.argv[++i]; continue; }
  if (a === '--fight') { opts.fight = true; continue; }
  const v = process.argv[++i];
  if (a === '--host') opts.host = v;
  else if (a === '--port') opts.port = Number(v);
  else if (a === '--count') opts.count = Number(v);
  else if (a === '--start') opts.start = Number(v);
  else if (a === '--prefix') opts.prefix = v;
  else if (a === '--password') opts.password = v;
  else if (a === '--stagger') opts.stagger = Number(v);
  else if (a === '--map') { const [from, to] = v.split('='); opts.map.set(from, splitHostPort(to)); }
  else if (a === '--minigames') opts.minigames = v;
  else if (a === '--leave-after') opts.leaveAfter = Number(v);
  else if (a === '--leave-delay') opts.leaveDelay = Number(v);
  else if (a === '--after-opening') opts.afterOpening = v;
  else if (a === '--to-survival') opts.toSurvival = Number(v);
  else if (a === '--survival-spread') opts.survivalSpread = Number(v);
  else if (a === '--reconnect') opts.reconnect = Number(v);
  else if (a === '--max-transfers') opts.maxTransfers = Number(v);
  else if (a === '--for') opts.for = Number(v);
  else if (a === '--spread-ips') { if (v !== 'no') throw new Error('--spread-ips: only "no" is possible, all bots share this host\'s IP'); }
  else throw new Error(`unknown argument ${a}`);
}
if (!opts.host || !opts.port || !opts.count || !opts.password) throw new Error('--host, --port, --count and --password are required');
if (opts.count < 1 || opts.count > 40) throw new Error('--count must be 1 to 40');
if (opts.afterOpening && opts.afterOpening !== 'survival') throw new Error('--after-opening only knows "survival"');
if (opts.afterOpening && opts.toSurvival === undefined) opts.toSurvival = opts.count;

const emit = (event, data = {}) => console.log(JSON.stringify({ t: new Date().toISOString().slice(11, 23), event, ...data }));
const varint = (n) => { const o = []; do { let b = n & 0x7f; n >>>= 7; if (n) b |= 0x80; o.push(b); } while (n); return Buffer.from(o); };
const safeJson = (s) => { try { return JSON.parse(s); } catch { return s; } };
const trim = (s, n = 200) => String(s).replace(/\s+/g, ' ').trim().slice(0, n);

// Text of a chat component, whichever shape it arrives in (same helper as hop.js).
const plain = (x) => {
  if (x == null) return '';
  if (typeof x !== 'object') return String(x);
  if (x.type && x.value !== undefined) { try { return plain(nbt.simplify(x)); } catch { /* fall through */ } }
  if (Array.isArray(x)) return x.map(plain).join('');
  let o = (x.text ?? x[''] ?? '') + '';
  if (x.translate) o += x.translate;
  if (x.extra) o += plain(x.extra);
  return o;
};

// minecraft-data's model of custom_click_action is wrong: vanilla sends id + varint-length-prefixed NBT.
// `tag` is a typed NBT node ({type, value}) or undefined for "no payload" (GUESS: sent as a lone TAG_END).
const clickPids = {};
function sendClick(client, id, tag) {
  if (clickPids[client.state] === undefined) {
    const map = require('minecraft-data')(VERSION).protocol[client.state].toServer.types.packet[1][0].type[1].mappings;
    clickPids[client.state] = parseInt(Object.keys(map).find((k) => map[k] === 'custom_click_action'), 16);
  }
  const body = tag ? nbt.protos.big.createPacketBuffer('anonymousNbt', { type: tag.type, name: '', value: tag.value }) : Buffer.from([0]);
  const idb = Buffer.from(id, 'utf8');
  client.writeRaw(Buffer.concat([varint(clickPids[client.state]), varint(idb.length), idb, varint(body.length), body]));
}
const strings = (values) => ({ type: 'compound', name: '', value: Object.fromEntries(Object.entries(values).map(([k, v]) => [k, { type: 'string', value: v }])) });

// ---- dialog NBT (GUESS: the typed shape of show_dialog, and Paper's button layout) ----------------
// A dialog is {title, body, actions: [{label, tooltip, width, action: {type: custom, id, payload?}}]}.
// Paper's ClickCallback button should be a "custom" action with Paper's own id and a payload naming the
// callback, but we do not assume either: we walk the whole tree for compounds that have a `label` and an
// `action` with an `id`, and send back exactly that id and payload.
const TAG_TYPES = new Set(['byte', 'short', 'int', 'long', 'float', 'double', 'string', 'byteArray', 'list', 'compound', 'intArray', 'longArray']);
const isTag = (x) => x && typeof x === 'object' && TAG_TYPES.has(x.type) && 'value' in x;
function rawTag(dialog) {
  if (isTag(dialog)) return dialog;
  if (dialog && isTag(dialog.data)) return dialog.data;
  return null;
}
function kids(node) {
  if (node.type === 'compound' && node.value && typeof node.value === 'object') return Object.values(node.value).filter(isTag);
  if (node.type === 'list' && node.value && Array.isArray(node.value.value)) return node.value.value.map((v) => ({ type: node.value.type, value: v }));
  return [];
}
const field = (node, k) => (node && node.type === 'compound' && node.value ? node.value[k] : undefined);
function walk(node, fn, depth = 0) {
  if (depth > 12) return;
  fn(node);
  for (const c of kids(node)) walk(c, fn, depth + 1);
}
const textOf = (node) => { if (!node) return ''; try { return plain(nbt.simplify(node)); } catch { return ''; } };
function dialogInfo(root) {
  const buttons = [];
  const all = [];
  walk(root, (n) => {
    if (n.type === 'string') all.push(n.value);
    const label = field(n, 'label'); const action = field(n, 'action');
    if (label && action && action.type === 'compound') {
      const id = field(action, 'id');
      buttons.push({ label: textOf(label), id: id && id.type === 'string' ? id.value : undefined, payload: field(action, 'payload') || field(action, 'additions'), kind: textOf(field(action, 'type')) });
    }
  });
  return { title: textOf(field(root, 'title')), text: all.join(' '), buttons };
}

const RE = {
  event: /PAINTBALL[- ]OPENING|IN THE QUEUE|IN DE WACHTRIJ/i,
  join: /join the queue|doe mee/i,
  leave: /leave queue|wachtrij verlaten/i,
  keywords: /paintball|survival|queue|wachtrij|throttled/i,
  place: /(?:place|plaats|number|nummer|position|positie)\D{0,6}(\d+)/i,
  open: /survival is (?:now )?open|survival is geopend|survival staat open/i,
  throttle: /throttl/i,
};

// ---- state -----------------------------------------------------------------------------------------
const bots = [];
const stats = { joinClicks: 0, queued: 0, leaves: 0, kicks: 0, throttled: 0, transfers: 0, errors: 0 };
const transfersBy = {};
const kicksBy = {};
let survivalOpen = false;
let sequence = 0;

const rate = (b, now = Date.now()) => { // at most 5 chat-like lines per bot per second
  const sec = Math.floor(now / 1000);
  if (b.rateSec !== sec) { b.rateSec = sec; b.rateN = 0; }
  return ++b.rateN <= 5;
};

function classify(b, host, port) {
  if (opts.minigames) return `${host}:${port}` === opts.minigames || host === opts.minigames ? 'minigames' : 'survival';
  return b.server === 'survival' ? 'minigames' : 'survival';
}

function startBot(b, host, port, transferIntent) {
  const client = mc.createClient({ host, port, username: b.name, version: VERSION, auth: 'offline', hideErrors: true });
  const conn = { client, loaded: false, ended: false, transferring: false, kicked: false };
  b.conn = conn;
  // minecraft-protocol always sends handshake intent 2 (login); a transferred client sends 3.
  const write = client.write.bind(client);
  client.write = (name, params) => write(name, name === 'set_protocol' && transferIntent ? { ...params, nextState: 3 } : params);
  const live = () => !conn.ended && client.state === 'play';
  conn.live = live;
  const say = (event, data = {}) => emit(event, { bot: b.name, ...data });
  const seen = (text, kind) => { // chat, titles and boss bars: keyword lines, queue places, "survival is open"
    if (RE.open.test(text)) onOpen(b, text);
    const m = RE.place.exec(text);
    if (m && RE.keywords.test(text) && Number(m[1]) !== b.place) { b.place = Number(m[1]); if (b.place && !b.queuedSeen) { b.queuedSeen = true; stats.queued++; } say('queue_place', { place: b.place, server: b.server, via: kind }); }
    return RE.keywords.test(text);
  };

  client.on('connect', () => say('connected', { host, port, server: b.server, transferIntent: Boolean(transferIntent) }));
  client.on('store_cookie', (p) => b.cookies.set(p.key, Buffer.from(p.value)));
  client.on('cookie_request', (p) => {
    const value = b.cookies.get(p.cookie);
    client.write('cookie_response', { key: p.cookie, value: value && value.length ? value : undefined });
  });
  client.on('add_resource_pack', (p) => {
    for (const result of [PACK.ACCEPTED, PACK.DOWNLOADED, PACK.SUCCESSFULLY_LOADED]) client.write('resource_pack_receive', { uuid: p.uuid, result });
  });
  // Confirm each server teleport (26.x takes the position from the next move packet) and report the world loaded once.
  client.on('position', (p) => {
    client.write('teleport_confirm', { teleportId: p.teleportId });
    Object.assign(b.pos, { x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch });
    client.write('position_look', { x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch, flags: { onGround: true } });
    if (!conn.loaded) { conn.loaded = true; client.write('player_loaded', {}); }
  });
  client.on('update_health', (p) => { if (p.health <= 0) client.write('client_command', { actionId: 'perform_respawn' }); });
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', { chunksPerTick: 20 }));
  // A real client answers every play-state ping with a pong; anti-cheats kick clients that do not.
  client.on('ping', (p) => client.write('pong', { id: p.id }));
  client.on('login', () => {
    b.slots.clear(); b.inMatch = false; say('login', { server: b.server });
    // --command "/minigames": sent once on survival, for an event without the survival gate.
    if (opts.command && b.server === 'survival' && !b.commandSent) {
      b.commandSent = true;
      setTimeout(() => { if (b.conn && b.conn.live()) { b.conn.client.write('chat_command', { command: opts.command.replace(/^\//, '') }); emit('command_sent', { bot: b.name, command: opts.command }); } }, 8000);
    }
  });

  // Inventory, only to tell a lobby from a match (hop.js: slot 0 and 8 filled = lobby, slot 0 only = match).
  const held = (slot, item) => b.slots.set(slot, Boolean(item && item.itemCount));
  client.on('window_items', (p) => { if (p.windowId === 0) p.items.forEach((item, slot) => held(slot, item)); });
  client.on('set_slot', (p) => { if (p.windowId === 0) held(p.slot, p.item); });
  client.on('set_player_inventory', (p) => { if (p.slotId >= 0 && p.slotId < 9) held(36 + p.slotId, p.contents); });

  client.on('system_chat', (p) => {
    const text = plain(p.content);
    if (seen(text, 'chat') && rate(b)) say('chat', { text: trim(text) });
  });
  const title = (event) => (p) => {
    const text = plain(p.text);
    seen(text, 'title');
    if (text && rate(b)) say(event, { text: trim(text) });
  };
  client.on('set_title_text', title('title'));
  client.on('set_title_subtitle', title('subtitle'));
  // GUESS: boss_bar packets carry the queue position on survival ("You are number N"); `title` on add and
  // on title updates. At most one line per bot per 10 s, because a countdown bar changes every second.
  client.on('boss_bar', (p) => {
    if (p.title === undefined) return;
    const text = plain(p.title);
    if (seen(text, 'bossbar') && text !== b.lastBar && Date.now() - b.barAt > 10000) { b.lastBar = text; b.barAt = Date.now(); say('bossbar', { text: trim(text) }); }
  });

  client.on('show_dialog', (p) => onDialog(b, conn, p));

  client.on('transfer', (p) => {
    conn.transferring = true;
    const from = b.server;
    const to = classify(b, p.host, p.port);
    const via = opts.map.get(`${p.host}:${p.port}`) || opts.map.get(p.host) || { host: p.host, port: p.port };
    const key = `${from}->${to}`;
    transfersBy[key] = (transfersBy[key] || 0) + 1;
    stats.transfers++;
    b.transfers++;
    say('transferred', { from, to, target: `${p.host}:${p.port}`, via: `${via.host}:${via.port}`, mapped: Boolean(opts.map.get(`${p.host}:${p.port}`) || opts.map.get(p.host)) });
    client.end('transfer');
    conn.ended = true;
    b.server = to;
    if (b.transfers > opts.maxTransfers) { say('loop_guard', { transfers: b.transfers }); b.conn = null; return; }
    setTimeout(() => startBot(b, via.host, via.port, true), 300);
  });

  const kicked = (p) => {
    if (conn.kicked) return;
    conn.kicked = true;
    const reason = trim(plain(typeof p.reason === 'string' ? safeJson(p.reason) : p.reason));
    const key = reason.replace(/\d+/g, 'N').slice(0, 100) || '(empty)';
    stats.kicks++;
    kicksBy[key] = (kicksBy[key] || 0) + 1;
    if (RE.throttle.test(reason)) stats.throttled++;
    say('kicked', { reason, server: b.server });
  };
  client.on('kick_disconnect', kicked);
  client.on('disconnect', kicked);
  const finish = (reason) => {
    if (conn.transferring || conn.dropped) return;
    conn.dropped = true;
    conn.ended = true;
    if (b.conn === conn) b.conn = null;
    if (!conn.kicked) say('ended', { reason: trim(reason || ''), server: b.server });
    if (opts.reconnect > 0 && !stopping) setTimeout(() => { b.server = 'survival'; startBot(b, opts.host, opts.port, false); }, opts.reconnect * 1000);
  };
  client.on('error', (e) => {
    stats.errors++;
    say('error', { message: trim(e.message || e) });
    if (/ECONNREFUSED|ECONNRESET|ETIMEDOUT|EPIPE|EHOSTUNREACH/.test(e.message || '')) finish(e.message); // 'end' may never come
  });
  client.on('end', (reason) => finish(reason));
}

function onDialog(b, conn, p) {
  const client = conn.client;
  const say = (event, data = {}) => emit(event, { bot: b.name, ...data });
  const root = rawTag(p.dialog);
  const info = root ? dialogInfo(root) : { title: '', text: JSON.stringify(p), buttons: [] };
  // AuthMe's pre-join dialog: submit the password (same ids as hop.js and swarm.js).
  const json = root ? JSON.stringify(nbt.simplify(root)) : info.text;
  if (/prejoin-register/.test(json)) {
    say('dialog', { kind: 'register', server: b.server });
    sendClick(client, 'authme:prejoin-register/submit', strings({ password: opts.password, confirm: opts.password }));
    say('clicked', { kind: 'register' });
    return;
  }
  if (/prejoin-login/.test(json)) {
    say('dialog', { kind: 'login', server: b.server });
    sendClick(client, 'authme:prejoin-login/submit', strings({ password: opts.password }));
    say('clicked', { kind: 'login' });
    return;
  }
  const isEvent = RE.event.test(`${info.title} ${info.text}`);
  say('dialog', { kind: isEvent ? 'event' : 'other', server: b.server, title: trim(info.title, 80), buttons: info.buttons.map((x) => x.label), ...(root ? {} : { unparsed: true }) });
  if (!isEvent) return;
  const click = (btn, why) => {
    if (!btn.id) { say('click_failed', { label: btn.label, reason: 'button has no custom click id', kind: btn.kind }); return; }
    sendClick(client, btn.id, btn.payload);
    let payload; try { payload = btn.payload ? JSON.stringify(nbt.simplify(btn.payload)) : undefined; } catch { payload = '?'; }
    say('clicked', { label: btn.label, why, id: btn.id, payload: payload && trim(payload, 120) });
  };
  const leave = info.buttons.find((x) => RE.leave.test(x.label));
  const join = info.buttons.find((x) => RE.join.test(x.label));
  if (leave && b.wantLeave) {
    b.wantLeave = false; b.left = true; stats.leaves++;
    click(leave, 'leave');
  } else if (join && opts.join && !b.left && Date.now() - b.joinAt > 10000) {
    b.joinAt = Date.now(); stats.joinClicks++;
    click(join, 'join');
    scheduleLeave(b);
  } else if (leave) {
    scheduleLeave(b); // queued already (a saved place): the leave timer starts now
  }
}

// --leave-after: /event opens the queue dialog, whose "Leave queue" button onDialog clicks.
function scheduleLeave(b) {
  if (b.leaveTimer || b.idx >= (opts.leaveAfter || 0)) return;
  b.leaveTimer = setTimeout(() => {
    b.wantLeave = true;
    let tries = 0;
    const ask = () => {
      if (!b.wantLeave || !b.conn || tries++ >= 3) return;
      if (b.conn.live()) { b.conn.client.write('chat_command', { command: 'event' }); emit('command_sent', { bot: b.name, command: '/event' }); }
      setTimeout(ask, 5000);
    };
    ask();
  }, opts.leaveDelay * 1000);
}

function onOpen(b, text) {
  if (!survivalOpen) { survivalOpen = true; emit('survival_open', { bot: b.name, text: trim(text) }); }
  if (opts.afterOpening !== 'survival' || b.idx >= opts.toSurvival || b.sentSurvival || b.server !== 'minigames') return;
  b.sentSurvival = true;
  setTimeout(() => {
    if (b.conn && b.conn.live()) { b.conn.client.write('chat_command', { command: 'survival' }); emit('command_sent', { bot: b.name, command: '/survival' }); }
  }, Math.random() * opts.survivalSpread * 1000);
}

// ---- shared timers: one tick for every bot, fighting, match detection, status ------------------------
const online = () => bots.filter((b) => b.conn && b.conn.loaded && b.conn.live());
setInterval(() => { for (const b of online()) b.conn.client.write('tick_end', {}); }, 50);
setInterval(() => { // lobby (slot 0 and 8 filled) or match (slot 0 filled, 8 empty), on minigames only
  for (const b of bots) {
    const now = Boolean(b.conn && b.server === 'minigames' && b.slots.get(36) && !b.slots.get(44));
    if (now !== b.inMatch) { b.inMatch = now; emit(now ? 'match_start' : 'match_end', { bot: b.name }); }
  }
}, 1000);
if (opts.fight) {
  setInterval(() => {
    for (const b of online()) {
      if (!b.inMatch) continue;
      b.pos.yaw = Math.random() * 360 - 180;
      b.pos.pitch = Math.random() * 20 - 10;
      b.conn.client.write('look', { yaw: b.pos.yaw, pitch: b.pos.pitch, flags: { onGround: true } });
      b.conn.client.write('use_item', { hand: 0, sequence: ++sequence, rotation: { x: b.pos.yaw, y: b.pos.pitch } });
    }
  }, 300);
}
setInterval(() => {
  const on = online();
  emit('status', {
    online: on.length,
    survival: on.filter((b) => b.server === 'survival').length,
    minigames: on.filter((b) => b.server === 'minigames').length,
    inMatch: bots.filter((b) => b.inMatch).length,
    kicks: stats.kicks, throttled: stats.throttled, transfers: stats.transfers,
    rssMB: Math.round(process.memoryUsage().rss / 1048576),
  });
}, 15000);

let stopping = false;
function summary() {
  if (stopping) return;
  stopping = true;
  const on = online();
  emit('summary', {
    joins: stats.joinClicks, queuedConfirmed: stats.queued, leaves: stats.leaves,
    transfers: { total: stats.transfers, ...transfersBy },
    kicks: { total: stats.kicks, throttle: stats.throttled, byReason: kicksBy },
    errors: stats.errors,
    bots: { survival: on.filter((b) => b.server === 'survival').length, minigames: on.filter((b) => b.server === 'minigames').length, offline: bots.length - on.length },
  });
  setTimeout(() => process.exit(0), 300); // let the last lines flush
}
process.on('SIGINT', summary);
process.on('SIGTERM', summary);
if (opts.for) setTimeout(summary, opts.for * 1000);

// ---- go ----------------------------------------------------------------------------------------------
for (let i = 0; i < opts.count; i++) {
  const b = { idx: i, name: `${opts.prefix}${String(opts.start + i).padStart(2, '0')}`, cookies: new Map(), server: 'survival', conn: null,
    pos: { x: 0, y: 0, z: 0, yaw: 0, pitch: 0 }, slots: new Map(), inMatch: false, transfers: 0, joinAt: 0, barAt: 0, rateSec: 0, rateN: 0 };
  bots.push(b);
  setTimeout(() => startBot(b, opts.host, opts.port, false), i * opts.stagger * 1000);
}
