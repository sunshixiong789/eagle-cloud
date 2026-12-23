import { setupServer } from 'msw/node';
import { eagleMockHandlers } from './handlers';

export const mockServer = setupServer(...eagleMockHandlers);
