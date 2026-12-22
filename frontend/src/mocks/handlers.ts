import { http, HttpResponse } from 'msw';
import { UserRole } from '@/lib/api/types';

interface MockSupplier {
  id: string;
  code: string;
  name: string;
  tax_code: string;
  address: string | null;
  version: number;
  created_at: string;
}

interface MockPolicy {
  id: string;
  name: string;
  supplier_id: string | null;
  item_category: string | null;
  min_amount: string | null;
  max_amount: string | null;
  qty_tolerance_pct: string;
  price_tolerance_pct: string;
  amount_tolerance_abs: string;
  require_grn: boolean;
  is_default: boolean;
  active: boolean;
  version: number;
  created_at: string;
}

const idempotencyStore = new Map<string, { bodyHash: string; status: number; payload: unknown; etag?: string }>();

const DEFAULT_SUPPLIERS: MockSupplier[] = [
  {
    id: '10000000-0000-0000-0000-000000000001',
    code: 'SUP-VN-001',
    name: 'Công ty TNHH Thiết Bị Công Nghiệp Sài Gòn',
    tax_code: '0301234567',
    address: 'Quận 1, TP. Hồ Chí Minh',
    version: 0,
    created_at: '2026-11-01T08:00:00Z',
  },
  {
    id: '10000000-0000-0000-0000-000000000002',
    code: 'SUP-VN-002',
    name: 'Công ty Cổ Phần Vật Tư Thành Mỹ',
    tax_code: '0109876543-001',
    address: 'Bình Thạnh, TP. Hồ Chí Minh',
    version: 0,
    created_at: '2026-11-02T09:30:00Z',
  },
];

function loadSuppliers(): MockSupplier[] {
  if (typeof window === 'undefined') return [...DEFAULT_SUPPLIERS];
  const raw = window.localStorage.getItem('tmw_mock_suppliers');
  if (!raw) {
    window.localStorage.setItem('tmw_mock_suppliers', JSON.stringify(DEFAULT_SUPPLIERS));
    return [...DEFAULT_SUPPLIERS];
  }
  return JSON.parse(raw) as MockSupplier[];
}

function saveSuppliers(list: MockSupplier[]): void {
  if (typeof window !== 'undefined') {
    window.localStorage.setItem('tmw_mock_suppliers', JSON.stringify(list));
  }
}

const policies: MockPolicy[] = [
  {
    id: '20000000-0000-0000-0000-000000000001',
    name: 'Chính sách dung sai mặc định toàn hệ thống',
    supplier_id: null,
    item_category: null,
    min_amount: null,
    max_amount: null,
    qty_tolerance_pct: '2.0000',
    price_tolerance_pct: '1.5000',
    amount_tolerance_abs: '10000.0000',
    require_grn: true,
    is_default: true,
    active: true,
    version: 0,
    created_at: '2026-11-01T07:00:00Z',
  },
];

const ROLE_BY_USERNAME: Record<string, UserRole[]> = {
  admin: ['ADMIN', 'BUYER', 'ACCOUNTANT', 'APPROVER', 'MATCHER'],
  buyer: ['BUYER'],
  accountant: ['ACCOUNTANT'],
  approver: ['APPROVER'],
  matcher: ['MATCHER'],
};

const mockPurchaseOrders = [
  {
    id: '30000000-0000-0000-0000-000000000001',
    po_number: 'PO-2026-0001',
    supplier_id: '10000000-0000-0000-0000-000000000001',
    order_date: '2026-11-10',
    currency: 'VND',
    status: 'OPEN',
    total_amount: '11000000.0000',
    version: 0,
    created_at: '2026-11-10T09:00:00Z',
    lines: [
      {
        id: '31000000-0000-0000-0000-000000000001',
        line_no: 1,
        item_code: 'CNC-MOTOR-01',
        description: 'Động cơ servo 2.2kW',
        ordered_qty: '100.0000',
        unit_price: '100000.0000',
        vat_rate: '0.1000',
        line_amount: '10000000.0000',
        capacity: {
          ordered_qty: '100.0000',
          received_qty: '75.0000',
          reserved_qty: '25.0000',
          allocated_qty: '40.0000',
          available_qty: '35.0000',
        },
      },
    ],
  },
];

