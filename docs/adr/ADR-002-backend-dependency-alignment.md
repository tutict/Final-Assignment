# ADR-002: Backend dependency alignment

Status: Accepted. Date: 2026-12-23.

Upgrade backend dependencies within the existing framework maintenance families:
Spring Boot 4.1, Spring Cloud 2025.1, Spring AI 2.0 and Quarkus 3.39. Existing
Alibaba and Quarkiverse extensions constrain the framework combination; migrating
to new framework generations is a separate compatibility decision.

Boot and Cloud BOMs own managed versions. Parent properties own repeated explicit
library versions, including MyBatis, Kafka, Springdoc, Bouncy Castle and GraalPy;
child modules inherit them. Remove stale explicit Jackson, Micrometer and Feign
pins where the framework already manages them. Keep the current legacy
ShardingSphere artifact's actual 5.4.1 runtime version instead of its unused,
unresolvable parent 5.5.1 declaration. Use standard stable module upgrades for Go
without changing module major paths. Retain gobwas/glob 0.2.3 because Colly 2.3.0
uses the Glob interface removed in glob 1.1; that combination failed compilation.
The Go Docker
builder uses 1.27.5, satisfying the updated module's minimum Go 1.26.10. Limit
Docker compilation to two concurrent packages after the unbounded build exhausted
the local 6 GB WSL memory allocation alongside integration services.

Keep security, wire formats, persistence and transaction contracts intact. Validate
each backend's tests and build after dependency resolution. Optional embedded
Python resources and native-image builds remain separate from ordinary JVM builds.
Quarkus's enforced BOM owns Bouncy Castle and SmallRye Messaging API. Its actual
resolved versions remain 1.86 and 4.37.0; omit ignored explicit version pins rather
than claiming those libraries upgraded or forcing them outside the tested platform.
Spring and Cloud resolve their explicit Bouncy Castle update to 1.87.

If a maintenance update fails an existing behavior contract, diagnose the failure
and retain a compatible version rather than disabling checks.

Integration tests use task-owned MySQL, Redis, Elasticsearch and Kafka services;
never connect to unrelated local services. The Quarkus test Redis URL may be
configured for hosts that reserve port 16379, while CI retains that default.
