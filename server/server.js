'use strict';
/**
 * 自动记账服务器：排行榜 / AI 点评 / 识别规则下发。
 * 零依赖，Node 18+。数据存在一个 JSON 文件里，适合几百人以内的小规模使用。
 * 隐私：不收账单明细，只收昵称、邀请码、汇总金额；令牌只存哈希。
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const https = require('https');

const PORT = Number(process.env.PORT) || 8787;
const HOST = process.env.HOST || '0.0.0.0';
const TRUST_PROXY = process.env.TRUST_PROXY === '1';
const DATA_FILE = process.env.DATA_FILE || path.join(__dirname, 'data', 'db.json');
const AI_BASE = (process.env.AI_BASE_URL || '').replace(/\/+$/, '');
const AI_KEY = process.env.AI_API_KEY || '';
const AI_MODEL = process.env.AI_MODEL || '';
const AI_DAILY = Number(process.env.AI_DAILY_LIMIT) || 20;
const MAX_BODY = 8 * 1024;
const MAX_MEMBERS = 50;
const HTTPS_KEY = process.env.HTTPS_KEY || '';
const HTTPS_CERT = process.env.HTTPS_CERT || '';
const PARSER_FILE = path.join(__dirname, 'config', 'parser.json');

/* ---------- 存储 ---------- */
let db = { boards: {}, ai: {} };
try { db = Object.assign(db, JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'))); } catch (_) { /* 首次启动 */ }
fs.mkdirSync(path.dirname(DATA_FILE), { recursive: true });
let timer = null;
function flush() {
  clearTimeout(timer); timer = null;
  const tmp = DATA_FILE + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(db));
  fs.renameSync(tmp, DATA_FILE);
}
function save() { if (!timer) timer = setTimeout(flush, 300); }
process.on('SIGTERM', () => { flush(); process.exit(0); });
process.on('SIGINT', () => { flush(); process.exit(0); });

/* ---------- 工具 ---------- */
const sha = (s) => crypto.createHash('sha256').update(s).digest('hex');
const today = () => new Date(Date.now() + 8 * 3600e3).toISOString().slice(0, 10); // 北京时间
const buckets = new Map();
function limited(key, max, windowMs) {
  const now = Date.now();
  let b = buckets.get(key);
  if (!b || now > b.reset) { b = { n: 0, reset: now + windowMs }; buckets.set(key, b); }
  return ++b.n > max;
}
setInterval(() => { const now = Date.now(); for (const [k, b] of buckets) if (now > b.reset) buckets.delete(k); }, 60e3).unref();

function clientIp(req) {
  if (TRUST_PROXY) {
    const xf = req.headers['x-forwarded-for'];
    if (xf) return String(xf).split(',')[0].trim();
  }
  return req.socket.remoteAddress || 'unknown';
}
function send(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' });
  res.end(body);
}
class HttpError extends Error { constructor(code, msg) { super(msg); this.code = code; } }
function readJson(req) {
  return new Promise((resolve, reject) => {
    let size = 0; const chunks = [];
    req.on('data', (c) => {
      size += c.length;
      if (size > MAX_BODY) {
        if (chunks.length || size - c.length <= MAX_BODY) { chunks.length = 0; reject(new HttpError(413, '请求过大')); }
        return; // 超限后丢弃剩余数据，响应发出后再断开连接
      }
      chunks.push(c);
    });
    req.on('end', () => {
      try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}')); }
      catch (_) { reject(new HttpError(400, '请求格式错误')); }
    });
    req.on('error', reject);
  });
}
function tokenOf(req) {
  const t = String(req.headers['x-token'] || '');
  if (!/^[a-f0-9]{32,64}$/.test(t)) throw new HttpError(401, '缺少有效令牌');
  return sha(t);
}
function num(v, name) {
  const n = Number(v);
  if (!Number.isFinite(n) || n < 0 || n > 1e8) throw new HttpError(400, name + ' 不合法');
  return Math.round(n * 100) / 100;
}
function cleanNick(v) {
  const s = String(v == null ? '' : v).replace(/[\u0000-\u001f\u007f<>]/g, '').trim().slice(0, 12);
  if (!s) throw new HttpError(400, '昵称不能为空');
  return s;
}
const CODE_RE = /^[a-z0-9]{4,12}$/;

/* ---------- 路由 ---------- */
async function rankJoin(req) {
  const hash = tokenOf(req);
  const b = await readJson(req);
  const code = String(b.code || '').toLowerCase();
  if (!CODE_RE.test(code)) throw new HttpError(400, '邀请码不合法');
  const board = db.boards[code] || (db.boards[code] = { members: {}, created: Date.now() });
  if (!board.members[hash] && Object.keys(board.members).length >= MAX_MEMBERS) throw new HttpError(409, '这个榜单已满员');
  board.members[hash] = {
    nick: cleanNick(b.nick),
    monthTotal: num(b.monthTotal, '本月总金额'),
    weekSpend: num(b.weekSpend, '本周消费额'),
    hide: !!b.hide,
    updated: Date.now()
  };
  save();
  return { ok: true, members: Object.keys(board.members).length };
}

