# Configuration

GeoServer ACL reads Spring properties: from YAML files, Java system properties, or environment variables. This page
lists the properties of the ACL service and of the GeoServer plugin.

An environment variable sets the property of the same name in upper case, with underscores in place of dots and
dashes: `GEOSERVER_ACL_CLIENT_CACHE_WAIT_TIMEOUT` sets `geoserver.acl.client.cache.wait-timeout`.

## ACL Service Configuration

The ACL service (`geoserver-acl-app`) stores its rules in a PostgreSQL database with PostGIS. The Docker image takes
its settings from the `values.yml` file of the application. A file mounted at `/etc/geoserver/acl-service.yml`
overrides them, and environment variables override both.

### Database Connection

| Property | Environment variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `pg.host` | `PG_HOST` | `acldb` | Host of the database server. |
| `pg.port` | `PG_PORT` | `5432` | Port of the database server. |
| `pg.db` | `PG_DB` | `acl` | Name of the database. |
| `pg.schema` | `PG_SCHEMA` | `acl` | Schema of the ACL tables. The service creates it at startup if it is missing. |
| `pg.username` | `PG_USERNAME` | `acl` | Database user. |
| `pg.password` | `PG_PASSWORD` | `acls3cr3t` | Password of the database user. Set your own. |
| `pg.pool.min` | `PG_POOL_MIN` | `2` | Idle connections kept open. |
| `pg.pool.max` | `PG_POOL_MAX` | `20` | Connections of each service instance. PostgreSQL allows 100 connections by default, shared by the instances. |
| `pg.pool.connectionTimeout` | `PG_POOL_CONNECTIONTIMEOUT` | `3000` | Milliseconds to wait for a free connection. |
| `pg.pool.idleTimeout` | `PG_POOL_IDLETIMEOUT` | `60000` | Milliseconds after which an unused connection closes. |

### Service Settings

