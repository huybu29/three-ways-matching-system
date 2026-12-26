import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080/api';
const PASSWORD = __ENV.DEMO_PASSWORD || 'Password@123';

// match-runs luôn trả 201 kèm kết quả đối chiếu: đủ hạn mức -> MATCHED, hết hạn mức -> EXCEPTION.
const overCapacityMatched = new Counter('over_capacity_matched');
const overCapacityBlocked = new Counter('over_capacity_blocked');
// Ghép tay (POST /matches) vượt hạn mức trả 409 ALLOCATION_CAPACITY_EXCEEDED.
const manualCapacityCreated = new Counter('manual_capacity_201');
const manualCapacityConflict = new Counter('manual_capacity_409');
const reversedOrderSuccess = new Counter('reversed_order_2xx');
const parallelPostSuccess = new Counter('parallel_post_2xx');
const deadlockErrors = new Counter('deadlock_errors');
const serverErrors = new Counter('server_5xx_errors');

const EXPECTED = http.expectedStatuses({ min: 200, max: 299 }, 409);

export const options = {
  setupTimeout: '120s',
  scenarios: {
    over_capacity_race: {
      executor: 'per-vu-iterations',
      vus: 50,
      iterations: 1,
      exec: 'runOverCapacity',
    },
    reversed_order_deadlock_check: {
      executor: 'per-vu-iterations',
      vus: 20,
      iterations: 2,
      startTime: '5s',
      exec: 'runReversedOrder',
    },
    parallel_post: {
      executor: 'per-vu-iterations',
      vus: 10,
      iterations: 1,
      startTime: '12s',
      exec: 'runParallelPost',
    },
    manual_over_capacity_race: {
      executor: 'per-vu-iterations',
      vus: 50,
      iterations: 1,
      startTime: '17s',
      exec: 'runManualOverCapacity',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<1500'],
    http_req_failed: ['rate==0'],
    checks: ['rate==1'],
    deadlock_errors: ['count==0'],
    server_5xx_errors: ['count==0'],
    over_capacity_matched: ['count==10'],
    over_capacity_blocked: ['count==40'],
    manual_capacity_201: ['count==10'],
    manual_capacity_409: ['count==40'],
    reversed_order_2xx: ['count==40'],
    parallel_post_2xx: ['count==10'],
  },
};

function uuidv4() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = Math.floor(Math.random() * 16);
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

function apiPost(path, body, token, extraHeaders = {}) {
  return http.post(`${BASE_URL}${path}`, JSON.stringify(body), {
    responseCallback: EXPECTED,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      'Idempotency-Key': uuidv4(),
      ...extraHeaders,
    },
  });
}

