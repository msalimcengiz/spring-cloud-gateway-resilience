.PHONY: demo up down test bench chaos k8s-validate

demo:          ## Guided tour: fresh stack, 11 checked steps (first run builds the images)
	./demo/run.sh

up:            ## gateway :8100, Keycloak :8101, Jaeger UI :16687
	docker compose up -d --build --wait

down:
	docker compose --profile bench down -v

test:          ## unit and integration tests of all modules (WireMock, a real gRPC server, Redis in Testcontainers; needs Docker)
	./gradlew-docker test

bench:         ## virtual threads against platform threads behind a slow pricing service
	./bench/run.sh

chaos:         ## load through the gateway while pricing, inventory, catalog instances and Redis are SIGKILLed; then audits every response
	./chaos/run.sh

k8s-validate:
	docker run --rm -v $(CURDIR)/deploy/k8s:/k registry.k8s.io/kubectl:v1.34.1 kustomize /k > rendered.yaml
	docker run --rm -v $(CURDIR)/rendered.yaml:/r.yaml ghcr.io/yannh/kubeconform:latest -strict -summary /r.yaml
