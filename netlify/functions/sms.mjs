import { randomUUID, timingSafeEqual } from 'node:crypto';
import { getStore } from '@netlify/blobs';

const WEB_ORIGINS = new Set([
  'https://amigo-secreto-handresh.netlify.app',
  'https://handresh.github.io',
  'http://localhost:8888',
]);
const ENVELOPE_ID = /^(?:[0-9A-Za-z]{8,16}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})$/i;
const UUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const PHONE = /^\+[1-9]\d{7,14}$/;
const SECRET = /^[A-Za-z0-9_-]{32,128}$/;
const ACTIVE_STATES = new Set(['pending', 'sending']);
const QUEUE_KEY = 'queue';
const RESERVATION_MS = 2 * 60 * 1000;
const QUEUE_MS = 24 * 60 * 60 * 1000;
const MAX_MESSAGES = 40;

function env(name) {
  return globalThis.Netlify?.env?.get(name) ?? process.env[name] ?? '';
}

function matches(provided, expected) {
  return provided.length === expected.length &&
    timingSafeEqual(Buffer.from(provided), Buffer.from(expected));
}

function response(origin, data, status = 200) {
  const headers = {
    'Cache-Control': 'no-store',
    Vary: 'Origin',
  };
  if (origin) {
    headers['Access-Control-Allow-Origin'] = origin;
    headers['Access-Control-Allow-Methods'] = 'GET, POST, OPTIONS';
    headers['Access-Control-Allow-Headers'] = 'Authorization, Content-Type';
  }
  return status === 204 ? new Response(null, { status, headers }) : Response.json(data, { status, headers });
}

function summarize(batch) {
  return {
    batchId: batch.id,
    messages: batch.messages.map(({ id, status }) => ({ id, status })),
  };
}

function matchesRequestedBatch(batch, id) {
  return batch && batch.id === id;
}

function forgetNumber(message, status) {
  return { id: message.id, status, claim: message.claim };
}

function expireMessages(batch, now) {
  for (const [index, message] of batch.messages.entries()) {
    if (message.status === 'sending' && message.deadline <= now) {
      batch.messages[index] = forgetNumber(message, 'unknown');
    } else if (batch.expiresAt <= now && (message.status === 'pending' || message.status === 'failed')) {
      batch.messages[index] = forgetNumber(message, 'expired');
    }
  }
}

function validTargets(targets) {
  return Array.isArray(targets) && targets.length >= 1 && targets.length <= MAX_MESSAGES &&
    targets.every((target) => typeof target?.id === 'string' && typeof target.phone === 'string' &&
      ENVELOPE_ID.test(target.id) && PHONE.test(target.phone)) &&
    new Set(targets.map(({ id }) => id)).size === targets.length &&
    new Set(targets.map(({ phone }) => phone)).size === targets.length;
}

async function makeBatch(body, now) {
  const envelopes = getStore({ name: 'sobres-amigo-secreto', consistency: 'strong' });
  const records = await Promise.all(body.targets.map(({ id }) => envelopes.get(id, { type: 'json' })));
  if (records.some((record) => !(record?.expiresAt > now))) return null;
  return {
    id: body.batchId,
    expiresAt: Math.min(now + QUEUE_MS, ...records.map(({ expiresAt }) => expiresAt)),
    messages: body.targets.map(({ id, phone }) => ({ id, phone, status: 'pending' })),
  };
}

