// Per-account cloud sync and PC/device model relay for DOMINION.
//
// A desktop install keeps its model on the user's own machine and polls this
// Worker over an outbound HTTPS long-poll; the Worker never dials the PC and
// the old strata tunnel is not used. Every route is scoped to the bearer
// session's account id - no endpoint accepts a caller-supplied owner - and a
// relayed completion is billed to no free daily quota because it never reaches
// a hosted provider.
const PREFIX = 'device/';
const ONLINE_SECONDS = 90;          // a device that has not polled for this long is offline
const RELAY_WAIT_MS = 100000;       // a PC doing a cold model load may take this long to answer
const POLL_WAIT_MAX = 25;           // seconds a PC may hold GET /v1/devices/relay open
const SYNC_MAX = 1900000;           // one account snapshot, characters of JSON
const RELAY_BODY_MAX = 400000;
const RELAY_RESPONSE_MAX = 1500000;

const now = () => Math.floor(Date.now() / 1000);
const json = (data, status = 200) => new Response(JSON.stringify(data), {
  status, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' }
});
const err = (message, status = 400) => json({ error: message }, status);
const text = (value, max) => typeof value === 'string' ? value.slice(0, max) : '';
const deviceId = value => typeof value === 'string' && /^[A-Za-z0-9_-]{8,64}$/.test(value) ? value : null;
const readJson = async (request, limit) => {
  if (Number(request.headers.get('content-length') || 0) > limit) throw new Error('Request too large');
  const raw = await request.text();
  if (raw.length > limit) throw new Error('Request too large');
  return JSON.parse(raw);
};

function sharedModels(value) {
  if (!Array.isArray(value)) return [];
  const seen = new Set();
  const out = [];
  for (const item of value.slice(0, 64)) {
    if (!item) continue;
    const id = text(typeof item === 'string' ? item : item.id, 120).trim();
    if (!id || seen.has(id)) continue;
    seen.add(id);
    const entry = { id, name: text(typeof item === 'object' ? item.name : '', 120).trim() || id };
    const context = Number(typeof item === 'object' ? item.context : 0);
    if (Number.isFinite(context) && context > 0) entry.context = Math.min(Math.floor(context), 1e7);
    out.push(entry);
  }
  return out;
}

function parseModels(encoded) {
  try {
    const models = JSON.parse(encoded || '[]');
    return Array.isArray(models) ? models : [];
  } catch {
    return [];
  }
}

// "Slow PC · qwen4-35b" - the machine that holds the model is what the user
// picks, and a stored name must not repeat a retired "Strata" prefix.
function modelLabel(model, device) {
  const id = text(model && model.id, 120).trim();
  let label = text(model && model.name, 120).trim() || id;
  label = label.replace(/^Strata\s*[·:\-|]\s*/i, '').trim() || id;
  const machine = text(device && device.name, 80).trim() || text(device && device.platform, 40) || 'PC';
  if (!label || label === machine) return label || machine;
  return (machine + ' · ' + label).slice(0, 160);
}

export async function deviceModels(env, user) {
  const rows = await env.DB.prepare(
    "SELECT device_id,name,platform,models,last_seen,status FROM cloud_devices WHERE user_id=? AND status='online'"
  ).bind(user.id).all();
  const out = [];
  const fresh = now() - ONLINE_SECONDS;
  for (const device of rows.results || []) {
    if (Number(device.last_seen) < fresh) continue;
    for (const model of parseModels(device.models)) {
      if (!model || typeof model.id !== 'string') continue;
      out.push({
        id: PREFIX + device.device_id + '/' + model.id,
        name: modelLabel(model, device),
        object: 'model',
        free: true,
        provider: 'device',
        device_id: device.device_id,
        device_name: device.name || '',
        platform: device.platform || '',
        relay: true
      });
    }
  }
  return out;
}

export async function cleanupDevices(env) {
  await env.DB.prepare('DELETE FROM cloud_relay_requests WHERE created_at < ?').bind(now() - 86400).run();
  await env.DB.prepare("UPDATE cloud_devices SET status='offline' WHERE status='online' AND last_seen < ?")
    .bind(now() - 3600).run();
}

