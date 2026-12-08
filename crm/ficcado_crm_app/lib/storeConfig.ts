/**
 * lib/storeConfig.ts
 * The store's legal details printed on invoices (Phase 2 D8). This is the only place they live.
 * Values match the storefront (website/frontend/src/config/site.ts). A blank value leaves its line off the
 * invoice; GSTIN stays blank until the owner confirms it should be printed.
 */
export interface StoreDetails {
  legalName: string;
  address: string;
  phone: string;
  email: string;
  gstin: string;
}

export const STORE_DETAILS: StoreDetails = {
  legalName: 'Ficcado Clothing',
  address: 'Manadath House, Thaikkattukara P O, Aluva 6, Pin: 683106 (Opposite metro pillar 116)',
  phone: '+91 6282000729',
  email: 'ficcado.clothing@gmail.com',
  gstin: '',
};
