"""Generate tests/parity/quantlib_reference.csv from tests/parity/parity_bonds.json with QuantLib.

The bond list is produced by the Java SyntheticBondGenerator in parity mode (seed 20261206) and committed,
so Java and Python price exactly the same term sheets. Usage (from the repo root):

    pip install -r reference/requirements.txt
    python reference/quantlib_reference.py

Modelling choices that mirror the Java engine (see docs/financial_conventions.md):
- schedule on NullCalendar, Unadjusted accrual, DateGeneration.Backward, EOM flag, firstDate/nextToLastDate stubs
- payments adjusted with WeekendsOnly + the bond's business-day convention
- yield as InterestRate(y, bond day count, Compounded, coupon frequency); settlement days 0
- ACT/ACT ICMA = ActualActual(ISMA) without a schedule (reference periods come from the coupons)
"""
import csv
import json
import pathlib
import sys

import QuantLib as ql

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "tests" / "parity" / "parity_bonds.json"
OUT = ROOT / "tests" / "parity" / "quantlib_reference.csv"
META = ROOT / "tests" / "parity" / "quantlib_reference_meta.json"

DAY_COUNTS = {
    "ACT_360": ql.Actual360(),
    "ACT_365F": ql.Actual365Fixed(),
    "THIRTY_360_US": ql.Thirty360(ql.Thirty360.BondBasis),
    "THIRTY_E_360": ql.Thirty360(ql.Thirty360.European),
    "ACT_ACT_ISDA": ql.ActualActual(ql.ActualActual.ISDA),
    "ACT_ACT_ICMA": ql.ActualActual(ql.ActualActual.ISMA),
}
BDC = {
    "UNADJUSTED": ql.Unadjusted,
    "FOLLOWING": ql.Following,
    "MODIFIED_FOLLOWING": ql.ModifiedFollowing,
    "PRECEDING": ql.Preceding,
}
FREQ = {1: ql.Annual, 2: ql.Semiannual, 4: ql.Quarterly, 12: ql.Monthly}


def qd(s):
    return ql.DateParser.parseISO(s) if s else ql.Date()


def conventions(t):
    return ";".join([
        f"type={t['type']}", f"coupon={t['couponRate']}", f"freq={t['frequency']}",
        f"issue={t['issueDate']}", f"maturity={t['maturityDate']}", f"dc={t['dayCount']}",
        f"bdc={t['businessDayConvention']}", f"cal={t['calendar']}", f"eom={str(t['eomRule']).lower()}",
        f"first={t['firstCouponDate'] or ''}", f"lastReg={t['lastRegularDate'] or ''}",
    ])


def price(case):
    t = case["terms"]
    settle = qd(case["settlement"])
    ql.Settings.instance().evaluationDate = settle
    dc = DAY_COUNTS[t["dayCount"]]
    bdc = BDC[t["businessDayConvention"]]
    pay_cal = ql.WeekendsOnly()
    freq = FREQ[t["frequency"]]
    issue, maturity = qd(t["issueDate"]), qd(t["maturityDate"])
    if t["type"] == "ZERO":
        bond = ql.ZeroCouponBond(0, pay_cal, 100.0, maturity, bdc, 100.0, issue)
    else:
        schedule = ql.Schedule(issue, maturity, ql.Period(freq), ql.NullCalendar(), ql.Unadjusted, ql.Unadjusted,
                               ql.DateGeneration.Backward, bool(t["eomRule"]),
                               qd(t["firstCouponDate"]), qd(t["lastRegularDate"]))
        bond = ql.FixedRateBond(0, 100.0, schedule, [t["couponRate"]], dc, bdc, 100.0, issue, pay_cal)
    y = case["yield"]
    rate = ql.InterestRate(y, dc, ql.Compounded, freq)
    clean = ql.BondFunctions.cleanPrice(bond, rate, settle)
    accrued = ql.BondFunctions.accruedAmount(bond, settle)
    dirty = clean + accrued  # BondFunctions.cleanPrice = dirty - accrued; no yield-based dirtyPrice in the SWIG API
    mac = ql.BondFunctions.duration(bond, rate, ql.Duration.Macaulay, settle)
    mod = ql.BondFunctions.duration(bond, rate, ql.Duration.Modified, settle)
    cvx = ql.BondFunctions.convexity(bond, rate, settle)
    return [clean, dirty, accrued, mac, mod, cvx]


def main():
    cases = json.loads(SRC.read_text())
    rows, errors = [], 0
    for case in cases:
        t = case["terms"]
        base = [t["bondId"], conventions(t), case["settlement"], repr(case["yield"])]
        try:
            vals = price(case)
            rows.append(base + [repr(v) for v in vals] + ["OK"])
        except RuntimeError as exc:  # QuantLib raises RuntimeError
            errors += 1
            msg = str(exc).replace(",", " ").replace("\n", " ")[:120]
            rows.append(base + ["0"] * 6 + ["QL_ERROR " + msg])
    with OUT.open("w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(["bondId", "conventions", "settlement", "yield", "expectedClean", "expectedDirty", "expectedAccrued",
                    "expectedMacaulay", "expectedModified", "expectedConvexity", "status"])
        w.writerows(rows)
    META.write_text(json.dumps({
        "quantlib_version": ql.__version__, "python": sys.version.split()[0], "source": str(SRC.relative_to(ROOT)),
        "seed": 20261206, "rows": len(rows), "quantlib_errors": errors,
        "compounding": "Compounded at coupon frequency", "settlement_days": 0,
    }, indent=2) + "\n")
    print(f"wrote {len(rows)} rows ({errors} QuantLib errors) to {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
