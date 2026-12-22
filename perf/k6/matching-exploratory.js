import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

const success2xxCount = new Counter('match_success_2xx');
const lockConflictCount = new Counter('match_lock_conflicts');
const deadlockCount = new Counter('match_deadlocks');
const capacityExceededCount = new Counter('match_capacity_exceeded');
const stateConflictCount = new Counter('match_state_conflicts');
const dbTimeoutCount = new Counter('match_db_timeouts');
const serverErrorCount = new Counter('match_server_errors');
const otherStatusCount = new Counter('match_other_status');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const AUTH_TOKEN = __ENV.AUTH_TOKEN || '';
const INVOICE_IDS = (__ENV.INVOICE_IDS || '')
  .split(',')
  .map((id) => id.trim())
  .filter(Boolean);

// Đặt REPEAT_PER_INVOICE=1 cho throughput/capacity test; đặt 2-5 cho race test cùng hóa đơn
const REPEAT = Math.max(1, Number(__ENV.REPEAT_PER_INVOICE || '1'));
const VUS = Math.max(1, Number(__ENV.VUS || '20'));
const expectedStatuses = http.expectedStatuses(200, 201, 409);

export const options = {
  scenarios: {
    unique_or_race: {
      executor: 'shared-iterations',
      vus: Math.min(VUS, Math.max(1, INVOICE_IDS.length * REPEAT)),
      iterations: Math.max(1, INVOICE_IDS.length * REPEAT),
      maxDuration: '3m',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<2000'],
    http_req_failed: ['rate<0.01'],
    match_server_errors: ['count==0'],
    match_deadlocks: ['count==0'],
  },
};

export function setup() {
  if (!AUTH_TOKEN || AUTH_TOKEN.includes('<') || AUTH_TOKEN.split('.').length !== 3) {
    throw new Error('AUTH_TOKEN không hợp lệ');
  }
  if (INVOICE_IDS.length === 0) {
    throw new Error('Thiếu INVOICE_IDS');
  }
}

export default function () {
  const idx = exec.scenario.iterationInTest % INVOICE_IDS.length;
  const invoiceId = INVOICE_IDS[idx];

  const res = http.post(`${BASE_URL}/api/invoices/${invoiceId}/match-runs`, null, {
    headers: {
      Authorization: `Bearer ${AUTH_TOKEN}`,
      'Idempotency-Key': uuidv4(),
      'Content-Type': 'application/json',
    },
    responseCallback: expectedStatuses,
    tags: { endpoint: 'auto_match' },
  });

  if (res.status === 200 || res.status === 201) {
    success2xxCount.add(1);
    return check(res, { 'status < 500': (r) => r.status < 500 });
  }
  if (res.status >= 500) serverErrorCount.add(1);

  let code = '';
  try {
    code = res.json('code') || '';
  } catch (_) {
    code = '';
  }

  if (code === 'LOCK_CONFLICT') lockConflictCount.add(1);
  else if (code === 'DEADLOCK_DETECTED') deadlockCount.add(1);
  else if (code === 'ALLOCATION_CAPACITY_EXCEEDED') capacityExceededCount.add(1);
  else if (code === 'INVALID_STATE_TRANSITION') stateConflictCount.add(1);
  else if (code === 'DATABASE_TIMEOUT') dbTimeoutCount.add(1);
  else otherStatusCount.add(1);

  check(res, {
    'status < 500': (r) => r.status < 500,
    'expected outcome (200/201/409)': (r) => [200, 201, 409].includes(r.status),
    'no deadlock detected': () => code !== 'DEADLOCK_DETECTED',
  });
}