// Last-writer-wins is not allowed: every write names the version it was based
// on, so a second device cannot silently overwrite a snapshot it never read.
export async function deviceSyncRoute(request, env, user) {
  if (!user?.id) return err('Unauthorized', 401);
  if (user.scope === 'app') return err('Owner login required', 403);
  if (request.method === 'GET') {
    const row = await env.DB.prepare('SELECT version,payload,updated_at,device_id FROM cloud_user_state WHERE user_id=?').bind(user.id).first();
    if (!row) return json({ version: 0, payload: null, updated_at: null, device_id: null });
    const since = Number(new URL(request.url).searchParams.get('since') || -1);
    if (Number.isFinite(since) && since === Number(row.version)) {
      return json({ version: row.version, unchanged: true, updated_at: row.updated_at });
    }
    let payload = null;
    try { payload = JSON.parse(row.payload || 'null'); } catch { payload = null; }
    return json({ version: row.version, payload, updated_at: row.updated_at, device_id: row.device_id });
  }
  if (request.method !== 'PUT') return err('Method not allowed', 405);
  if (Number(request.headers.get('content-length') || 0) > SYNC_MAX + 20000) return err('Snapshot too large', 413);
  const body = await readJson(request, SYNC_MAX + 20000);
  const base = Number(body.base_version);
  if (!Number.isSafeInteger(base) || base < 0) return err('base_version required', 400);
  if (!body.payload || typeof body.payload !== 'object') return err('payload required', 400);
  const payload = JSON.stringify(body.payload);
  if (payload.length > SYNC_MAX) return err('Snapshot too large', 413);
  const source = deviceId(body.device_id) || '';
  const stamp = Math.floor(Date.now() / 1000);
  const existing = await env.DB.prepare('SELECT version FROM cloud_user_state WHERE user_id=?').bind(user.id).first();
  if (!existing) {
    if (base !== 0) return json({ error: 'sync_conflict', version: 0 }, 409);
    const inserted = await env.DB.prepare(
      'INSERT INTO cloud_user_state(user_id,version,payload,size,device_id,updated_at) VALUES(?,1,?,?,?,?) ON CONFLICT(user_id) DO NOTHING'
    ).bind(user.id, payload, payload.length, source, stamp).run();
    if (!inserted.meta || inserted.meta.changes !== 1) return json({ error: 'sync_conflict', version: 1 }, 409);
    return json({ version: 1, size: payload.length, updated_at: stamp });
  }
  if (Number(existing.version) !== base) return json({ error: 'sync_conflict', version: existing.version }, 409);
  const updated = await env.DB.prepare(
    'UPDATE cloud_user_state SET version=version+1, payload=?, size=?, device_id=?, updated_at=? WHERE user_id=? AND version=?'
  ).bind(payload, payload.length, source, stamp, user.id, base).run();
  if (!updated.meta || updated.meta.changes !== 1) {
    const current = await env.DB.prepare('SELECT version FROM cloud_user_state WHERE user_id=?').bind(user.id).first();
    return json({ error: 'sync_conflict', version: current ? current.version : base }, 409);
  }
  return json({ version: base + 1, size: payload.length, updated_at: stamp });
}

