# REST API Usage

This page shows how to manage rules and ask for authorization decisions through the REST API of the ACL service, with `curl`. The [API reference](../api/index.md) lists the operations and their models.

## Base URL

The API lives under the `/acl/api` path of the service. With the [Docker Compose installation](installation.md), the base URL is `http://localhost:8080/acl/api`, as in the examples below. Behind a gateway, as in GeoServer Cloud, the URL depends on the routes of the gateway.

## Authentication

The service accepts HTTP Basic authentication. It ships with two users, `admin` and `geoserver`, both with the password `s3cr3t`. The [Configuration](configuration.md#configured-users) page shows how to set your own passwords.

```bash
curl -u admin:s3cr3t http://localhost:8080/acl/api/rules
```

Behind a trusted gateway, the service can also read the user name and the roles from request headers. This mode is off by default, and [Configuration](configuration.md#request-headers) describes it.

## API Documentation

The service serves its OpenAPI specification, and a Swagger UI to try the operations:

- OpenAPI specification: `http://localhost:8080/acl/openapi`
- Swagger UI: `http://localhost:8080/acl/openapi/swagger-ui/index.html`

## Data Rules

### List Rules

```bash
curl -u admin:s3cr3t http://localhost:8080/acl/api/rules
```

The rules come in priority order. To read a large rule set one page at a time, pass `limit`. The `X-ACL-NEXTCURSOR` response header holds the id of the first rule of the next page: pass it as `nextCursor` to read that page. The last page has no such header.

```bash
curl -i -u admin:s3cr3t 'http://localhost:8080/acl/api/rules?limit=100'
curl -i -u admin:s3cr3t 'http://localhost:8080/acl/api/rules?limit=100&nextCursor=<id>'
```

A client showing a rule table reads it one page at a time with two more parameters:

- `q`: the search text. The service splits it on whitespace into tokens.
- `offset`: the number of rules to skip before the page. It defaults to 0.

The rules of a page come in priority order, as in the plain list. `limit` sets the size of the page. The `X-ACL-MATCHES` response header holds the number of rules matching `q`, before paging. This request returns the first 25 rules mentioning `topp` or `roads`:

```bash
curl -i -u admin:s3cr3t 'http://localhost:8080/acl/api/rules?q=topp%20roads&offset=0&limit=25'
```

A token matches a rule when one of the columns of the rule contains it, ignoring case. The columns are `user`, `role`, `service`, `request`, `subfield`, `workspace`, `layer` and `access`. The service keeps a rule when one of the tokens matches it. Without tokens, it keeps all the rules. A property left out of a rule matches no token. The search does not look at the priority or the address range.

In a request with `q` or `offset`, `limit=0` asks for the number of matches alone: the answer holds no rule, only the `X-ACL-MATCHES` header. `offset=0&limit=0` gives the number of rules. Without `q` and `offset`, `GET /rules?limit=0` returns an empty page without the `X-ACL-MATCHES` header. This request counts the rules mentioning `topp`:

```bash
curl -i -u admin:s3cr3t 'http://localhost:8080/acl/api/rules?q=topp&limit=0'
```

A request with `q` or `offset` cannot use `nextCursor`, and its answer has no `X-ACL-NEXTCURSOR` header. The service answers 400 to such a request with `nextCursor`, or with a negative `offset` or `limit`. The `X-Reason` response header gives the reason.

### Get a Rule

```bash
curl -u admin:s3cr3t http://localhost:8080/acl/api/rules/id/<id>
```

### Create a Rule

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/rules \
  -H 'Content-Type: application/json' \
  -d '{
    "priority": 100,
    "access": "ALLOW",
    "user": "user1",
    "workspace": "workspace1",
    "layer": "layer1",
    "service": "WMS",
    "request": "GetMap"
  }'
```

The response holds the new rule with its id. A property left out of a rule matches any value. The service takes the priority as given. With `?position=FROM_START` or `?position=FROM_END`, it reads the priority as a position counted from the first or from the last rule.

### Update a Rule

`PATCH` changes the properties given in the body and keeps the others. This request turns a rule into a `DENY` rule:

```bash
curl -u admin:s3cr3t -X PATCH \
  http://localhost:8080/acl/api/rules/id/<id> \
  -H 'Content-Type: application/json' \
  -d '{"access": "DENY"}'
```

A property set to `null` is cleared, and a cleared matching property, such as `layer`, matches any value. `priority` and `access` cannot be `null`.

### Delete a Rule

```bash
curl -u admin:s3cr3t -X DELETE http://localhost:8080/acl/api/rules/id/<id>
```

### Find Rules

`POST /rules/query` returns the rules matching a filter, in priority order, and accepts `limit` and `nextCursor` as the list does. Save this filter as `filter.json`: it finds the rules for `layer1` of `workspace1`, whatever their other properties.

```json
{
  "workspace": {"value": "workspace1", "includeDefault": false},
  "layer": {"value": "layer1", "includeDefault": false},
  "user": {},
  "roles": {"values": ["*"]},
  "service": {},
  "request": {},
  "subfield": {},
  "sourceAddress": {}
}
```

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/rules/query \
  -H 'Content-Type: application/json' \
  -d @filter.json
```

Each property of a filter matches rules as follows:

| Property in the filter | Matching rules |
| :--- | :--- |
| Left out | Rules without a value for the property. |
| `{}`, or `{"values": ["*"]}` for `roles` | All rules, with or without a value for the property. |
| `{"value": "workspace1"}` | Rules with that value, and rules without a value for the property. |
| `{"value": "workspace1", "includeDefault": false}` | Rules with that value only. |

The roles go in `values`, for example `"roles": {"values": ["ROLE_USER"]}`. An empty object on `roles` matches only the rules without a role.

### Count Rules

```bash
curl -u admin:s3cr3t http://localhost:8080/acl/api/rules/query/count
```

To count the rules found by a filter, send it to `POST /rules/query/count`:

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/rules/query/count \
  -H 'Content-Type: application/json' \
  -d @filter.json
```

### Export and Import

The API has no bulk import. A script can export the rules, and create them again one at a time without their ids, here with `jq`:

```bash
curl -s -u admin:s3cr3t http://localhost:8080/acl/api/rules > rules.json

jq -c '.[] | del(.id)' rules.json | while read -r rule; do
  curl -s -u admin:s3cr3t -X POST \
    http://localhost:8080/acl/api/rules \
    -H 'Content-Type: application/json' \
    -d "$rule"
done
```

The export does not include the layer details of the rules. Read them with `GET /rules/id/{id}/layer-details`, and set them with `PUT` on the same path.

## Workspace Admin Rules

The workspace admin rules follow the same pattern under `/acl/api/adminrules`: `GET /adminrules`, `GET`, `PATCH` and `DELETE` on `/adminrules/id/{id}`, `POST /adminrules/query` and `POST /adminrules/query/count`. `GET /adminrules` takes the `q` and `offset` parameters of [List Rules](#list-rules). The search looks at the columns `user`, `role`, `workspace` and `access`. The `access` of a workspace admin rule is `ADMIN` or `USER`:

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/adminrules \
  -H 'Content-Type: application/json' \
  -d '{
    "priority": 100,
    "access": "ADMIN",
    "user": "workspace_admin",
    "workspace": "workspace1"
  }'
```

Their filters have the properties `user`, `roles`, `workspace` and `sourceAddress`, matched as in the table above, and `grantType`, set to `ADMIN` or `USER`.

## Authorization

### Check Access

`POST /authorization/resources` returns the decision for a request. The rules apply to the request when it has the values set in them. When the request leaves out a property, only the rules without a value for that property apply: a request without `user` matches none of the rules naming a user.

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/authorization/resources \
  -H 'Content-Type: application/json' \
  -d '{
    "user": "user1",
    "roles": ["ROLE_USER"],
    "workspace": "workspace1",
    "layer": "layer1",
    "service": "WMS",
    "request": "GetMap"
  }'
