export const PRICE_PAYLOAD = JSON.stringify({
  terms: {
    bondId: 'DESK-GSEC-2035',
    type: 'FIXED',
    faceValue: 100,
    couponRate: 0.0710,
    frequency: 2,
    issueDate: '2025-04-15',
    maturityDate: '2035-04-15',
    dayCount: 'THIRTY_360_US',
    businessDayConvention: 'MODIFIED_FOLLOWING',
    calendar: 'NSE',
  },
  settlementDate: '2026-12-07',
  yield: 0.0685,
});

export const LIFECYCLE_PAYLOAD = JSON.stringify({
  instrumentId: 'IN0020250010',
  purchaseDate: '2025-04-15',
  faceValuePurchased: 500000,
  exitMode: 'EARLY_SALE_BY_YIELD',
  exitDate: '2028-04-15',
  exitYield: 0.065,
  reinvestmentRate: 0.06,
  applyInstitutionalCosts: true,
});

export const CREDIT_PAYLOAD = JSON.stringify({
  instrumentId: 'INE134E08LL2',
  holdingFaceValue: 1000000,
});

export const OPTIMIZATION_PAYLOAD = JSON.stringify({
  strategy: 'LADDER',
  budget: 2000000,
  minDurationYears: 0.5,
  maxDurationYears: 12.0,
  minCreditRating: 'AA',
  maxIssuerConcentrationPct: 40,
});
