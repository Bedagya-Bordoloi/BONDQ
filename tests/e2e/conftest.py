import json
import os
import pathlib
import subprocess
import time
import urllib.request
import pytest
from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[2]
ARTIFACTS = pathlib.Path(__file__).resolve().parent / "artifacts"
ARTIFACTS.mkdir(parents=True, exist_ok=True)
EDGE_EXE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"


@pytest.fixture(scope="session")
def base_url():
    if os.environ.get("BASE_URL"):
        yield os.environ["BASE_URL"].rstrip("/")
        return

    port = 18081
    jar = ROOT / "target" / "bondq-1.0.0.jar"
    if not jar.is_file():
        raise RuntimeError(f"Executable JAR not found at {jar}; run mvn package first.")

    proc = subprocess.Popen(
        ["java", "-jar", str(jar), f"--server.port={port}", "--spring.profiles.active=default"],
        cwd=str(ROOT),
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    url = f"http://127.0.0.1:{port}"
    try:
        healthy = False
        for _ in range(45):
            try:
                with urllib.request.urlopen(f"{url}/actuator/health", timeout=2) as r:
                    if json.loads(r.read().decode()).get("status") == "UP":
                        healthy = True
                        break
            except Exception:
                time.sleep(1)
        if not healthy:
            raise RuntimeError("BONDQ server failed to start within 45s")
        yield url
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=15)
        except subprocess.TimeoutExpired:
            proc.kill()


@pytest.fixture(scope="session")
def browser():
    with sync_playwright() as p:
        launch_opts = {"headless": True}
        if os.path.isfile(EDGE_EXE):
            launch_opts["executable_path"] = EDGE_EXE
        b = p.chromium.launch(**launch_opts)
        yield b
        b.close()


@pytest.fixture
def page(browser, request):
    context = browser.new_context(viewport={"width": 1440, "height": 900})
    context.tracing.start(screenshots=True, snapshots=True)
    pg = context.new_page()
    pg.set_default_timeout(15000)

    console_errors = []
    page_errors = []
    failed_requests = []

    pg.on("console", lambda m: console_errors.append(m.text) if m.type == "error" else None)
    pg.on("pageerror", lambda e: page_errors.append(str(e)))
    pg.on("requestfailed", lambda r: failed_requests.append(f"{r.url}: {r.failure}"))

    pg._bondq_console_errors = console_errors
    pg._bondq_page_errors = page_errors
    pg._bondq_failed_requests = failed_requests

    yield pg

    failed = getattr(request.node, "rep_call", None) and request.node.rep_call.failed
    if failed:
        pg.screenshot(path=str(ARTIFACTS / f"{request.node.name}-fail.png"), full_page=True)
        context.tracing.stop(path=str(ARTIFACTS / f"{request.node.name}-trace.zip"))
    else:
        context.tracing.stop()
    context.close()


@pytest.hookimpl(tryfirst=True, hookwrapper=True)
def pytest_runtest_makereport(item, call):
    outcome = yield
    rep = outcome.get_result()
    setattr(item, f"rep_{rep.when}", rep)