| Property | Environment variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `geoserver.acl.caching.enabled` | `ACL_CACHING` | `true` | Caches the authorization decisions of the service. The service evicts them on each rule change. See [Authorization Cache](#authorization-cache) for the cache settings. |
| `geoserver.bus.enabled` | `GEOSERVER_BUS_ENABLED` | `false` | Publishes the rule changes on the event bus of GeoServer Cloud, through RabbitMQ. The services listening to the bus evict their cached decisions. |
| `rabbitmq.host` | `RABBITMQ_HOST` | `rabbitmq` | Host of RabbitMQ, when the bus is enabled. `rabbitmq.port`, `rabbitmq.user`, `rabbitmq.password` and `rabbitmq.vhost` complete the connection. |

The service stores a rule change before it sends it on the bus. If RabbitMQ cannot be reached, the change still
succeeds. The service logs a warning and counts the change in the `acl.bus.send.failures` counter, tagged
`event=rule` or `event=adminrule`. The services listening to the bus keep their cached decisions until these expire.

### Authentication

The service authenticates its clients with HTTP Basic, against users listed in its configuration. It can also trust
the user and the roles set in request headers by a proxy. Both modes can be enabled together.

#### Configured Users

| Property | Environment variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `geoserver.acl.security.internal.enabled` | `ACL_SECURITY_BASIC_ENABLED` | `true` | Authenticates the configured users with HTTP Basic. |
| `geoserver.acl.security.internal.users.admin.password` | `ACL_USERS_ADMIN_PASSWORD` | `s3cr3t`, bcrypt-encoded | Password of the `admin` user. Set your own. |
| `geoserver.acl.security.internal.users.geoserver.password` | `ACL_USERS_GEOSERVER_PASSWORD` | `s3cr3t` | Password of the `geoserver` user, used by the GeoServer plugin. Set your own. |

A password may start with an encoder prefix, such as `{bcrypt}` or `{noop}`. A password without a prefix is plain
text. The service checks the password of each request: bcrypt adds about 100 ms per request, and the password of the
`geoserver` user is better left without it. Keep that password in a Docker or Kubernetes secret instead.

More users go under `geoserver.acl.security.internal.users`:

```yaml
geoserver:
  acl:
    security:
      internal:
        users:
          editor:
            admin: false
            enabled: true
            password: "{bcrypt}$2a$10$eMyaZRLZBAZdor8nOX.qwuwOyWazXjR2hddGLCT6f6c382WiwdQGG"
```

#### Request Headers

| Property | Environment variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `geoserver.acl.security.headers.enabled` | `ACL_SECURITY_HEADERS_ENABLED` | `false` | Trusts the user and the roles in the request headers. Enable it only behind a proxy that sets these headers and removes them from client requests. |
| `geoserver.acl.security.headers.user-header` | `ACL_SECURITY_HEADERS_USER_HEADER` | `sec-username` | Header with the user name. |
| `geoserver.acl.security.headers.roles-header` | `ACL_SECURITY_HEADERS_ROLES_HEADER` | `sec-roles` | Header with the roles of the user. |
| `geoserver.acl.security.headers.admin-roles` | `ACL_SECURITY_HEADERS_ADMIN_ROLES` | `ROLE_ADMINISTRATOR` | Comma-separated roles with administrator rights. |

## GeoServer Plugin Configuration

The plugin reads its settings from the GeoServer environment: Java system properties, such as
`-Dgeoserver.acl.client.basePath=http://acl:8080/acl/api`, or environment variables, such as
`GEOSERVER_ACL_CLIENT_BASEPATH`. The **ACL Authorization** page of the GeoServer web interface shows the URL of the
service and tests the connection.

### Connection Settings

| Property | Default | Description |
| :--- | :--- | :--- |
| `geoserver.acl.client.basePath` | | URL of the ACL API, such as `http://acl:8080/acl/api`. Required. |
| `geoserver.acl.client.username` | | User of the plugin in the ACL service, such as `geoserver`. |
| `geoserver.acl.client.password` | | Password of that user. |
| `geoserver.acl.enabled` | `true` | Set `false` to turn the plugin off. |
| `geoserver.acl.client.startupCheck` | `true` | Checks at startup that the service answers. GeoServer fails to start if the service does not answer within `initTimeout`. |
| `geoserver.acl.client.initTimeout` | `5` | Seconds to wait for the service at startup. |

### HTTP Client

The plugin reads these properties from the GeoServer environment: system properties, or environment variables such
as `GEOSERVER_ACL_CLIENT_MAX_CONNECTIONS`. Durations are ISO-8601, such as `PT30S`. An empty value keeps the
default.

| Property | Default | Description |
| :--- | :--- | :--- |
| `geoserver.acl.client.format` | `smile` | Format of the responses: `smile`, for the [Smile](https://github.com/FasterXML/smile-format-specification) binary JSON format, or `json`. Smile responses are faster to parse: they hold areas as WKB instead of WKT. |
| `geoserver.acl.client.max-connections` | `50` | Connections to the ACL service. Calls beyond this number wait for a free connection. |
| `geoserver.acl.client.connect-timeout` | `PT5S` | Time to open a connection. |
| `geoserver.acl.client.pool-timeout` | `PT30S` | Time a call waits for a free connection. |
| `geoserver.acl.client.response-timeout` | `PT30S` | Time to wait for a response. |
| `geoserver.acl.client.idle-timeout` | `PT30S` | Time after which an unused connection closes. |
| `geoserver.acl.client.time-to-live` | `PT1M` | Time after which a connection closes once its call ends. New ACL instances receive calls as the connections are replaced. |
| `geoserver.acl.client.trust-all-certificates` | `false` | If `true`, the plugin accepts any certificate from an HTTPS ACL service, and skips the check of its host name. Keep `false` outside tests. To trust a private certificate authority, add it to the trust store of the JVM, set with `-Djavax.net.ssl.trustStore`. |

Requests that only read, authorization requests included, are retried once after a network failure, such as a
connection closed by the service, or after a 429 or 503 answer. Rule changes are never retried.

## Authorization Cache

The GeoServer plugin and the ACL service cache the authorization decisions with the same
`geoserver.acl.client.cache.*` properties, and different defaults. Durations are ISO-8601, such as `PT30S`, and an
empty value keeps the default.

| Property | GeoServer | Service | Description |
| :--- | :--- | :--- | :--- |
| `geoserver.acl.client.cache.ttl` | `PT30S` | `none` | Time after which a cached decision expires, or `none`. `PT0S` caches nothing. The service evicts its decisions on each rule change. GeoServer sees a rule change once its decisions expire, or once `POST /rest/reset` clears its cache. In GeoServer Cloud, the event bus evicts them at once. |
| `geoserver.acl.client.cache.idle-expiry` | `none` | `PT10M` | Time after which an unused decision leaves the cache, or `none`. |
| `geoserver.acl.client.cache.heap-percent` | `10` | `25` | Share of the heap for the data access decisions and their areas, from 1 to 100. Equal areas are held once, and take at most three quarters of this share. The requests need the rest of the heap: decisions with large geometries need a heap of 3 GB or more to cache them at a higher share. |
| `geoserver.acl.client.cache.max-weight` | | | Memory limit of the data access decisions and their areas, such as `512MB`. It overrides `heap-percent`. |
| `geoserver.acl.client.cache.max-entries` | `10000` | `10000` | Entry limit of the workspace admin decisions, and of the access summaries. |
| `geoserver.acl.client.cache.executor` | `auto` | `auto` | Threads computing the decisions missing from the cache: `auto` uses virtual threads on Java 24 and later, `virtual` always, `pool` never. |
| `geoserver.acl.client.cache.pool-size` | twice the processors, at least 16 | twice the processors, at least 16 | Threads of the `pool` executor. With a wait timeout, up to 1,000 loads wait for a free thread, and a request that needs another load fails at once. |
| `geoserver.acl.client.cache.wait-timeout` | `PT10S` | `none` | Longest time a request waits for its decision, as a duration above zero, or `none`. The limit applies to each wait: if the area of a cached decision left the cache, the request waits for the area again. When the time runs out, the request fails, as it does when the ACL service cannot be reached, and the decision enters the cache once it arrives. Keep `none` on the service: GeoServer caches a late decision, but not a failed call. |

In Spring Boot applications with Micrometer, such as GeoServer Cloud, the `acl.authorization.timeouts` counter
counts the requests failed on the wait timeout. Plain GeoServer logs them as warnings.

## Example: Production Settings

Mount a file at `/etc/geoserver/acl-service.yml` in the container of the service:

```yaml
pg.host: db.prod
pg.username: acl

acl.security.headers.enabled: true
acl.security.headers.admin-roles: ROLE_SUPERUSER

geoserver.bus.enabled: true
rabbitmq.host: rabbitmq

geoserver.acl.client.cache.idle-expiry: PT30M
geoserver.acl.client.cache.max-weight: 1GB
```

Pass the passwords as environment variables from Docker or Kubernetes secrets: `PG_PASSWORD`,
`ACL_USERS_ADMIN_PASSWORD` and `ACL_USERS_GEOSERVER_PASSWORD`.
