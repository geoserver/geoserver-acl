# Upgrading to 3.1

Upgrade the ACL service first, then the GeoServer instances.

## ACL Service

### Cache Settings

The service caches its authorization decisions with the `geoserver.acl.client.cache.*` properties, described in
[Authorization Cache](configuration.md#authorization-cache). It ignores `spring.cache.caffeine.spec`: move the
values of a deployment that set it to these properties. The defaults of the service suit most deployments: a decision
leaves the cache 10 minutes after its last use, and the decisions take at most a quarter of the heap.

### Database Connections

Each service instance opens up to 20 database connections, instead of 50. PostgreSQL allows 100 connections by
default, shared by the instances. Set `PG_POOL_MAX` to keep another number.

### Tomcat Threads

The service runs its requests on virtual threads, and Tomcat ignores the `server.tomcat.threads.*` settings. The 3.1
configuration leaves them out, together with the `tomcat.threads.max` and `tomcat.threads.min.spare` values.

### Forwarded Headers

The service honors the `X-Forwarded-Prefix` header. Behind a gateway serving it under a path, as in GeoServer Cloud,
its links and redirects include that path. Spring Boot 4.2 deprecates `server.forward-headers-strategy` in favor of
`server.request.header.forwarded.strategy`.

### Workspace Administrators with Several Roles

The service checks the admin rules for each role of a user separately. One role with administrator rights on a
workspace is enough to make the user an administrator of that workspace. The 3.0 service checked the rules once for
all the roles together. A `USER` rule for one role then hid the `ADMIN` rules placed after it, even the rules for
other roles of the same user. If a deployment relies on such a rule to keep a user from administering a workspace,
leave the role of the rule empty. Set its user name to limit it to that user. See
[Users with Several Roles](admin_rule_management.md#users-with-several-roles).

### Spring Boot 4.2

The service runs on Spring Boot 4.2 and Spring Cloud 2026.0. If your deployment sets Spring Boot properties, check
them against the [Spring Boot 4.2 release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes).

## GeoServer Plugin

### Certificate Checks

The plugin checks the certificate of an HTTPS ACL service against the trust store of the JVM, and checks its host
name. The 3.0 plugin accepted any certificate. If the service uses a certificate from a private authority, add the
authority to the trust store of GeoServer, set with `-Djavax.net.ssl.trustStore`. For a test service with a
self-signed certificate, `geoserver.acl.client.trust-all-certificates=true` skips both checks.

### Wait Timeout

A GeoServer request waits at most 10 seconds for its authorization decision. Then it fails, as it fails when the ACL
service cannot be reached, and the decision enters the cache once it arrives. Set
`geoserver.acl.client.cache.wait-timeout` to another duration, or to `none` to wait without limit.

On Java 23 and earlier, the cache computes its decisions on a pool of threads. With a wait timeout, up to 1,000
decisions wait for a thread of the pool, and a request that needs another one fails at once.

### Cache Limits

The cache of the plugin keeps its 30-second expiry. Its data access decisions take at most 10% of the heap, and equal
areas of different decisions are held once. See [Authorization Cache](configuration.md#authorization-cache) for the
other limits.

### HTTP Client

The plugin asks for responses in [Smile](https://github.com/FasterXML/smile-format-specification), a binary JSON
format faster to parse, with JSON as a fallback. Set `geoserver.acl.client.format=json` for JSON responses. The plugin
opens up to 50 connections to the service, and its calls have timeouts. It sends an authorization request again,
once, after a network failure or a 429 or 503 answer. See [HTTP Client](configuration.md#http-client).

### Empty Values

An empty `geoserver.acl.client.*` value keeps the default, as when a deployment template sets a variable to nothing.

## REST API and Python Client

### Unknown Rule Ids

When no rule has the id given in the path, the service answers 404 Not Found, as documented in the API spec. The 3.0
service answered 400 Bad Request to these operations: reading or setting the layer details of a rule, setting its
limits or its allowed styles, and swapping two data rules or two admin rules. The Python client raises
`NotFoundException` for these answers instead of `BadRequestException`. Code catching `BadRequestException` for an
unknown rule must catch `NotFoundException` instead.

### Empty Answers

Setting the layer details or the allowed styles of a rule, and swapping two admin rules, answer 204 No Content, as
documented in the API spec. The 3.0 service answered 200 OK with an empty body. The Python client returns `None` in
both cases.

### Rule Updates

The body of `PATCH /rules/id/{id}` and `PATCH /adminrules/id/{id}` may hold any subset of the rule properties. The
service changes those properties and keeps the others. The 3.0 service rejected a body without `priority` and
`access`. An update cannot set `priority` or `access` to null.

In the Python client, `update_rule_by_id` takes a `RuleProperties` and `update_admin_rule` takes an
`AdminRuleProperties`. `Rule` and `AdminRule` extend them: code sending back a rule read from the service needs no
change. This call changes the layer of a rule and keeps its other properties:

```python
data_rules.update_rule_by_id(rule_id, RuleProperties(layer="roads"))
```

### Rule Lists

`GET /rules` and `GET /adminrules` take two more parameters, `q` and `offset`, to search and page a rule table in
priority order. See [List Rules](rest_api.md#list-rules). The Python client takes them as two more optional arguments
of `get_rules` and `find_all_admin_rules`. Existing calls need no change.
