SHELL := /bin/bash
MVN   := ./mvnw -B -q
JAR   := target/bondq-1.0.0.jar
IMAGE := bondq:1.0.0
RUN_ARGS := --spring.main.web-application-type=none --yubiquant.evaluation=true --yubiquant.repo-root=$(CURDIR)

DEV_PORT ?= 8080

.PHONY: dashboard-dev ui-test run test test-full parity benchmark load-test docker-build docker-run clean offline-check datasets postgres-test serve

## build, run the default test subset, then the evaluation routine (prints the summary, exit 0/1)
run:
	$(MVN) verify
	java -jar $(JAR) $(RUN_ARGS)

## start the HTTP API on :8080 (Swagger UI at /swagger-ui.html)
serve:
	$(MVN) -DskipTests package
	java -jar $(JAR)

test:
	$(MVN) verify

## 5,000 jqwik tries per property and 10,000-bond determinism check
test-full:
	$(MVN) -Ptest-full verify

parity:
	@test -f tests/parity/quantlib_reference.csv || { echo "reference CSV missing: pip install -r reference/requirements.txt && python reference/quantlib_reference.py"; exit 1; }
	$(MVN) -Djacoco.skip=true -Dtest=ParityTest -Dsurefire.failIfNoSpecifiedTests=false test

postgres-test:
	$(MVN) -Ppostgres-tests -Dgroups=postgres -Djacoco.skip=true test

benchmark:
	mkdir -p benchmarks/results
	./mvnw -B -Pjmh -DskipTests package
	./mvnw -B -Pjmh -q dependency:build-classpath -Dmdep.outputFile=target/jmh.cp
	java -cp target/classes:$$(cat target/jmh.cp) org.openjdk.jmh.Main com.yubiquant.bench \
	    -rf json -rff benchmarks/results/jmh.json | tee benchmarks/results/jmh.txt

## requires k6 and a running app (make serve in another shell)
load-test:
	mkdir -p benchmarks/results
	k6 run --summary-export benchmarks/results/k6_summary.json tests/load/load.js

docker-build:
	docker build -t $(IMAGE) .

docker-run: docker-build
	docker run --rm $(IMAGE) --spring.main.web-application-type=none --yubiquant.evaluation=true --yubiquant.repo-root=/app

## regenerate committed datasets (seed 20261206) without Maven
datasets:
	rm -rf /tmp/yq-offline && mkdir -p /tmp/yq-offline
	javac -d /tmp/yq-offline $$(find src/main/java/com/yubiquant/engine src/main/java/com/yubiquant/datagen -name '*.java')
	java -cp /tmp/yq-offline com.yubiquant.datagen.DatasetWriter .

## engine-only verification with plain javac (no Maven Central needed): golden cases, invariants, error bound, parity
offline-check:
	rm -rf /tmp/yq-offline && mkdir -p /tmp/yq-offline
	javac -d /tmp/yq-offline $$(find src/main/java/com/yubiquant/engine src/main/java/com/yubiquant/datagen \
	    src/main/java/com/yubiquant/parity src/test/java/com/yubiquant/offline -name '*.java')
	java -cp /tmp/yq-offline com.yubiquant.offline.OfflineEngineCheck .

clean:
	$(MVN) clean
	rm -rf /tmp/yq-offline

## dashboard preview without Maven: JDK HttpServer + the real engine (same static files and JSON shapes as Spring)
dashboard-dev:
	rm -rf /tmp/yq-dev && mkdir -p /tmp/yq-dev
	javac -d /tmp/yq-dev $$(find src/main/java/com/yubiquant/engine src/main/java/com/yubiquant/application/dashboard/DashboardAssembler.java \
	    src/main/java/com/yubiquant/application/dashboard/DashboardView.java src/main/java/com/yubiquant/application/dashboard/ScenarioAnalysisView.java src/test/java/com/yubiquant/devserver -name '*.java')
	java -cp /tmp/yq-dev com.yubiquant.devserver.DevServer $(DEV_PORT) .

## browser end-to-end check of the dashboard against a running backend (make serve or make dashboard-dev)
ui-test:
	BASE_URL=$${BASE_URL:-http://127.0.0.1:8080/} python3 tests/ui/dashboard_e2e.py