```

The response holds the decision in `grant`, the restrictions of the matching LIMIT rules, and the ids of the matching rules:

```json
{
  "grant": "ALLOW",
  "matchingRules": ["1"]
}
```

### Workspace Administration

`POST /authorization/admin` tells whether a user may administer a workspace:

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/authorization/admin \
  -H 'Content-Type: application/json' \
  -d '{
    "user": "workspace_admin",
    "roles": ["ROLE_USER"],
    "workspace": "workspace1"
  }'
```

### Access Summary

`POST /authorization/accesssummary` lists the workspaces and layers visible to a user:

```bash
curl -u admin:s3cr3t -X POST \
  http://localhost:8080/acl/api/authorization/accesssummary \
  -H 'Content-Type: application/json' \
  -d '{
    "user": "user1",
    "roles": ["ROLE_USER"]
  }'
```

## Health and Monitoring

The actuator endpoints use the management port, 8081, without the `/acl` path. Publish that port to reach it from outside the container. The health endpoint needs no credentials, the others do:

```bash
curl http://localhost:8081/actuator/health
curl -u admin:s3cr3t http://localhost:8081/actuator/metrics
```

[Monitoring](monitoring.md) describes the metrics and the health probes.

## Clients

The project publishes clients generated from the OpenAPI specification:

- Java: `org.geoserver.acl.infrastructure:gs-acl-webapi-v1-restclient` calls the API, and `org.geoserver.acl.infrastructure:gs-acl-webapi-v1-client-adapter` provides the rule and authorization services on top of it. The `org.geoserver.acl:gs-acl-bom` BOM sets their versions. They are in the OSGeo Maven repository, `https://repo.osgeo.org/repository/release/`.
- Python: `pip install geoserver-acl-client`, described on [PyPI](https://pypi.org/project/geoserver-acl-client/).

The [examples](https://github.com/geoserver/geoserver-acl/tree/main/examples) directory has a runnable example for each.

## Errors

The API answers with the usual HTTP status codes:

- 200 OK, 201 Created: the operation succeeded.
- 400 Bad Request: the request is invalid, for example a new rule with an id.
- 401 Unauthorized: the credentials are missing or wrong.
- 403 Forbidden: the user may not run the operation.
- 404 Not Found: no rule has the given id.
- 409 Conflict: another rule has the same matching properties.

The `X-Reason` response header explains the errors found by the service, such as a new rule sent with an id:

```
X-Reason: a new Rule must not have id, got abc
```

A request body with missing or malformed properties gets a JSON description of the errors in the response body.

## Security

- Change the passwords of the `admin` and `geoserver` users before going to production.
- Serve the API over HTTPS, through a gateway or a reverse proxy: the service itself listens on plain HTTP.
- Keep the management port, 8081, on the internal network.
