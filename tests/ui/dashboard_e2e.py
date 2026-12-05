"""Browser end-to-end check of the dashboard against a running backend.

    pip install playwright==1.55.0 && python -m playwright install chromium   # or use a local Chrome (CHROME=/path)
    make serve            # Spring Boot on :8080   (or: make dashboard-dev for the JDK preview server)
    python tests/ui/dashboard_e2e.py                     # BASE_URL defaults to http://127.0.0.1:8080/

Fails (exit 1) on any console error, failed request, non-OK connectivity check, or missing rendered data.
Writes a full-page screenshot to benchmarks/results/dashboard.png.
"""
import os
import pathlib
import sys

from playwright.sync_api import sync_playwright

BASE = os.environ.get("BASE_URL", "http://127.0.0.1:8080/")
CHROME = os.environ.get("CHROME")
OUT = pathlib.Path(__file__).resolve().parents[2] / "benchmarks" / "results" / "dashboard.png"


def main() -> int:
    problems = []
    with sync_playwright() as p:
        browser = p.chromium.launch(executable_path=CHROME) if CHROME else p.chromium.launch()
        page = browser.new_page(viewport={"width": 1440, "height": 900}, device_scale_factor=1)
        page.on("console", lambda m: m.type == "error" and problems.append("console: " + m.text))
        page.on("pageerror", lambda e: problems.append("page error: " + str(e)))
        page.on("requestfailed", lambda r: problems.append(f"request failed: {r.url} {r.failure}"))
        page.goto(BASE, wait_until="networkidle")

        page.wait_for_function("document.body.dataset.checks !== undefined", timeout=30000)
        checks = page.eval_on_selector_all("#checks tr", "rows => rows.map(r => [r.dataset.check, r.dataset.ok, r.innerText])")
        for name, ok, text in checks:
            print(("  OK   " if ok == "true" else "  FAIL ") + " ".join(text.split()))
            if ok != "true":
                problems.append("connectivity check failed: " + name)
        if len(checks) != 8:
            problems.append(f"expected 8 connectivity checks, got {len(checks)}")

        page.wait_for_function("document.querySelectorAll('#scenario-grid .scenario-tile').length === 7", timeout=15000)
        scenario_count = page.locator("#scenario-rows tr").count()
        if scenario_count != 7:
            problems.append(f"expected 7 scenario rows, got {scenario_count}")
        page.select_option("#scenario-shock", "100")
        if page.locator("#scenario-holdings tr").count() != 8:
            problems.append("holding-level scenario table did not render all eight holdings")
        print("  scenario analysis: 7 scenarios, 8 holdings")

        status = page.inner_text("#api-text")
        print("  status pill:", status)
        if "connected" not in status:
            problems.append("status pill not connected")
        mv = page.inner_text("[data-kpi=mv]")
        print("  market value:", mv)
        if "₹" not in mv:
            problems.append("market value KPI not rendered")
        counts = {
            "chart path": page.locator("#perf-chart svg path").count(),
            "donut slices": page.locator("#donut circle").count() - 1,
            "curve quotes": page.locator("#watch-list .quote").count(),
            "holdings": page.locator("#holding-list .hold").count(),
            "events": page.locator("#events li").count(),
            "recent valuations": page.locator("#recent [data-replay]").count(),
            "shock bars": page.locator("#shock rect").count(),
        }
        print("  rendered:", counts)
        for k, v in counts.items():
            if v <= 0:
                problems.append("nothing rendered for " + k)

        # interactions: range switch, allocation mode, replay, pricer error path
        page.click("#range button[data-w='4']")
        page.select_option("#alloc-mode", "maturity")
        if "0-3Y" not in page.inner_text("#alloc-legend"):
            problems.append("allocation toggle did not switch to maturity buckets")
        page.locator("#recent [data-replay]").first.click()
        page.wait_for_function("[...document.querySelectorAll('#recent [data-replay]')].some(b => b.textContent.includes('Match'))", timeout=10000)
        print("  replay: match")
        page.fill("[name=maturityDate]", "2020-01-01")
        page.click("#price-btn")
        page.wait_for_selector("#price-error:not([hidden])", timeout=10000)
        err = page.inner_text("#price-error")
        print("  typed error shown:", err[:80])
        if "INVALID_TERMS" not in err:
            problems.append("pricer did not show the typed INVALID_TERMS error")
        page.fill("[name=maturityDate]", "2035-04-15")
        page.click("#price-btn")
        page.wait_for_selector("#price-error", state="hidden", timeout=10000)
        page.select_option("#alloc-mode", "type")
        page.click("#range button[data-w='52']")
        OUT.parent.mkdir(parents=True, exist_ok=True)
        page.screenshot(path=str(OUT), full_page=True)
        print("  screenshot:", OUT)
        browser.close()

    # console errors for the deliberate 422 are expected network log lines, not script errors
    real = [p for p in problems if not ("422" in p and p.startswith("console"))]
    if real:
        print("DASHBOARD E2E: FAIL")
        for p in real:
            print("  -", p)
        return 1
    print("DASHBOARD E2E: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