export async function deviceRoute(request, env, user, path, url) {
  if (!user?.id) return err('Unauthorized', 401);
  if (user.scope === 'app') return err('Owner login required', 403);
  const sub = path.slice('/v1/devices'.length) || '/';
  if (sub === '/register' && request.method === 'POST') {
    const body = await readJson(request, 250000);
    const id = deviceId(body.device_id);
    if (!id) return err('device_id required', 400);
    const name = text(body.name, 80).trim() || 'DOMINION';
    const platform = text(body.platform, 40).trim() || 'desktop';
    const models = sharedModels(body.models);
    const stamp = now();
    await env.DB.prepare(
      "INSERT INTO cloud_devices(user_id,device_id,name,platform,models,status,last_seen,created_at) VALUES(?,?,?,?,?,'online',?,?) " +
      "ON CONFLICT(user_id,device_id) DO UPDATE SET name=excluded.name, platform=excluded.platform, models=excluded.models, status='online', last_seen=excluded.last_seen"
    ).bind(user.id, id, name, platform, JSON.stringify(models), stamp, stamp).run();
    return json({ ok: true, device: { device_id: id, name, platform, models, online: true, last_seen: stamp },
      model_ids: models.map(model => PREFIX + id + '/' + model.id) });
  }
  if (sub === '/' && request.method === 'GET') {
    const rows = await env.DB.prepare(
      'SELECT device_id,name,platform,models,status,last_seen,created_at FROM cloud_devices WHERE user_id=? ORDER BY last_seen DESC LIMIT 50'
    ).bind(user.id).all();
    const fresh = now() - ONLINE_SECONDS;
    const devices = (rows.results || []).map(device => ({
      device_id: device.device_id,
      name: device.name,
      platform: device.platform,
      models: parseModels(device.models),
      online: device.status === 'online' && Number(device.last_seen) >= fresh,
      last_seen: device.last_seen,
      created_at: device.created_at
    }));
    const sync = await env.DB.prepare('SELECT version,updated_at FROM cloud_user_state WHERE user_id=?').bind(user.id).first();
    return json({ devices, sync: sync ? { version: sync.version, updated_at: sync.updated_at } : { version: 0, updated_at: null } });
  }
  // The PC's own long-poll: one request is handed out at a time, and claiming
  // it is a conditional update so two PC processes cannot both run it.
  if (sub === '/relay' && request.method === 'GET') {
    const id = deviceId(url.searchParams.get('device_id'));
    if (!id) return err('device_id required', 400);
    const owned = await env.DB.prepare('SELECT device_id FROM cloud_devices WHERE user_id=? AND device_id=?').bind(user.id, id).first();
    if (!owned) return err('Unknown device', 404);
    const wait = Math.min(Math.max(Number(url.searchParams.get('wait') || 0), 0), POLL_WAIT_MAX);
    const deadline = Date.now() + wait * 1000;
    let first = true;
    while (true) {
      await env.DB.prepare("UPDATE cloud_devices SET status='online', last_seen=? WHERE user_id=? AND device_id=?")
        .bind(now(), user.id, id).run();
      const row = await env.DB.prepare(
        "SELECT id,model,body,created_at FROM cloud_relay_requests WHERE user_id=? AND device_id=? AND status='pending' ORDER BY created_at LIMIT 1"
      ).bind(user.id, id).first();
      if (row) {
        const claimed = await env.DB.prepare(
          "UPDATE cloud_relay_requests SET status='running', claimed_at=? WHERE id=? AND status='pending'"
        ).bind(now(), row.id).run();
        if (claimed.meta && claimed.meta.changes === 1) {
          let body = null;
          try { body = JSON.parse(row.body); } catch { body = null; }
          return json({ request: { id: row.id, model: row.model, body, created_at: row.created_at } });
        }
      }
      if (Date.now() >= deadline) return json({ request: null });
      await new Promise(resolve => setTimeout(resolve, first ? 400 : 900));
      first = false;
    }
  }
  const relayResult = /^\/relay\/(rl_[A-Za-z0-9]{8,64})$/.exec(sub);
  if (relayResult && request.method === 'POST') {
    const body = await readJson(request, RELAY_RESPONSE_MAX + 40000);
    const id = relayResult[1];
    const row = await env.DB.prepare('SELECT id,device_id,status FROM cloud_relay_requests WHERE id=? AND user_id=?').bind(id, user.id).first();
    if (!row) return err('Unknown relay request', 404);
    if (row.device_id !== deviceId(body.device_id)) return err('Device mismatch', 403);
    const stamp = now();
    if (body.ok === false) {
      await env.DB.prepare(
        "UPDATE cloud_relay_requests SET status='error', error=?, finished_at=? WHERE id=? AND status IN ('pending','running')"
      ).bind(text(body.error, 500) || 'inference failed', stamp, id).run();
      return json({ ok: true });
    }
    if (!body.response || typeof body.response !== 'object') return err('response required', 400);
    const encoded = JSON.stringify(body.response);
    if (encoded.length > RELAY_RESPONSE_MAX) {
      await env.DB.prepare(
        "UPDATE cloud_relay_requests SET status='error', error='response too large', finished_at=? WHERE id=? AND status IN ('pending','running')"
      ).bind(stamp, id).run();
      return err('Response too large', 413);
    }
    const saved = await env.DB.prepare(
      "UPDATE cloud_relay_requests SET status='done', response=?, finished_at=? WHERE id=? AND status IN ('pending','running')"
    ).bind(encoded, stamp, id).run();
    if (!saved.meta || saved.meta.changes !== 1) return json({ ok: false, status: row.status }, 409);
    return json({ ok: true });
  }
  if (relayResult && request.method === 'GET') {
    const row = await env.DB.prepare(
      'SELECT id,status,response,error,model,created_at,finished_at FROM cloud_relay_requests WHERE id=? AND user_id=?'
    ).bind(relayResult[1], user.id).first();
    if (!row) return err('Unknown relay request', 404);
    let response = null;
    try { response = row.response ? JSON.parse(row.response) : null; } catch { response = null; }
    return json({ id: row.id, status: row.status, model: row.model, response, error: row.error || null,
      created_at: row.created_at, finished_at: row.finished_at });
  }
  const one = /^\/([A-Za-z0-9_-]{8,64})$/.exec(sub);
  if (one && request.method === 'DELETE') {
    await env.DB.prepare("UPDATE cloud_devices SET status='removed', models='[]' WHERE user_id=? AND device_id=?")
      .bind(user.id, one[1]).run();
    await env.DB.prepare("DELETE FROM cloud_relay_requests WHERE user_id=? AND device_id=? AND status='pending'")
      .bind(user.id, one[1]).run();
    return json({ ok: true });
  }
  return err('Not found', 404);
}