function login(username) {
  const res = http.post(
    `${BASE_URL}/auth/login`,
    JSON.stringify({ username, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  if (res.status !== 200) {
    throw new Error(`Login failed for ${username}: status=${res.status} body=${res.body}`);
  }
  return res.json('access_token');
}

export function setup() {
  const adminToken = login('admin');
  const matcherToken = login('matcher');
  const approverToken = login('approver');
  const posterToken = login('poster');

  const tag = Date.now().toString().slice(-6);
  const taxCode = `039${String(Math.floor(1000000 + Math.random() * 8999999))}`;

  const supRes = apiPost(
    '/suppliers',
    {
      code: `SUP-K6-${tag}`,
      name: `K6 Load Test Supplier ${tag}`,
      tax_code: taxCode,
      address: 'Ho Chi Minh City',
    },
    adminToken
  );
  if (supRes.status !== 201) {
    throw new Error(`Supplier create failed: ${supRes.status} ${supRes.body}`);
  }
  const supplierId = supRes.json('id');

  const polRes = apiPost(
    '/tolerance-policies',
    {
      name: `K6 Policy ${tag}`,
      supplier_id: supplierId,
      qty_tolerance_pct: '0.0000',
      price_tolerance_pct: '0.0000',
      amount_tolerance_abs: '0.0000',
      require_grn: true,
      is_default: false,
      is_active: true,
    },
    adminToken
  );
  if (polRes.status !== 201) {
    throw new Error(`Policy create failed: ${polRes.status} ${polRes.body}`);
  }

  // 1. Over-capacity fixture: 1 PO line with 100 units + GRN 100 + 50 invoices (10 units each)
  const capPo = apiPost(
    '/purchase-orders',
    {
      po_number: `PO-K6-CAP-${tag}`,
      supplier_id: supplierId,
      order_date: '2026-12-20',
      currency: 'VND',
      lines: [
        {
          line_no: 1,
          item_code: `K6-CAP-${tag}`,
          description: 'K6 capacity contention line',
          ordered_qty: 100,
          unit_price: 100000,
          vat_rate: 0.1,
        },
      ],
    },
    matcherToken
  ).json();
  const capPoId = capPo.id;
  const capPoLineId = capPo.lines[0].id;

  apiPost(
    '/goods-receipts',
    {
      grn_number: `GRN-K6-CAP-${tag}`,
      purchase_order_id: capPoId,
      received_date: '2026-12-20',
      lines: [{ po_line_id: capPoLineId, received_qty: 100 }],
    },
    matcherToken
  );

  const overCapInvoiceIds = [];
  for (let i = 0; i < 50; i++) {
    const inv = apiPost(
      '/invoices',
      {
        supplier_id: supplierId,
        purchase_order_id: capPoId,
        invoice_series: '1C26K6C',
        invoice_number: `C${tag}${String(i).padStart(3, '0')}`,
        issue_date: '2026-12-20',
        currency: 'VND',
        subtotal: 1000000,
        vat_amount: 100000,
        total: 1100000,
        lines: [
          {
            line_no: 1,
            po_line_id: capPoLineId,
            item_code: `K6-CAP-${tag}`,
            qty: 10,
            unit_price: 100000,
            vat_rate: 0.1,
          },
        ],
      },
      matcherToken
    ).json();
    overCapInvoiceIds.push(inv.id);
  }

  // 2. Reversed-order deadlock check fixture: 2 PO lines (A & B) + 40 invoices (2 units each)
  const revPo = apiPost(
    '/purchase-orders',
    {
      po_number: `PO-K6-REV-${tag}`,
      supplier_id: supplierId,
      order_date: '2026-12-20',
      currency: 'VND',
      lines: [
        {
          line_no: 1,
          item_code: `K6-REVA-${tag}`,
          ordered_qty: 1000,
          unit_price: 100000,
          vat_rate: 0.1,
        },
        {
          line_no: 2,
          item_code: `K6-REVB-${tag}`,
          ordered_qty: 1000,
          unit_price: 100000,
          vat_rate: 0.1,
        },
      ],
    },
    matcherToken
  ).json();
  const poLineA = revPo.lines[0].id;
  const poLineB = revPo.lines[1].id;

  const revGrn = apiPost(
    '/goods-receipts',
    {
      grn_number: `GRN-K6-REV-${tag}`,
      purchase_order_id: revPo.id,
      received_date: '2026-12-20',
      lines: [
        { po_line_id: poLineA, received_qty: 1000 },
        { po_line_id: poLineB, received_qty: 1000 },
      ],
    },
    matcherToken
  ).json();
  const grnLineA = revGrn.lines[0].id;
  const grnLineB = revGrn.lines[1].id;

  const reversedInvoices = [];
  for (let i = 0; i < 40; i++) {
    const inv = apiPost(
      '/invoices',
      {
        supplier_id: supplierId,
        invoice_series: '1C26K6R',
        invoice_number: `R${tag}${String(i).padStart(3, '0')}`,
        issue_date: '2026-12-20',
        currency: 'VND',
        subtotal: 200000,
        vat_amount: 20000,
        total: 220000,
        lines: [
          {
            line_no: 1,
            item_code: `K6-REVA-${tag}`,
            qty: 2,
            unit_price: 100000,
            vat_rate: 0.1,
          },
        ],
      },
      matcherToken
    ).json();
    reversedInvoices.push({ invoiceId: inv.id, invoiceLineId: inv.lines[0].id });
  }

  // 2b. Manual over-capacity fixture: 1 PO line with 100 units + 50 invoices (10 units each)
  const manPo = apiPost(
    '/purchase-orders',
    {
      po_number: `PO-K6-MAN-${tag}`,
      supplier_id: supplierId,
      order_date: '2026-12-20',
      currency: 'VND',
      lines: [
        { line_no: 1, item_code: `K6-MAN-${tag}`, ordered_qty: 100, unit_price: 100000, vat_rate: 0.1 },
      ],
    },
    matcherToken
  ).json();
  const manPoLineId = manPo.lines[0].id;
  const manGrnLineId = apiPost(
    '/goods-receipts',
    {
      grn_number: `GRN-K6-MAN-${tag}`,
      purchase_order_id: manPo.id,
      received_date: '2026-12-20',
      lines: [{ po_line_id: manPoLineId, received_qty: 100 }],
    },
    matcherToken
  ).json('lines.0.id');
  const manualInvoices = [];
  for (let i = 0; i < 50; i++) {
    const inv = apiPost(
      '/invoices',
      {
        supplier_id: supplierId,
        purchase_order_id: manPo.id,
        invoice_series: '1C26K6M',
        invoice_number: `M${tag}${String(i).padStart(3, '0')}`,
        issue_date: '2026-12-20',
        currency: 'VND',
        lines: [
          {
            line_no: 1,
            po_line_id: manPoLineId,
            item_code: `K6-MAN-${tag}`,
            qty: 10,
            unit_price: 100000,
            vat_rate: 0.1,
          },
        ],
      },
      matcherToken
    ).json();
    manualInvoices.push({ invoiceId: inv.id, invoiceLineId: inv.lines[0].id });
  }

  // 3. Parallel posting fixture: 10 APPROVED matches
  const postPo = apiPost(
    '/purchase-orders',
    {
      po_number: `PO-K6-PST-${tag}`,
      supplier_id: supplierId,
      order_date: '2026-12-20',
      currency: 'VND',
      lines: [
        {
          line_no: 1,
          item_code: `K6-PST-${tag}`,
          ordered_qty: 100,
          unit_price: 100000,
          vat_rate: 0.1,
        },
      ],
    },
    matcherToken
  ).json();
  const postPoLineId = postPo.lines[0].id;

  apiPost(
    '/goods-receipts',
    {
      grn_number: `GRN-K6-PST-${tag}`,
      purchase_order_id: postPo.id,
      received_date: '2026-12-20',
      lines: [{ po_line_id: postPoLineId, received_qty: 100 }],
    },
    matcherToken
  );

  const approvedMatchIds = [];
  for (let i = 0; i < 10; i++) {
    const inv = apiPost(
      '/invoices',
      {
        supplier_id: supplierId,
        purchase_order_id: postPo.id,
        invoice_series: '1C26K6P',
        invoice_number: `P${tag}${String(i).padStart(3, '0')}`,
        issue_date: '2026-12-20',
        currency: 'VND',
        subtotal: 500000,
        vat_amount: 50000,
        total: 550000,
        lines: [
          {
            line_no: 1,
            po_line_id: postPoLineId,
            item_code: `K6-PST-${tag}`,
            qty: 5,
            unit_price: 100000,
            vat_rate: 0.1,
          },
        ],
      },
      matcherToken
    ).json();

    const matchRun = apiPost(`/invoices/${inv.id}/match-runs`, {}, matcherToken).json();
    const matchId = matchRun.match.id;
    const matchVersion = matchRun.match.version;

    const appRes = apiPost(
      `/matches/${matchId}/approve`,
      { comment: 'K6 pre-approved' },
      approverToken,
      { 'If-Match': `"${matchVersion}"` }
    );
    if (appRes.status !== 200) {
      throw new Error(`Approve failed: ${appRes.status} ${appRes.body}`);
    }
    approvedMatchIds.push({ id: matchId, version: appRes.json('version') });
  }

  return {
    matcherToken,
    posterToken,
    capPoId,
    capPoLineId,
    overCapInvoiceIds,
    poLineA,
    poLineB,
    grnLineA,
    grnLineB,
    reversedInvoices,
    manPoId: manPo.id,
    manPoLineId,
    manGrnLineId,
    manualInvoices,
    approvedMatchIds,
  };
}

function recordErrorCode(res) {
  if (res.status >= 500) {
    serverErrors.add(1);
    return;
  }
  try {
    const code = res.json('code');
    if (code === 'DEADLOCK_DETECTED') deadlockErrors.add(1);
  } catch (_) {}
}

export function runOverCapacity(data) {
  const idx = exec.scenario.iterationInTest;
  const invId = data.overCapInvoiceIds[idx];
  const res = apiPost(`/invoices/${invId}/match-runs`, {}, data.matcherToken);

  const invoiceStatus = res.status === 201 ? res.json('invoiceStatus') : null;
  if (invoiceStatus === 'MATCHED') overCapacityMatched.add(1);
  else if (invoiceStatus === 'EXCEPTION') overCapacityBlocked.add(1);
  recordErrorCode(res);

  check(res, {
    'over_capacity returns 201': (r) => r.status === 201,
    'over_capacity no 5xx': (r) => r.status < 500,
  });
}

export function runReversedOrder(data) {
  const idx = exec.scenario.iterationInTest;
  const target = data.reversedInvoices[idx];
  const allocations =
    idx % 2 === 0
      ? [
          {
            invoice_line_id: target.invoiceLineId,
            po_line_id: data.poLineA,
            grn_line_id: data.grnLineA,
            qty: '1.0000',
          },
          {
            invoice_line_id: target.invoiceLineId,
            po_line_id: data.poLineB,
            grn_line_id: data.grnLineB,
            qty: '1.0000',
          },
        ]
      : [
          {
            invoice_line_id: target.invoiceLineId,
            po_line_id: data.poLineB,
            grn_line_id: data.grnLineB,
            qty: '1.0000',
          },
          {
            invoice_line_id: target.invoiceLineId,
            po_line_id: data.poLineA,
            grn_line_id: data.grnLineA,
            qty: '1.0000',
          },
        ];

  const res = apiPost(
    '/matches',
    {
      invoice_id: target.invoiceId,
      require_grn: true,
      allocations,
    },
    data.matcherToken
  );

  if (res.status === 200 || res.status === 201) reversedOrderSuccess.add(1);
  recordErrorCode(res);

  check(res, {
    'reversed_order returns 201': (r) => r.status === 201,
    'reversed_order no 5xx': (r) => r.status < 500,
  });
}

export function runManualOverCapacity(data) {
  const target = data.manualInvoices[exec.scenario.iterationInTest];
  const res = apiPost(
    '/matches',
    {
      invoice_id: target.invoiceId,
      require_grn: true,
      allocations: [
        {
          invoice_line_id: target.invoiceLineId,
          po_line_id: data.manPoLineId,
          grn_line_id: data.manGrnLineId,
          qty: '10.0000',
        },
      ],
    },
    data.matcherToken
  );

  if (res.status === 201) manualCapacityCreated.add(1);
  else if (res.status === 409 && res.json('code') === 'ALLOCATION_CAPACITY_EXCEEDED') manualCapacityConflict.add(1);
  recordErrorCode(res);

  check(res, {
    'manual_over_capacity returns 201 or 409': (r) => r.status === 201 || r.status === 409,
  });
}

export function runParallelPost(data) {
  const idx = exec.scenario.iterationInTest;
  const target = data.approvedMatchIds[idx];
  const res = apiPost(
    `/matches/${target.id}/post`,
    { posting_date: '2026-12-24', description: 'K6 parallel post' },
    data.posterToken,
    { 'If-Match': `"${target.version}"` }
  );

  if (res.status === 200) parallelPostSuccess.add(1);
  recordErrorCode(res);

  check(res, {
    'parallel_post returns 200': (r) => r.status === 200,
    'parallel_post status is POSTED': (r) => r.json('match.status') === 'POSTED',
  });
}

export function teardown(data) {
  for (const [poId, lineId] of [
    [data.capPoId, data.capPoLineId],
    [data.manPoId, data.manPoLineId],
  ]) {
    const capRes = http.get(`${BASE_URL}/purchase-orders/${poId}/lines/${lineId}/capacity`, {
      headers: { Authorization: `Bearer ${data.matcherToken}` },
    });
    if (capRes.status !== 200) {
      throw new Error(`Post-test capacity query failed: ${capRes.status}`);
    }
    const snap = capRes.json();
    console.log(
      `[reconciliation] ordered=${snap.orderedQty} reserved=${snap.reservedQty} allocated=${snap.allocatedQty} remaining=${snap.remainingQty}`
    );
    if (Number(snap.reservedQty) !== 100 || Number(snap.remainingQty) !== 0) {
      throw new Error(`Capacity drift detected! ${JSON.stringify(snap)}`);
    }
  }
}
