# api-gateway

[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/dashaun-group/api-gateway/badge)](https://scorecard.dev/viewer/?uri=github.com/dashaun-group/api-gateway) [![CodeQL](https://github.com/dashaun-group/api-gateway/actions/workflows/codeql.yml/badge.svg)](https://github.com/dashaun-group/api-gateway/actions/workflows/codeql.yml) [![Known Vulnerabilities](https://snyk.io/test/github/dashaun-group/api-gateway/badge.svg)](https://snyk.io/test/github/dashaun-group/api-gateway) [![Security Policy](https://img.shields.io/badge/Security-Policy-blue?logo=github)](https://github.com/dashaun-group/api-gateway/security/policy)
![Java 8](https://img.shields.io/badge/Java-8-b07219?logo=openjdk&logoColor=white) ![Spring Boot 2.7.0](https://img.shields.io/badge/Spring%20Boot-2.7.0-6db33f?logo=springboot&logoColor=white) ![Spring Cloud 2021.0.3](https://img.shields.io/badge/Spring%20Cloud-2021.0.3-6db33f?logo=spring&logoColor=white)

**The front door of the dashaun-group insurance platform.** A Spring Cloud Gateway that discovers every downstream service through Eureka, routes `/api/**` traffic to them with load-balanced `lb://` routes, and serves the live version dashboard that makes the upgrade demo visible to an audience.

> Part of **[dashaun-group](https://github.com/dashaun-group)**, a Spring Cloud microservices platform on Java 8 and Spring Boot 2.7, built as the baseline for live [Spring Application Advisor](https://enterprise.spring.io/spring-application-advisor) upgrade demos.
>
> **api-gateway** · [eureka-server](https://github.com/dashaun-group/eureka-server) · [customer-service](https://github.com/dashaun-group/customer-service) · [quote-service](https://github.com/dashaun-group/quote-service) · [underwriting-service](https://github.com/dashaun-group/underwriting-service) · [policy-service](https://github.com/dashaun-group/policy-service) · [payment-service](https://github.com/dashaun-group/payment-service) · [claims-service](https://github.com/dashaun-group/claims-service)

## Where it fits

This is the only application in the platform with a public route. Everything behind it runs on Cloud Foundry's internal `apps.internal` domain.

```mermaid
flowchart LR
    user(["Browser, curl, or audience"])
    gw["<b>api-gateway</b><br/>routes + dashboard"]
    eureka[("eureka-server")]
    svcs["customer · quote · underwriting<br/>policy · payment · claims"]

    user -->|HTTPS| gw
    gw -.->|discover| eureka
    gw -->|"lb:// routes"| svcs
    svcs -.->|register| eureka

    classDef me fill:#14361f,stroke:#6db33f,color:#ecfdf5,stroke-width:3px
    classDef other fill:#111827,stroke:#4b5563,color:#e5e7eb
    class gw me
    class eureka,svcs other
```

## The live dashboard

`GET /` renders the platform dashboard. It has one row for the gateway itself and one for every service named in `gateway.services`. For each service, the gateway calls `lb://<service>/actuator/info`, `lb://<service>/actuator/metrics/application.ready.time`, and `lb://<service>/actuator/metrics/jvm.memory.used` through a load-balanced `WebClient`. The gateway reads its own row in-process (its `InfoEndpoint` and Micrometer registry), so it does not expose `/actuator/metrics` on its public route.

| Column | Source |
| :--- | :--- |
| Service | the name in `gateway.services`, or `api-gateway` |
| Status | `UP` if `/actuator/info` answers within 5 seconds, otherwise `DOWN` |
| Spring Boot | `spring.boot.version` in `/actuator/info` |
| Java | `java.version` in `/actuator/info` |
| Startup | the `application.ready.time` metric: how long Spring Boot took to become ready, for example `6.3s` |
| Memory | the `jvm.memory.used` metric: JVM heap plus non-heap in use, for example `142 MB` |
| Started At | `startup.startedAt` in `/actuator/info`, for example `4:34PM on October 6, 2026` |
| Uptime | `startup.uptimeSeconds` in `/actuator/info` |

A service that answers `/actuator/info` but not the metrics endpoint still shows `UP`, with `-` for Startup and Memory. Both metrics have the same names in Spring Boot 2.7, 3.x, and 4.x, so the columns keep working through an upgrade.

The page refreshes itself every 10 seconds. When a service is upgraded and pushed again, the dashboard picks up the new Spring Boot and Java versions, its startup time and memory use, and a fresh start time without anyone touching the gateway, which is the moment the audience is waiting for.

## Routes

Routes are declared in [`application.properties`](src/main/resources/application.properties). The path is forwarded unchanged.

| Path | Target | Repository |
| :--- | :--- | :--- |
| `/api/customers/**` | `lb://customer-service` | [customer-service](https://github.com/dashaun-group/customer-service) |
| `/api/quotes/**` | `lb://quote-service` | [quote-service](https://github.com/dashaun-group/quote-service) |
| `/api/underwriting/**` | `lb://underwriting-service` | [underwriting-service](https://github.com/dashaun-group/underwriting-service) |
| `/api/policies/**` | `lb://policy-service` | [policy-service](https://github.com/dashaun-group/policy-service) |
| `/api/claims/**` | `lb://claims-service` | [claims-service](https://github.com/dashaun-group/claims-service) |
| `/api/payments/**` | `lb://payment-service` | [payment-service](https://github.com/dashaun-group/payment-service) |

Try the whole customer story through the gateway:

```bash
curl http://localhost:8080/api/customers/C-1001
curl http://localhost:8080/api/quotes/Q-2026-0117
curl http://localhost:8080/api/underwriting/risk/C-1001
curl http://localhost:8080/api/policies/PL-40012
curl http://localhost:8080/api/payments/next
curl http://localhost:8080/api/claims/CL-90021
```

## Configuration

| Property | Environment variable | Default | Purpose |
| :--- | :--- | :--- | :--- |
| `server.port` | `PORT` | `8080` | HTTP port; Cloud Foundry sets `PORT` |
| `eureka.client.serviceUrl.defaultZone` | `EUREKA_URL` | `http://eureka-server.apps.internal:8080/eureka` | Where to find the registry |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `api-gateway.apps.internal` | Hostname this instance registers with |
| `gateway.services` | | the six domain services | Services shown on the dashboard |
| `demo.timezone` | | `America/Chicago` | Time zone for start times on the dashboard |

## Built with

- Spring Boot 2.7.0 on Java 8
- Spring Cloud Gateway (reactive, Spring WebFlux)
- Spring Cloud Netflix Eureka client and Spring Cloud LoadBalancer
- Spring Boot Actuator with custom `InfoContributor` beans for Spring Boot version, Java runtime, and startup time

## Run locally

Start [eureka-server](https://github.com/dashaun-group/eureka-server) on port 8090 and any of the domain services first, then:

```bash
EUREKA_URL=http://localhost:8090/eureka EUREKA_INSTANCE_HOSTNAME=localhost ./mvnw spring-boot:run
```

Open <http://localhost:8080> for the dashboard. The [organization overview](https://github.com/dashaun-group#run-it-locally) has the full start order and ports.

## Deploy to Cloud Foundry

```bash
./mvnw package && cf push
cf add-network-policy api-gateway eureka-server --port 8080 --protocol tcp
for svc in customer-service quote-service underwriting-service policy-service claims-service payment-service; do
  cf add-network-policy api-gateway "$svc" --port 8080 --protocol tcp
done
```

[`manifest.yml`](manifest.yml) uses the Java buildpack with a JRE 8, 1G of memory, an HTTP health check on `/actuator/health`, and the public route `api-gateway.dashaun.group`. Change the route to a domain in your own foundation before you push.

## In the upgrade demo

The gateway goes through the same [Spring Application Advisor](https://enterprise.spring.io/spring-application-advisor) upgrade as every other application. It is a good one to show on stage because it is reactive and depends on the Spring Cloud release train, so the plan moves Spring Boot, Spring Cloud, and the Java baseline together. The [organization overview](https://github.com/dashaun-group#the-upgrade-demo) walks through the full flow.

## Security

See [SECURITY.md](SECURITY.md) to report a vulnerability privately. CodeQL and OpenSSF Scorecard run on every push to `main`.

---

<sub>Built and maintained by [DaShaun Carter](https://dashaun.com), Spring Developer Advocate at Broadcom. More talks, workshops, and demos at [dashaun.com](https://dashaun.com). The company, people, and data in this platform are fictional.</sub>