async function rankGet(req, code, query) {
  const hash = tokenOf(req);
  code = String(code || '').toLowerCase();
  if (!CODE_RE.test(code)) throw new HttpError(400, '邀请码不合法');
  const board = db.boards[code];
  if (!board) throw new HttpError(404, '榜单不存在，请检查邀请码');
  if (!board.members[hash]) throw new HttpError(403, '你还没有加入这个榜单');
  const key = query.get('by') === 'spend' ? 'weekSpend' : 'monthTotal';
  const asc = query.get('order') === 'asc';
  const rows = Object.entries(board.members)
    .map(([h, m]) => ({ me: h === hash, nick: m.nick, v: m[key], hide: m.hide }))
    .sort((a, b) => (asc ? a.v - b.v : b.v - a.v))
    .map((r, i) => ({ rank: i + 1, nick: r.nick, me: r.me, value: r.hide && !r.me ? null : r.v, hidden: r.hide }));
  return { code, by: key === 'weekSpend' ? 'spend' : 'total', rows };
}

function aiConfigured() { return !!(AI_BASE && AI_KEY && AI_MODEL); }

async function aiAnalyze(req) {
  const hash = tokenOf(req);
  if (!aiConfigured()) throw new HttpError(503, '服务器未配置 AI');
  const b = await readJson(req);
  // 只接收数字字段，提示词由服务器自己拼，避免客户端注入内容
  const s = b.summary || {};
  const d = {
    food: num(s.FOOD || 0, 'food'), fun: num(s.FUN || 0, 'fun'), misc: num(s.MISC || 0, 'misc'), other: num(s.OTHER || 0, 'other'),
    last7: num(b.last7 || 0, 'last7'), prev7: num(b.prev7 || 0, 'prev7'),
    budget: num(b.budget || 0, 'budget'), spent: num(b.spent || 0, 'spent'), monthTotal: num(b.monthTotal || 0, 'monthTotal')
  };
  const period = b.mode === 'month' ? '本月' : '本周';

  const u = db.ai[hash] || (db.ai[hash] = { day: today(), count: 0 });
  if (u.day !== today()) { u.day = today(); u.count = 0; }
  if (u.count >= AI_DAILY) throw new HttpError(429, '今天的 AI 点评次数用完了，明天再来');
  u.count++; save();

  const prompt =
    `近14天消费（元）：吃饭${d.food}，娱乐${d.fun}，杂物${d.misc}，其他${d.other}。\n` +
    `近7天共${d.last7}，前7天共${d.prev7}。${period}预算${d.budget}，已花${d.spent}。本月总金额${d.monthTotal}。\n` +
    `请用中文给出：1) 两句话的消费点评；2) 三条具体可执行的省钱建议，每条注明大概每月能省多少元。总共不超过220字，不要寒暄。`;

  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), 25000);
  try {
    const r = await fetch(AI_BASE + '/chat/completions', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + AI_KEY },
      body: JSON.stringify({
        model: AI_MODEL, temperature: 0.4, max_tokens: 500,
        messages: [
          { role: 'system', content: '你是个人记账 App 里的理财小助手，说话直接、务实，只基于给定数字分析。' },
          { role: 'user', content: prompt }
        ]
      }),
      signal: ctl.signal
    });
    if (!r.ok) throw new Error('upstream ' + r.status);
    const j = await r.json();
    const text = j && j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content;
    if (!text) throw new Error('empty');
    return { text: String(text).trim().slice(0, 1200) };
  } catch (e) {
    u.count = Math.max(0, u.count - 1); save(); // 失败不扣次数
    throw new HttpError(502, 'AI 服务暂时不可用');
  } finally { clearTimeout(t); }
}

function parserConfig() {
  const j = JSON.parse(fs.readFileSync(PARSER_FILE, 'utf8'));
  const list = (a) => (Array.isArray(a) ? a : []).filter((x) => typeof x === 'string' && x.length > 0 && x.length <= 12).slice(0, 50);
  return { version: Number(j.version) || 1, paid: list(j.paid), skip: list(j.skip) };
}

const handler = async (req, res) => {
  try {
    const ip = clientIp(req);
    if (limited('g:' + ip, 120, 60e3)) throw new HttpError(429, '请求太频繁，请稍后再试');
    const url = new URL(req.url, 'http://x');
    const p = url.pathname;
    if (req.method === 'GET' && p === '/health') return send(res, 200, { ok: true, ai: aiConfigured() });
    if (req.method === 'GET' && p === '/config/parser') return send(res, 200, parserConfig());
    if (req.method === 'POST' && p === '/rank/join') return send(res, 200, await rankJoin(req));
    const m = p.match(/^\/rank\/([A-Za-z0-9]+)$/);
    if (req.method === 'GET' && m) return send(res, 200, await rankGet(req, m[1], url.searchParams));
    if (req.method === 'POST' && p === '/ai/analyze') {
      if (limited('ai:' + ip, 10, 60e3)) throw new HttpError(429, '请求太频繁，请稍后再试');
      return send(res, 200, await aiAnalyze(req));
    }
    throw new HttpError(404, '接口不存在');
  } catch (e) {
    if (e instanceof HttpError) {
      if (e.code === 413) { res.setHeader('Connection', 'close'); res.on('finish', () => req.socket.destroy()); }
      return send(res, e.code, { error: e.message });
    }
    console.error(e);
    send(res, 500, { error: '服务器内部错误' });
  }
};
// 配了证书就直接提供 HTTPS（无域名时用自签名证书，App 端按指纹校验）
const useTls = !!(HTTPS_KEY && HTTPS_CERT);
const server = useTls
  ? https.createServer({ key: fs.readFileSync(HTTPS_KEY), cert: fs.readFileSync(HTTPS_CERT) }, handler)
  : http.createServer(handler);
server.requestTimeout = 30000;
server.listen(PORT, HOST, () => console.log(`autoledger-server listening on ${HOST}:${PORT}, tls=${useTls}, ai=${aiConfigured()}`));
