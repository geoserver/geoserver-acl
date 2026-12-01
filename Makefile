DOCKER_REPO="geoservercloud/geoserver-acl"

VERSION?=$(shell git describe --tags --exact-match 2>/dev/null || ./mvnw help:evaluate -Dexpression=project.version -q -DforceStdout)

#default target
build: install build-image test-examples

.PHONY: help
help:
	@echo "GeoServer ACL Makefile targets:"
	@echo ""
	@echo "  build          - Build, test, and install all modules, build Docker image, and test examples (default)"
	@echo "  install        - Build, test, and install all modules"
	@echo "  package        - Build all modules without tests"
	@echo "  test           - Run unit and integration tests"
	@echo "  test-examples  - Run the java and python client examples"
	@echo "  test-java-example - Install testcontainer module and run the java client example"
	@echo "  test-python-example - Run the python client example against the docker image (run 'make build-image' first)"
	@echo "  test-python-client - Run python client smoke tests against a local dev-profile app (run 'make package' first)"
	@echo "  dist-python-client - Build the python client sdist and wheel into target/dist (run 'make package' first)"
	@echo ""
	@echo "Code quality:"
	@echo "  lint           - Verify code formatting and pom.xml file ordering"
	@echo "  format         - Apply code formatting and sort pom.xml files"
	@echo ""
	@echo "Docker:"
	@echo "  build-image    - Build Docker image (run 'make package' first if code changed)"
	@echo "  push-image     - Push Docker image to Docker Hub"
	@echo ""
	@echo "Benchmarks (see benchmarks/README.md):"
	@echo "  benchmark-k6-client - Generate the k6 client of the API into benchmarks/k6/target/client"
	@echo "  benchmark-rest - Run the REST benchmarks against an image: make benchmark-rest TAG=3.0.5 [SIZE=large ...]"
	@echo "  benchmark-compare - Build the image of the checkout and compare it with 3.0.5 [RUNS=3 SIZES=\"small large\"]"
	@echo "  benchmark-baseline - Compare 3.0.5 with itself: the run-to-run noise of the host"
	@echo "  benchmark-sizing - Measure the knee and the scenarios of the large size for each pod size [TAG=... SIZING_PROFILES=\"4:4G 8:4G 8:16G\"]"
	@echo "  benchmark-calibrate - Find the knee rate of each size, on the benchmark host [TAG=3.0.5 SIZES=...]"
	@echo "  benchmark-startup - Measure cold starts of an image for each AOT mode: TAG=<tag> [AOT_MODES=\"off auto\" RUNS=5]"
	@echo "  benchmark-jmh-build - Build the JMH benchmarks against ACL_VERSION (default: the snapshot, run 'make install' first)"
	@echo "  benchmark-jmh - Run the JMH benchmarks against ACL_VERSION [JMH_ARGS=\"-f 3 -wi 3 -i 5 <pattern>\"]"
	@echo "  benchmark-smoke - Run the benchmark tests and short benchmarks against the image of the checkout (CI)"
	@echo ""
	@echo "Other:"
	@echo "  deploy         - Package and deploy artifacts (requires MAVEN_SETTINGS)"
	@echo "  show-version   - Display current project version"
	@echo "  docs           - Generate documentation (see docs/Makefile)"
	@echo ""

#build, test, and install all modules
install:
	./mvnw -Drevision=$(VERSION) clean install

lint:
	./mvnw -Drevision=$(VERSION) sortpom:verify spotless:check -ntp

format:
	./mvnw -Drevision=$(VERSION) sortpom:sort spotless:apply -ntp

package:
	./mvnw -Drevision=$(VERSION) clean package -DskipTests -U -ntp -T4

test:
	./mvnw -Drevision=$(VERSION) verify -ntp -T4

test-examples: test-java-example test-python-example

test-java-example:
	./mvnw -Drevision=$(VERSION) install -pl :gs-acl-webapi-v1-client-adapter -am -ntp -nsu -DskipTests
	./mvnw -Drevision=$(VERSION) install -DskipTests -ntp -nsu -pl :gs-acl-testcontainer
	./mvnw -Drevision=$(VERSION) install -ntp -nsu -T4 -f examples/

# Requires the docker image: run `make build-image` first if anything changed
test-python-example: dist-python-client
	ACL_IMAGE=$(DOCKER_REPO):$(VERSION) examples/python-client/run-example.sh