const mockGoodsReceipts = [
  {
    id: '40000000-0000-0000-0000-000000000001',
    grn_number: 'GRN-2026-0001',
    purchase_order_id: '30000000-0000-0000-0000-000000000001',
    received_date: '2026-11-12',
    notes: 'Nhập kho đợt 1 đủ chất lượng',
    created_at: '2026-11-12T10:00:00Z',
  },
];

const mockInvoices = [
  {
    id: '50000000-0000-0000-0000-000000000001',
    supplier_id: '10000000-0000-0000-0000-000000000001',
    purchase_order_id: '30000000-0000-0000-0000-000000000001',
    invoice_series: '1C26TAA',
    invoice_number: '0000101',
    issue_date: '2026-11-14',
    currency: 'VND',
    status: 'RECEIVED',
    status_reason: null as string | null,
    subtotal: '2500000.0000',
    vat_amount: '250000.0000',
    total: '2750000.0000',
    version: 0,
    created_at: '2026-11-14T11:00:00Z',
  },
];

function problemResponse(status: number, code: string, title: string, detail: string) {
  return HttpResponse.json(
    {
      type: `https://tmw.internal/errors/${code.toLowerCase()}`,
      title,
      status,
      detail,
      code,
    },
    { status }
  );
}

function parseIfMatch(headerValue: string | null): number | null {
  if (!headerValue) return null;
  const cleaned = headerValue.replace(/^W\//, '').replace(/"/g, '').trim();
  const parsed = Number(cleaned);
  return Number.isInteger(parsed) ? parsed : null;
}

export const handlers = [
  http.post('*/api/auth/login', async ({ request }) => {
    const body = (await request.json()) as { username?: string; password?: string };
    const username = (body.username || '').trim().toLowerCase();

    if (!username || !body.password || body.password.length < 4) {
      return problemResponse(401, 'INVALID_CREDENTIALS', 'Đăng nhập thất bại', 'Tên đăng nhập hoặc mật khẩu không đúng.');
    }

    const roles: UserRole[] = ROLE_BY_USERNAME[username] || ['MATCHER'];
    return HttpResponse.json({
      access_token: `mock-jwt-${username}-${Date.now()}`,
      token_type: 'Bearer',
      expires_in: 3600,
      user: {
        id: '99999999-9999-9999-9999-999999999999',
        username,
        roles,
      },
    });
  }),

  http.get('*/api/suppliers', ({ request }) => {
    const suppliers = loadSuppliers();
    const url = new URL(request.url);
    const taxCode = url.searchParams.get('tax_code')?.trim();
    const filtered = taxCode
      ? suppliers.filter((s) => s.tax_code.includes(taxCode))
      : suppliers;

    return HttpResponse.json({
      items: filtered,
      next_cursor: null,
      has_more: false,
    });
  }),

  http.get('*/api/suppliers/:id', ({ params }) => {
    const suppliers = loadSuppliers();
    const found = suppliers.find((s) => s.id === params.id);
    if (!found) {
      return problemResponse(404, 'RESOURCE_NOT_FOUND', 'Không tìm thấy', `Không tìm thấy nhà cung cấp ${params.id}`);
    }
    return HttpResponse.json(found, {
      headers: { ETag: `"${found.version}"` },
    });
  }),

  http.post('*/api/suppliers', async ({ request }) => {
    const suppliers = loadSuppliers();
    const idemKey = request.headers.get('Idempotency-Key');
    const rawText = await request.text();

    if (idemKey && idempotencyStore.has(idemKey)) {
      const cached = idempotencyStore.get(idemKey)!;
      if (cached.bodyHash !== rawText) {
        return problemResponse(
          409,
          'IDEMPOTENCY_KEY_REUSED',
          'Trùng khóa Idempotency-Key',
          'Idempotency-Key đã được sử dụng với nội dung request khác.'
        );
      }
      return HttpResponse.json(cached.payload as Record<string, unknown>, {
        status: cached.status,
        headers: {
          'X-Idempotency-Replayed': 'true',
          ...(cached.etag ? { ETag: cached.etag } : {}),
        },
      });
    }

    const body = JSON.parse(rawText) as {
      code: string;
      name: string;
      tax_code: string;
      address?: string;
    };

    const normalizedCode = body.code.trim().toUpperCase();
    const normalizedTax = body.tax_code.trim();

    if (suppliers.some((s) => s.tax_code === normalizedTax || s.code === normalizedCode)) {
      return problemResponse(
        409,
        'DUPLICATE_RESOURCE',
        'Trùng dữ liệu nhà cung cấp',
        `Mã số thuế ${normalizedTax} hoặc mã ${normalizedCode} đã tồn tại.`
      );
    }

    const created: MockSupplier = {
      id: crypto.randomUUID(),
      code: normalizedCode,
      name: body.name.trim(),
      tax_code: normalizedTax,
      address: body.address?.trim() || null,
      version: 0,
      created_at: new Date().toISOString(),
    };
    suppliers.unshift(created);
    saveSuppliers(suppliers);

    if (idemKey) {
      idempotencyStore.set(idemKey, {
        bodyHash: rawText,
        status: 201,
        payload: created,
        etag: '"0"',
      });
    }

    return HttpResponse.json(created, {
      status: 201,
      headers: { ETag: '"0"' },
    });
  }),

  http.put('*/api/suppliers/:id', async ({ params, request }) => {
    const suppliers = loadSuppliers();
    const found = suppliers.find((s) => s.id === params.id);
    if (!found) {
      return problemResponse(404, 'RESOURCE_NOT_FOUND', 'Không tìm thấy', `Không tìm thấy nhà cung cấp ${params.id}`);
    }

    const expectedVersion = parseIfMatch(request.headers.get('If-Match'));
    if (expectedVersion === null) {
      return problemResponse(428, 'PRECONDITION_REQUIRED', 'Thiếu If-Match', 'Bắt buộc gửi header If-Match khi cập nhật.');
    }
    if (expectedVersion !== found.version) {
      return problemResponse(
        412,
        'VERSION_CONFLICT',
        'Xung đột phiên bản',
        `Dữ liệu đã bị thay đổi (If-Match=${expectedVersion}, hiện tại=${found.version}).`
      );
    }

    const body = (await request.json()) as { name: string; tax_code: string; address?: string };
    found.name = body.name.trim();
    found.tax_code = body.tax_code.trim();
    found.address = body.address?.trim() || null;
    found.version += 1;
    saveSuppliers(suppliers);

    return HttpResponse.json(found, {
      headers: { ETag: `"${found.version}"` },
    });
  }),

  http.get('*/api/tolerance-policies', () => {
    return HttpResponse.json({
      items: policies,
      next_cursor: null,
      has_more: false,
    });
  }),

  http.get('*/api/tolerance-policies/:id', ({ params }) => {
    const found = policies.find((p) => p.id === params.id);
    if (!found) {
      return problemResponse(404, 'NOT_FOUND', 'Không tìm thấy', `Không tìm thấy chính sách ${params.id}`);
    }
    return HttpResponse.json(found, {
      headers: { ETag: `"${found.version}"` },
    });
  }),

  http.post('*/api/tolerance-policies', async ({ request }) => {
    const body = (await request.json()) as Omit<MockPolicy, 'id' | 'version' | 'created_at'>;
    if (body.is_default) {
      policies.forEach((p) => {
        p.is_default = false;
      });
    }
    const created: MockPolicy = {
      ...body,
      id: crypto.randomUUID(),
      active: body.active ?? true,
      require_grn: body.require_grn ?? true,
      is_default: Boolean(body.is_default),
      version: 0,
      created_at: new Date().toISOString(),
    };
    policies.unshift(created);
    return HttpResponse.json(created, {
      status: 201,
      headers: { ETag: '"0"' },
    });
  }),

  http.put('*/api/tolerance-policies/:id', async ({ params, request }) => {
    const found = policies.find((p) => p.id === params.id);
    if (!found) {
      return problemResponse(404, 'NOT_FOUND', 'Không tìm thấy', `Không tìm thấy chính sách ${params.id}`);
    }

    const expectedVersion = parseIfMatch(request.headers.get('If-Match'));
    if (expectedVersion === null) {
      return problemResponse(428, 'PRECONDITION_REQUIRED', 'Thiếu If-Match', 'Bắt buộc gửi header If-Match khi cập nhật.');
    }
    if (expectedVersion !== found.version) {
      return problemResponse(
        412,
        'VERSION_CONFLICT',
        'Xung đột phiên bản',
        `Chính sách đã bị cập nhật bởi người khác (hiện tại=${found.version}).`
      );
    }

    const body = (await request.json()) as Partial<MockPolicy>;
    Object.assign(found, body);
    found.version += 1;

    return HttpResponse.json(found, {
      headers: { ETag: `"${found.version}"` },
    });
  }),

  http.get('*/api/purchase-orders', () =>
    HttpResponse.json({ items: mockPurchaseOrders, next_cursor: null, has_more: false })
  ),

  http.get('*/api/purchase-orders/:id', ({ params }) => {
    const found = mockPurchaseOrders.find((p) => p.id === params.id);
    if (!found) return problemResponse(404, 'NOT_FOUND', 'Không tìm thấy PO', 'PO không tồn tại');
    return HttpResponse.json(found, { headers: { ETag: `"${found.version}"` } });
  }),

  http.post('*/api/purchase-orders', async ({ request }) => {
    const body = (await request.json()) as Record<string, unknown>;
    const created = {
      id: crypto.randomUUID(),
      ...body,
      status: 'OPEN',
      total_amount: '1000000.0000',
      version: 0,
      created_at: new Date().toISOString(),
    };
    mockPurchaseOrders.unshift(created as (typeof mockPurchaseOrders)[number]);
    return HttpResponse.json(created, { status: 201, headers: { ETag: '"0"' } });
  }),

  http.post('*/api/purchase-orders/:id/close', ({ params }) => {
    const found = mockPurchaseOrders.find((p) => p.id === params.id);
    if (!found) return problemResponse(404, 'NOT_FOUND', 'Không tìm thấy PO', 'PO không tồn tại');
    found.status = 'CLOSED';
    found.version += 1;
    return HttpResponse.json(found, { headers: { ETag: `"${found.version}"` } });
  }),

  http.get('*/api/goods-receipts', () =>
    HttpResponse.json({ items: mockGoodsReceipts, next_cursor: null, has_more: false })
  ),

  http.post('*/api/goods-receipts', async ({ request }) => {
    const body = (await request.json()) as Record<string, unknown>;
    const created = { id: crypto.randomUUID(), ...body, created_at: new Date().toISOString() };
    mockGoodsReceipts.unshift(created as (typeof mockGoodsReceipts)[number]);
    return HttpResponse.json(created, { status: 201 });
  }),

  http.get('*/api/invoices', () =>
    HttpResponse.json({ items: mockInvoices, next_cursor: null, has_more: false })
  ),

  http.get('*/api/invoices/:id', ({ params }) => {
    const found = mockInvoices.find((i) => i.id === params.id);
    if (!found) return problemResponse(404, 'NOT_FOUND', 'Không tìm thấy HĐ', 'Hóa đơn không tồn tại');
    return HttpResponse.json(found, { headers: { ETag: `"${found.version}"` } });
  }),

  http.post('*/api/invoices', async ({ request }) => {
    const body = (await request.json()) as {
      supplier_id: string;
      invoice_series: string;
      invoice_number: string;
    };
    const isDup = mockInvoices.some(
      (i) =>
        i.supplier_id === body.supplier_id &&
        i.invoice_series === body.invoice_series &&
        i.invoice_number === body.invoice_number &&
        i.status !== 'VOID'
    );
    if (isDup) {
      return problemResponse(
        409,
        'DUPLICATE_INVOICE',
        'Hóa đơn trùng lặp',
        `Hóa đơn ${body.invoice_series}-${body.invoice_number} của nhà cung cấp này đã tồn tại.`
      );
    }
    const created = {
      id: crypto.randomUUID(),
      ...body,
      status: 'RECEIVED',
      status_reason: null,
      version: 0,
      created_at: new Date().toISOString(),
    };
    mockInvoices.unshift(created as (typeof mockInvoices)[number]);
    return HttpResponse.json(created, { status: 201, headers: { ETag: '"0"' } });
  }),

  http.post('*/api/invoices/:id/void', async ({ params, request }) => {
    const found = mockInvoices.find((i) => i.id === params.id);
    if (!found) return problemResponse(404, 'NOT_FOUND', 'Không tìm thấy HĐ', 'Hóa đơn không tồn tại');
    const expected = parseIfMatch(request.headers.get('If-Match'));
    if (expected === null) {
      return problemResponse(428, 'PRECONDITION_REQUIRED', 'Thiếu If-Match', 'Thiếu header If-Match.');
    }
    if (expected !== found.version) {
      return problemResponse(412, 'VERSION_CONFLICT', 'Xung đột phiên bản', 'Hóa đơn đã bị thay đổi.');
    }
    const body = (await request.json()) as { reason?: string };
    found.status = 'VOID';
    (found as { status_reason: string | null }).status_reason = body.reason || null;
    found.version += 1;
    return HttpResponse.json(found, { headers: { ETag: `"${found.version}"` } });
  }),
];