# Configuration

GeoServer ACL is configured via Spring Boot configuration files (`application.yml`) or environment variables. This page details the available configuration properties for the ACL Service and the GeoServer Plugin.

## ACL Service Configuration

The ACL Service (`geoserver-acl-app`) requires a database connection and basic server settings.

### Database Connection
Configure the connection to the PostgreSQL/PostGIS database.

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/acldb
    username: acl
    password: acl_password
    driver-class-name: org.postgresql.Driver
    hikari:
      maximum-pool-size: 20
      minimum-idle: 5
```

### Core ACL Settings

| Property | Default | Description |
| :--- | :--- | :--- |
| `geoserver.acl.security.enabled` | `true` | Enables or disables the security subsystem. |
| `geoserver.acl.security.admin-role` | `ADMIN` | The role name that grants full access to the ACL API. |
| `geoserver.acl.default-deny` | `true` | If `true`, requests matching no rules are denied. |
| `geoserver.acl.caching.enabled` | `true` | Enables caching of authorization decisions. |
| `geoserver.acl.client.cache.ttl` | `none` | Time after which a cached decision expires, as an ISO-8601 duration such as `PT30S`, or `none`. The service evicts its decisions on each rule change. |
| `geoserver.acl.client.cache.idle-expiry` | `PT10M` | Time after which an unused decision leaves the cache, or `none`. |
| `geoserver.acl.client.cache.heap-percent` | `25` | Share of the heap for the data access decisions and their areas, from 1 to 100. Equal areas are held once, and take at most three quarters of this share. The requests need the rest of the heap: decisions with large geometries need a heap of 3 GB or more to cache them at a higher share. |
| `geoserver.acl.client.cache.max-weight` | | Memory limit of the data access decisions and their areas, such as `512MB`. It overrides `heap-percent`. |
| `geoserver.acl.client.cache.max-entries` | `10000` | Entry limit of the workspace admin decisions, and of the access summaries. |
| `geoserver.acl.client.cache.executor` | `auto` | Threads computing the decisions missing from the cache: `auto` uses virtual threads on Java 24 and later, `virtual` always, `pool` never. |
| `geoserver.acl.client.cache.pool-size` | twice the processors, at least 16 | Threads of the `pool` executor. With a wait timeout, up to 1,000 loads wait for a free thread, and a request that needs another load fails at once. |
| `geoserver.acl.client.cache.wait-timeout` | `none` | Longest time a request waits for its decision, as a duration above zero, or `none`. The limit applies to each wait: if the area of a cached decision left the cache, the request waits for the area again. When the time runs out, the request fails, as it does when the ACL service cannot be reached, and the decision enters the cache once it arrives. GeoServer waits up to `PT10S` by default. Keep `none` on the service: GeoServer caches a late decision, but not a failed call. |

### Authentication Modes

#### 1. Internal Authentication (Default)
Uses the internal ACL database to store users and passwords.

```yaml
geoserver:
  acl:
    security:
      internal:
        enabled: true
```

#### 2. Pre-Authentication (Gateway/Proxy)
Trusts headers from an upstream identity provider (e.g., OAuth2 Proxy).

```yaml
geoserver:
  acl:
    security:
      preauth:
        enabled: true
        user-header: X-Forwarded-User
        roles-header: X-Forwarded-Roles
```

## GeoServer Plugin Configuration

The plugin running inside GeoServer must be configured to talk to the ACL Service. This is done via the **GeoServer Admin UI** > **Security** > **GeoServer ACL**.

### Connection Settings

| Setting | Description |
| :--- | :--- |
| **ACL Service URL** | The endpoint of the ACL service (e.g., `http://acl:8080/acl`). |
| **Connection Timeout** | Max time (ms) to wait for a connection to the ACL service. |
| **Read Timeout** | Max time (ms) to wait for a response. |
| **Cache Enabled** | Enables client-side caching of rules within GeoServer to reduce network calls. |

### HTTP Client

The plugin reads these properties from the GeoServer environment: system properties, or environment variables such
as `GEOSERVER_ACL_CLIENT_MAX_CONNECTIONS`. Durations are ISO-8601, such as `PT30S`. An empty value keeps the
default.

| Property | Default | Description |
| :--- | :--- | :--- |
| `geoserver.acl.client.format` | `smile` | Format of the responses: `smile` or `json`. Smile responses hold areas as WKB, parsed faster than the WKT of JSON responses. |
| `geoserver.acl.client.max-connections` | `50` | Connections to the ACL service. Calls beyond this number wait for a free connection. |
| `geoserver.acl.client.connect-timeout` | `PT5S` | Time to open a connection. |
| `geoserver.acl.client.pool-timeout` | `PT30S` | Time a call waits for a free connection. |
| `geoserver.acl.client.response-timeout` | `PT30S` | Time to wait for a response. |
| `geoserver.acl.client.idle-timeout` | `PT30S` | Time after which an unused connection closes. |
| `geoserver.acl.client.time-to-live` | `PT1M` | Time after which a connection closes once its call ends. New ACL instances receive calls as the connections are replaced. |
| `geoserver.acl.client.trust-all-certificates` | `false` | If `true`, the plugin accepts any certificate from an HTTPS ACL service, and skips the check of its host name. Keep `false` outside tests. To trust a private certificate authority, add it to the trust store of the JVM, set with `-Djavax.net.ssl.trustStore`. |

Requests that only read, authorization requests included, are retried once after a network failure, such as a
connection closed by the service, or after a 429 or 503 answer. Rule changes are never retried.

## Environment Variables

For Docker deployments, map these environment variables to the container.

| Variable | Maps To |
| :--- | :--- |
| `SPRING_DATASOURCE_URL` | `spring.datasource.url` |
| `SPRING_DATASOURCE_USERNAME` | `spring.datasource.username` |
| `SPRING_DATASOURCE_PASSWORD` | `spring.datasource.password` |
| `ACL_ADMIN_ROLE` | `geoserver.acl.security.admin-role` |

## Example: Production `application.yml`

```yaml
server:
  port: 8080

spring:
  datasource:
    url: jdbc:postgresql://db.prod:5432/acldb
    username: ${DB_USER}
    password: ${DB_PASS}
  cloud:
    bus: # Enable for multi-instance cache invalidation
      enabled: true
      destination: acl-events

geoserver:
  acl:
    security:
      admin-role: ROLE_SUPERUSER
      preauth:
        enabled: true
    client:
      cache:
        idle-expiry: PT30M
        max-weight: 1GB
```
