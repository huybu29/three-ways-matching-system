import type { Metadata, Viewport } from 'next';
import './globals.css';
import { AppProviders } from '@/components/providers/AppProviders';

export const metadata: Metadata = {
  title: { default: 'Đối chiếu ba chiều', template: '%s | Đối chiếu ba chiều' },
  description: 'Đối chiếu đơn đặt hàng, phiếu nhập kho và hóa đơn nhà cung cấp trước khi ghi sổ.',
};

export const viewport: Viewport = {
  themeColor: '#ffffff',
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="vi">
      <body>
        <AppProviders>{children}</AppProviders>
      </body>
    </html>
  );
}
