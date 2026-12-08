/**
 * lib/storeConfig.ts
 * The store's legal details printed on invoices (Phase 2 D8). This is the only place they live.
 * A blank value leaves its line off the invoice; GSTIN stays blank until the business is registered.
 */
export interface StoreDetails {
  legalName: string;
  address: string;
  phone: string;
  email: string;
  gstin: string;
}

export const STORE_DETAILS: StoreDetails = {
  legalName: '',
  address: '',
  phone: '',
  email: '',
  gstin: '',
};
