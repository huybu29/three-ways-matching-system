import { setupWorker } from 'msw/browser';
import { handlers } from './handlers';

export const worker = setupWorker(...handlers);

let startPromise: Promise<unknown> | null = null;

export function ensureMockWorkerStarted() {
  if (!startPromise) {
    startPromise = worker.start({
      onUnhandledRequest: 'bypass',
    });
  }
  return startPromise;
}