export default async function handleSms(request) {
  const origin = request.headers.get('Origin') ?? '';
  const json = (data, status) => response(origin, data, status);
  if (origin && !WEB_ORIGINS.has(origin)) return response('', { error: 'Origen no autorizado.' }, 403);
  if (request.method === 'OPTIONS') return json(null, 204);

  const organizerKey = env('SMS_ORGANIZER_KEY');
  const gatewayKey = env('SMS_GATEWAY_KEY');
  const enabled = SECRET.test(organizerKey) && SECRET.test(gatewayKey) && organizerKey !== gatewayKey;
  if (request.method === 'GET') return json({ enabled });
  if (request.method !== 'POST') return json({ error: 'Método no permitido.' }, 405);
  if (!enabled) return json({ error: 'La pasarela SMS aún no está configurada.' }, 503);

  const provided = (request.headers.get('Authorization') ?? '').slice(7);
  if (!request.headers.get('Authorization')?.startsWith('Bearer ') || !SECRET.test(provided)) {
    return json({ error: 'Clave de acceso incorrecta.' }, 401);
  }
  const isOrganizer = matches(provided, organizerKey);
  const isGateway = !origin && matches(provided, gatewayKey);
  if (!isOrganizer && !isGateway) return json({ error: 'Clave de acceso incorrecta.' }, 401);
  if (!request.headers.get('Content-Type')?.startsWith('application/json')) {
    return json({ error: 'Formato de solicitud no admitido.' }, 415);
  }

  let body;
  try {
    const raw = await request.text();
    if (raw.length > 8192) return json({ error: 'Solicitud demasiado grande.' }, 413);
    body = JSON.parse(raw);
  } catch {
    return json({ error: 'Solicitud inválida.' }, 400);
  }

  const action = body?.action;
  const permitted = isOrganizer ? ['queue', 'status', 'retry'] : ['claim', 'complete'];
  if (!permitted.includes(action)) return json({ error: 'Operación no autorizada.' }, 403);
  if (action !== 'claim' && (typeof body.batchId !== 'string' || !UUID.test(body.batchId))) {
    return json({ error: 'Identificador de envío inválido.' }, 400);
  }
  if (action === 'queue' && !validTargets(body.targets)) {
    return json({ error: 'Revisa los números y los sobres seleccionados.' }, 400);
  }
  if (action === 'complete' && (typeof body.claim !== 'string' || !UUID.test(body.claim)
      || !['sent', 'failed', 'unknown'].includes(body.status))) {
    return json({ error: 'Resultado de envío inválido.' }, 400);
  }

  const store = getStore({ name: 'sms-amigo-secreto', consistency: 'strong' });
  let preparedBatch;
  for (let attempt = 0; attempt < 5; attempt++) {
    const entry = await store.getWithMetadata(QUEUE_KEY, { type: 'json' });
    const batch = entry?.data;
    const now = Date.now();
    const before = batch && JSON.stringify(batch);
    if (batch) expireMessages(batch, now);

    let result;
    let updated = batch;
    if (action === 'queue') {
      if (matchesRequestedBatch(batch, body.batchId)) {
        result = summarize(batch);
      } else {
        if (batch?.messages.some((message) => ACTIVE_STATES.has(message.status))) {
          return json({ error: 'La pasarela está procesando otro sorteo.' }, 409);
        }
        preparedBatch ??= await makeBatch(body, now);
        if (!preparedBatch) return json({ error: 'Hay sobres que ya vencieron o fueron eliminados.' }, 409);
        updated = preparedBatch;
        result = summarize(updated);
      }
    } else if (action === 'claim') {
      const next = batch && !batch.messages.some((message) => message.status === 'sending')
        && batch.messages.find((message) => message.status === 'pending');
      if (next) {
        next.status = 'sending';
        next.claim = randomUUID();
        next.deadline = now + RESERVATION_MS;
        result = {
          job: {
            batchId: batch.id, claim: next.claim, phone: next.phone,
            message: `Amigo Secreto: abre tu sobre https://amigo-secreto-handresh.netlify.app/#${next.id}`,
          },
        };
      } else {
        result = { job: null };
      }
    } else if (!matchesRequestedBatch(batch, body.batchId)) {
      return json({ error: 'El envío ya no está disponible.' }, 404);
    } else if (action === 'complete') {
      const index = batch.messages.findIndex((message) => message.claim === body.claim);
      const message = batch.messages[index];
      if (!message) return json({ error: 'La reserva del SMS ya no está disponible.' }, 409);
      if (ACTIVE_STATES.has(message.status) || message.status === 'unknown') {
        if (body.status === 'failed' && message.phone && batch.expiresAt > now) {
          batch.messages[index] = { id: message.id, phone: message.phone, status: 'failed', claim: message.claim };
        } else {
          batch.messages[index] = forgetNumber(message, body.status === 'failed' && !message.phone ? 'unknown' : body.status);
        }
      }
      result = { recorded: true };
    } else {
      if (action === 'retry') {
        batch.messages = batch.messages.map((message) => message.status === 'failed'
          ? { id: message.id, phone: message.phone, status: 'pending' }
          : message);
      }
      result = summarize(batch);
    }

    if (!updated || JSON.stringify(updated) === before) return json(result);
    const write = await store.setJSON(QUEUE_KEY, updated, entry ? { onlyIfMatch: entry.etag } : { onlyIfNew: true });
    if (write.modified) return json(result);
  }
  return json({ error: 'La cola cambió. Vuelve a intentarlo.' }, 503);
}

export const config = { path: '/api/sms', method: ['GET', 'POST', 'OPTIONS'] };
