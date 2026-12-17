import type { NextConfig } from 'next';

const nextConfig: NextConfig = {
  turbopack: {
    resolveAlias: {
      'msw/browser': {
        browser: './node_modules/msw/lib/browser/index.mjs',
        default: './src/mocks/empty.ts',
      },
    },
  },
  webpack: (config, { isServer }) => {
    if (isServer) {
      config.resolve.alias = {
        ...config.resolve.alias,
        'msw/browser': false,
      };
    }
    return config;
  },
};

export default nextConfig;