import { apiClient } from './axiosClient';

export interface VatRowDto {
  supplier_tax_code: string;
  supplier_name: string;
  invoice_series: string;
  invoice_number: string;
  issue_date: string;
  subtotal_before_tax: number | string;
  vat_rate: number | string;
  vat_amount: number | string;
}

export interface VatInputReportDto {
  period: string;
  period_from: string;
  period_to: string;
  total_before_tax: number | string;
  total_vat: number | string;
  invoice_count: number;
  rows: VatRowDto[];
}

export async function getVatInputReport(period: string): Promise<VatInputReportDto> {
  const { data } = await apiClient.get<VatInputReportDto>('/api/reports/vat-input', {
    params: { period },
  });
  return data;
}
