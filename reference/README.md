# QuantLib reference (not needed for evaluation)

`tests/parity/quantlib_reference.csv` is committed. To regenerate it:
```
pip install -r reference/requirements.txt      # QuantLib 1.40, pandas 3.0.5, numpy 2.5.3 (exact pins)
make datasets                                   # optional: rewrites tests/parity/parity_bonds.json (seed 20261206)
python reference/quantlib_reference.py
make parity
```
The bond list comes from the Java `SyntheticBondGenerator` in parity mode (fixed and zero-coupon bonds, unadjusted accrual, no
ex-coupon, weekend calendar), so both sides price identical term sheets. The script mirrors the engine's conventions (see its
docstring); any QuantLib exception is written as a `QL_ERROR` row, which the Java side reports rather than skipping.
Last generation: QuantLib 1.40 / Python 3.13, 500 rows, 0 QuantLib errors (`quantlib_reference_meta.json`).
