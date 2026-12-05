import json
import urllib.request


def test_journey_a_startup_and_overview(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.body.dataset.checks !== undefined")
    assert "connected" in page.inner_text("#api-text")
    assert "₹" in page.inner_text("[data-kpi=mv]")
    assert page.locator("#scenario-grid .scenario-tile").count() == 7
    assert page.locator("#holding-list .hold").count() == 6
    assert page.locator("#checks tr[data-ok='true']").count() == 8
    unexpected_console = [e for e in page._bondq_console_errors if "422" not in e]
    assert not unexpected_console
    assert not page._bondq_page_errors
    assert not page._bondq_failed_requests


def test_journey_b_and_h_bond_explorer_and_fallback_provenance(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.querySelectorAll('#exp-rows tr').length >= 10")
    md_status = page.inner_text("#md-text")
    assert "FALLBACK" in md_status
    assert "LIVE" not in md_status

    page.fill("#exp-search", "GOI")
    filtered_count = page.locator("#exp-rows tr").count()
    assert 1 <= filtered_count < 10
    page.fill("#exp-search", "")
    assert page.locator("#exp-rows tr").count() >= 10


def test_journey_c_bond_valuation_matches_backend_api(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.querySelector('#r-clean').textContent !== '–'")
    ui_clean = float(page.inner_text("#r-clean"))
    ui_dirty = float(page.inner_text("#r-dirty"))
    ui_acc = float(page.inner_text("#r-acc"))
    assert abs(ui_dirty - (ui_clean + ui_acc)) < 0.001

    # Cross-check directly against /v1/bonds/price
    settle = page.input_value("[name=settlementDate]")
    payload = json.dumps({
        "terms": {
            "bondId": "DESK-GSEC-2035", "type": "FIXED", "faceValue": 100,
            "couponRate": 0.0710, "frequency": 2,
            "issueDate": "2025-04-15", "maturityDate": "2035-04-15",
            "dayCount": "THIRTY_360_US", "businessDayConvention": "MODIFIED_FOLLOWING",
            "calendar": "NSE"
        },
        "settlementDate": settle,
        "yield": 0.0685
    }).encode()
    req = urllib.request.Request(f"{base_url}/v1/bonds/price", data=payload,
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=10) as r:
        api_price = json.loads(r.read().decode())
    assert abs(ui_clean - float(api_price["cleanPrice"])) < 0.001


def test_journey_d_investment_lifecycle_simulator(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.querySelector('#lc-net').textContent !== '–'")
    page.fill("#lc-form [name=faceValuePurchased]", "1000000")
    page.click("#lc-btn")
    page.wait_for_function("document.querySelector('#lc-xirr').textContent !== '–'")
    assert "₹" in page.inner_text("#lc-cost")
    assert "₹" in page.inner_text("#lc-coup")
    assert "₹" in page.inner_text("#lc-net")
    assert "%" in page.inner_text("#lc-xirr")
    assert "TERM" in page.inner_text("#lc-tax-class")


def test_journey_e_credit_risk_analyzer(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.querySelector('#cr-ecl').textContent !== '–'")
    page.select_option("#cr-inst", "INE134E08LL2")
    page.click("#cr-form button[type=submit]")
    page.wait_for_function("document.querySelector('#cr-spread').textContent.includes('bp')")
    assert "%" in page.inner_text("#cr-surv")
    assert "%" in page.inner_text("#cr-pd")
    assert "₹" in page.inner_text("#cr-ecl")


def test_journey_f_portfolio_optimizer(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.querySelectorAll('#opt-rows tr').length > 0")
    page.select_option("#opt-form [name=strategy]", "CAPITAL_PRESERVATION")
    page.fill("#opt-form [name=budget]", "2500000")
    page.click("#opt-form button[type=submit]")
    page.wait_for_function("document.querySelector('#opt-status').textContent.includes('OPTIMAL') || document.querySelector('#opt-status').textContent.includes('FEASIBLE')")
    assert page.locator("#opt-rows tr").count() >= 1


def test_journey_g_scenarios_and_backtesting(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.select_option("#scenario-shock", "100")
    assert page.locator("#scenario-holdings tr").count() == 8
    page.wait_for_function("document.querySelector('#bt-final').textContent !== '–'")
    page.select_option("#bt-strat", "INCOME_ORIENTED")
    page.click("#bt-run")
    page.wait_for_function("document.querySelector('#bt-ret').textContent.includes('%')")
    assert "₹" in page.inner_text("#bt-final")
    assert "%" in page.inner_text("#bt-dd")


def test_journey_i_input_validation_error_path(page, base_url):
    page.goto(base_url, wait_until="networkidle")
    page.fill("[name=maturityDate]", "2020-01-01")
    page.click("#price-btn")
    page.wait_for_function("!document.querySelector('#price-error').hidden")
    assert len(page.inner_text("#price-error").strip()) > 0


def test_journey_j_real_nse_market_data_traceability_and_ui_checks(page, base_url):
    import os
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("document.querySelectorAll('#nse-eod-rows tr').length >= 10")

    prov_text = page.inner_text("#nse-providers")
    assert "NSE_WDM_EOD" in prov_text and "OPERATIONAL" in prov_text
    assert "NSE_CORP_BOND_EOD" in prov_text and "OPERATIONAL" in prov_text

    rec_text = page.inner_text("#nse-rec-pill")
    assert "+18" in rec_text and "-27" in rec_text

    # API-to-UI traceability for 5 real NSE records
    with urllib.request.urlopen(f"{base_url}/api/v1/market-data/eod/instruments?limit=10", timeout=10) as r:
        api_insts = json.loads(r.read().decode())
    ui_text = page.inner_text("#nse-eod-rows")
    for item in api_insts[:5]:
        assert item["isin"] in ui_text
        if item.get("lastTradedPrice") is not None:
            assert f"{float(item['lastTradedPrice']):.4f}" in ui_text

    # Zero horizontal overflow on the NSE market-data panel
    panel_fits = page.evaluate("(() => { const el = document.querySelector('#nse-market-panel'); return el.scrollWidth <= el.clientWidth; })()")
    assert panel_fits

    os.makedirs("docs/screenshots", exist_ok=True)
    page.screenshot(path="docs/screenshots/dashboard_real_nse.png", full_page=True)
    assert not page._bondq_page_errors
    assert not page._bondq_failed_requests


def test_journey_k_api_failure_renders_error_without_infinite_spinner(page, base_url):
    page.route("**/api/v1/market-data/providers", lambda route: route.abort())
    page.goto(base_url, wait_until="networkidle")
    page.wait_for_function("!document.querySelector('#nse-error').hidden")
    assert page.inner_text("#nse-rec-pill") == "Unavailable"
    assert "unavailable" in page.inner_text("#nse-error").lower()
