# Known parity differences

None. All 500 reference rows match within tolerance (price 1e-6, accrued 1e-8, durations 1e-6, convexity 1e-4); observed
maxima: clean 2.6e-12, accrued 1.2e-14, Macaulay 1.3e-13, convexity 3.0e-12.

Format for future entries (read by `ParityRunner`): one line per bond, `- \`<bondId>\`: <explanation>`.

By-design differences that are excluded from the parity universe (parity mode of the generator) rather than listed here:
- floating-rate bonds (QuantLib needs an index object; we project from our own curve);
- `adjustAccrual = true` (QuantLib adjusts reference periods with the schedule calendar; we document our rule);
- ex-coupon periods (not cross-checked against QuantLib's `exCouponPeriod`; covered by unit tests only);
- ACT/ACT ICMA without a reference period (QuantLib silently defaults; we raise MISSING_REFERENCE_PERIOD).
