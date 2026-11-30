export type Asset = {
  id: string; name: string; category: string | null; product?: string; nickname?: string | null;
  brand?: string | null; model?: string | null; color?: string | null; location?: string | null; displayName?: string; hasImage?: boolean; version?: number;
  // defaultImage is the catalog picture shown when the asset has no photo or the photo fails to load.
  catalogProductId?: string | null; defaultImage?: string | null;
};
// List entries also carry the purchase price for the library cards.
export type AssetPrice = { purchasePrice?: number | null; purchaseCurrency?: string | null };
export type Fields = { name: string; category: string };

export class ApiError extends Error {
  constructor(message: string, public code?: string, public currentWarranty?: Warranty | null) {
    super(message);
  }
}

export async function api<T>(path: string, options?: RequestInit, signal?: AbortSignal): Promise<T> {
  const response = await fetch('/api' + path, { ...options, signal, cache: 'no-store' });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new ApiError(problem?.message ?? 'The request failed. Try again.', problem?.code, problem?.currentWarranty);
  }
  return response.json();
}

export type Warranty = { expiresOn: string; version: number; provider?: string | null; terms?: string | null };
export type WarrantyProposal = {
  type: 'draft';
  action: 'set_warranty';
  assetId: string;
  assetName: string;
  summary?: string;
  fields: { expiresOn: string; provider?: string; terms?: string };
  expectedVersion: number;
  currentWarranty: Warranty | null;
};

export function displayDate(value: string) {
  const date = new Date(value + 'T00:00:00Z');
  if (!Number.isFinite(date.getTime())) return value;
  return new Intl.DateTimeFormat('en-GB', {
    day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC',
  }).format(date);
}

export type ServiceFields = { completedOn: string; nextOn: string; description: string };
export type ServiceEvent = { id: string; completedOn: string; nextOn: string | null; description: string | null };
export type ServiceProposal = {
  type: 'draft';
  action: 'record_service';
  assetId: string;
  assetName: string;
  summary?: string;
  fields: ServiceFields;
  nextUnclear: boolean;
  nextFromInterval: boolean;
};
