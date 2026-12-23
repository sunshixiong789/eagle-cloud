import { setupWorker } from 'msw/browser';
import { eagleMockHandlers } from './handlers';

export const mockWorker = setupWorker(...eagleMockHandlers);

export async function startBrowserMockWorker(): Promise<void> {
  await mockWorker.start({
    quiet: true,
  });
}