function sseContent(message) {
  const content = message && message.content;
  if (typeof content === 'string') return content;
  if (Array.isArray(content)) return content.map(part => typeof part === 'string' ? part : text(part && part.text, 1e6)).join('');
  return '';
}

// The PC answers one complete JSON completion; a streaming caller still gets a
// real text/event-stream, built from that answer, so the OpenAI clients do not
// have to know the relay is not a hosted stream.
export function deviceSseFromCompletion(data, id, localModel) {
  const choice = data && Array.isArray(data.choices) && data.choices.length ? data.choices[0] || {} : {};
  const message = choice.message && typeof choice.message === 'object' ? choice.message : {};
  const completionId = typeof data.id === 'string' && data.id ? data.id : 'chatcmpl-' + crypto.randomUUID().replace(/-/g, '');
  const created = Number.isFinite(data.created) ? data.created : Math.floor(Date.now() / 1000);
  const model = typeof data.model === 'string' && data.model ? data.model : localModel;
  const head = { id: completionId, object: 'chat.completion.chunk', created, model };
  const chunk = (delta, finishReason) => 'data: ' + JSON.stringify(Object.assign({}, head,
    { choices: [{ index: 0, delta, finish_reason: finishReason || null }] })) + '\n\n';
  let out = chunk({ role: 'assistant' }, null);
  const reasoning = text(message.reasoning_content, 1e6) || text(message.reasoning, 1e6);
  if (reasoning) out += chunk({ reasoning_content: reasoning }, null);
  const content = sseContent(message);
  if (content) out += chunk({ content }, null);
  const calls = Array.isArray(message.tool_calls) ? message.tool_calls : [];
  calls.forEach((call, index) => {
    const fn = call && call.function && typeof call.function === 'object' ? call.function : {};
    const args = typeof fn.arguments === 'string' ? fn.arguments : JSON.stringify(fn.arguments == null ? {} : fn.arguments);
    out += chunk({ tool_calls: [{ index, id: text(call && call.id, 120) || 'call_' + index, type: 'function',
      function: { name: text(fn.name, 200), arguments: args } }] }, null);
  });
  const finishReason = text(choice.finish_reason, 40) || (calls.length ? 'tool_calls' : 'stop');
  const finalChunk = Object.assign({}, head, { choices: [{ index: 0, delta: {}, finish_reason: finishReason }] });
  if (data.usage && typeof data.usage === 'object') finalChunk.usage = data.usage;
  out += 'data: ' + JSON.stringify(finalChunk) + '\n\n';
  out += 'data: [DONE]\n\n';
  return new Response(out, {
    status: 200,
    headers: {
      'content-type': 'text/event-stream; charset=utf-8',
      'cache-control': 'no-store',
      'x-dominion-relay': 'device',
      'x-dominion-device': id,
      'x-dominion-model': localModel,
      'x-dominion-relay-stream': 'sse'
    }
  });
}