# Requires the app jar and the generated client: run `make package` first if anything changed
test-python-client:
	src/infrastructure/web-api/v1/clients/python/run-tests.sh

# Requires the generated client: run `make package` first if anything changed
dist-python-client:
	src/infrastructure/web-api/v1/clients/python/build-dist.sh

# Make sure `make package` was run before if anything changed since the last build
# Consecutive COPY commands in Dockerfile fail on github runners
# Added "DOCKER_BUILDKIT=1" as a temporary fix
# more discussion on the same issue:
# https://github.com/moby/moby/issues/37965
# https://github.community/t/attempting-to-build-docker-image-with-copy-from-on-actions/16715
# https://stackoverflow.com/questions/51115856/docker-failed-to-export-image-failed-to-create-image-failed-to-get-layer
build-image:
	DOCKER_BUILDKIT=1 docker build -t $(DOCKER_REPO):$(VERSION) src/infrastructure/app-main/

push-image:
	docker push $(DOCKER_REPO):$(VERSION)

deploy:
	./mvnw -Drevision=$(VERSION) clean package -ntp -T1C -fae -Dspotless.skip -U -DskipTests
	./mvnw -Drevision=$(VERSION) deploy -s $$MAVEN_SETTINGS -ntp -T1 -fae -Dspotless.skip -DskipTests \
	  -DdeployAtEnd=true -DretryFailedDeploymentCount=3 \
	  -Dmaven.wagon.rto=120000 -Dmaven.wagon.http.retryHandler.count=3

show-version:
	@echo ${VERSION}

benchmark-k6-client:
	benchmarks/scripts/generate-k6-client.sh

# Variables of the run (TAG, SIZE, SCENARIOS, RATE, ...) are documented in the script
benchmark-rest: benchmark-k6-client
	benchmarks/scripts/run-rest.sh

# Variables of the comparison (RUNS, SIZES, BASELINE_TAG, ...) are documented in the script
benchmark-compare: package build-image benchmark-k6-client
	CANDIDATE_TAG=$(VERSION) benchmarks/scripts/compare-run.sh

# The main set of 3.0.5 against itself: the comparison shows the run-to-run noise of the host
benchmark-baseline: benchmark-k6-client
	BASELINE_TAG=3.0.5 CANDIDATE_TAG=3.0.5 BASELINE_LABEL=3.0.5 CANDIDATE_LABEL=3.0.5-again \
	  benchmarks/scripts/compare-run.sh

benchmark-sizing: benchmark-k6-client
	TAG=$(or $(TAG),$(VERSION)) benchmarks/scripts/run-sizing.sh

benchmark-jmh-build:
	./mvnw -f benchmarks/jmh/pom.xml -ntp package $(if $(ACL_VERSION),-Dacl.version=$(ACL_VERSION))

benchmark-jmh:
	benchmarks/scripts/run-jmh.sh

# Checks that the benchmarks still run: unit tests, one short JMH benchmark and short REST scenarios against
# the image of the checkout (run 'make install build-image' first). Fails on errors only.
benchmark-smoke: benchmark-k6-client
	python3 -m unittest discover -s benchmarks/scripts -p 'test_*.py'
	python3 -m unittest benchmarks/data/de-states/test_split.py
	benchmarks/scripts/test-k6-lib.sh
	./mvnw -f benchmarks/jmh/pom.xml -ntp test
	JMH_ARGS="-f 1 -wi 0 -i 1 -r 1s CacheThroughputBenchmark" JMH_REPORTS=0 SESSION_DIR=benchmarks/target/smoke \
	  benchmarks/scripts/run-jmh.sh
	TAG=$(VERSION) SIZE=small SCENARIOS="cold warm churn2" RATE=20 DURATION=10s WARMUP=5s JFR=0 \
	  SESSION_DIR=benchmarks/target/smoke benchmarks/scripts/run-rest.sh

benchmark-startup: benchmark-k6-client
	benchmarks/scripts/run-startup.sh

# Writes the rates.json to commit into the session directory (see the script)
benchmark-calibrate: benchmark-k6-client
	benchmarks/scripts/calibrate.sh

.PHONY: docs
docs:
	(cd docs/ && make build)