export async function deviceRelayCompletion(request, env, user, parsed) {
  if (!user?.id) return err('Unauthorized', 401);
  const wantsStream = parsed.stream === true;
  const model = typeof parsed.model === 'string' ? parsed.model : '';
  const rest = model.slice(PREFIX.length);
  const cut = rest.indexOf('/');
  if (cut < 8) return err('Invalid device model', 400);
  const id = rest.slice(0, cut);
  const localModel = rest.slice(cut + 1);
  if (!deviceId(id) || !localModel || localModel.length > 200) return err('Invalid device model', 400);
  const device = await env.DB.prepare('SELECT device_id,name,models,last_seen,status FROM cloud_devices WHERE user_id=? AND device_id=?')
    .bind(user.id, id).first();
  if (!device || device.status === 'removed') return err('This PC is not registered', 404);
  if (device.status !== 'online' || Number(device.last_seen) < now() - ONLINE_SECONDS) return err('This PC is offline', 503);
  if (!parseModels(device.models).some(entry => entry.id === localModel)) return err('Model is not shared by this PC', 404);
  // The PC runs one blocking completion; a stream is re-framed here.
  const forward = Object.assign({}, parsed, { model: localModel, stream: false });
  delete forward.user;
  const payload = JSON.stringify(forward);
  if (payload.length > RELAY_BODY_MAX) return err('Request too large for PC relay', 413);
  const requestId = 'rl_' + crypto.randomUUID().replace(/-/g, '');
  await env.DB.prepare(
    "INSERT INTO cloud_relay_requests(id,user_id,device_id,model,body,status,created_at) VALUES(?,?,?,?,?,'pending',?)"
  ).bind(requestId, user.id, id, localModel, payload, now()).run();
  const deadline = Date.now() + RELAY_WAIT_MS;
  while (true) {
    const row = await env.DB.prepare('SELECT status,response,error FROM cloud_relay_requests WHERE id=? AND user_id=?')
      .bind(requestId, user.id).first();
    if (row && row.status === 'done') {
      let data = null;
      try { data = JSON.parse(row.response); } catch { data = null; }
      if (!data) return err('PC returned an unreadable response', 502);
      if (data.error && !data.choices) {
        return json({ error: typeof data.error === 'string' ? data.error : 'PC inference failed', request_id: requestId }, 502);
      }
      if (wantsStream) return deviceSseFromCompletion(data, id, localModel);
      return new Response(JSON.stringify(data), {
        status: 200,
        headers: {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store',
          'x-dominion-relay': 'device',
          'x-dominion-device': id,
          'x-dominion-model': localModel
        }
      });
    }
    if (row && row.status === 'error') return json({ error: text(row.error, 300) || 'PC inference failed', request_id: requestId }, 502);
    if (row && (row.status === 'expired' || row.status === 'failed')) return json({ error: 'PC relay expired', request_id: requestId }, 504);
    if (Date.now() >= deadline) break;
    await new Promise(resolve => setTimeout(resolve, 1500));
  }
  await env.DB.prepare("UPDATE cloud_relay_requests SET status='expired', finished_at=? WHERE id=? AND status IN ('pending','running')")
    .bind(now(), requestId).run();
  return json({ error: 'This PC did not answer in time', request_id: requestId, retryable: true }, 504);
}
